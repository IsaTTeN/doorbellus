package io.github.isatten.doorbellus.video

import java.util.Base64

/*
 * A camera's picture size and pixel shape, read from its H.264 sequence parameter set (SPS)
 * as the RTSP DESCRIBE's SDP carries it (`sprop-parameter-sets`), with no video opened.
 */

/**
 * A video stream's picture: [width] x [height] pixels, each [sarWidth]:[sarHeight] wide
 * (the sample aspect ratio); 0:0 when the stream does not say.
 */
data class StreamFormat(
    val width: Int,
    val height: Int,
    val sarWidth: Int = 0,
    val sarHeight: Int = 0,
)

/**
 * The H.264 picture described by [sdp], an RTSP DESCRIBE's answer: the first video SPS in a
 * `sprop-parameter-sets`. Null when there is none (H.265, or a camera that leaves it out)
 * or it cannot be read.
 */
fun formatFromSdp(sdp: String): StreamFormat? = sdp.lineSequence()
    .map { it.trim() }
    .filter { it.startsWith("a=fmtp:", ignoreCase = true) }
    .mapNotNull { line ->
        line.substringAfter(' ', "").split(';')
            .map { it.trim() }
            .firstOrNull { it.startsWith("sprop-parameter-sets=", ignoreCase = true) }
            ?.substringAfter('=')
    }
    .flatMap { it.split(',') }
    .mapNotNull { runCatching { Base64.getDecoder().decode(it.trim()) }.getOrNull() }
    .firstOrNull { it.isNotEmpty() && it[0].toInt() and 0x1F == NAL_SPS }
    ?.let(::parseSps)

/** The picture an H.264 SPS NAL unit (its header byte first) describes; null if unreadable. */
fun parseSps(nal: ByteArray): StreamFormat? =
    runCatching { readSps(Bits(unescape(nal))) }.getOrNull()

private fun readSps(b: Bits): StreamFormat? {
    if (b.bits(8) and 0x1F != NAL_SPS) return null
    val profile = b.bits(8)
    b.bits(16) // constraint flags, level
    b.ue() // seq_parameter_set_id
    var chromaFormat = 1
    var separatePlanes = false
    if (profile in HIGH_PROFILES) {
        chromaFormat = b.ue()
        if (chromaFormat == 3) separatePlanes = b.bit()
        b.ue() // bit_depth_luma_minus8
        b.ue() // bit_depth_chroma_minus8
        b.bit() // qpprime_y_zero_transform_bypass_flag
        if (b.bit()) { // seq_scaling_matrix_present_flag
            repeat(if (chromaFormat == 3) 12 else 8) { i ->
                if (b.bit()) skipScalingList(b, if (i < 6) 16 else 64)
            }
        }
    }
    b.ue() // log2_max_frame_num_minus4
    when (b.ue()) { // pic_order_cnt_type
        0 -> b.ue()
        1 -> {
            b.bit()
            b.se()
            b.se()
            repeat(b.ue()) { b.se() }
        }
    }
    b.ue() // max_num_ref_frames
    b.bit() // gaps_in_frame_num_value_allowed_flag
    val widthMbs = b.ue() + 1
    val heightUnits = b.ue() + 1
    val frameMbsOnly = b.bit()
    if (!frameMbsOnly) b.bit() // mb_adaptive_frame_field_flag
    b.bit() // direct_8x8_inference_flag
    var cropX = 0
    var cropY = 0
    if (b.bit()) { // frame_cropping_flag
        val left = b.ue()
        val right = b.ue()
        val top = b.ue()
        val bottom = b.ue()
        val chroma = if (separatePlanes) 0 else chromaFormat
        val unitX = if (chroma == 1 || chroma == 2) 2 else 1
        val unitY = (if (chroma == 1) 2 else 1) * (if (frameMbsOnly) 1 else 2)
        cropX = unitX * (left + right)
        cropY = unitY * (top + bottom)
    }
    val width = widthMbs * 16 - cropX
    val height = heightUnits * 16 * (if (frameMbsOnly) 1 else 2) - cropY
    if (width <= 0 || height <= 0) return null
    var sar = 0 to 0
    if (b.bit() && b.bit()) { // vui_parameters_present_flag, aspect_ratio_info_present_flag
        val idc = b.bits(8)
        sar =
            if (idc ==
                EXTENDED_SAR
            ) {
                b.bits(16) to b.bits(16)
            } else {
                SAR_TABLE.getOrElse(idc) { 0 to 0 }
            }
    }
    return StreamFormat(width, height, sar.first, sar.second)
}

private fun skipScalingList(b: Bits, size: Int) {
    var last = 8
    var next = 8
    repeat(size) {
        if (next != 0) next = (last + b.se() + 256) % 256
        if (next != 0) last = next
    }
}

/** The RBSP of [nal]: every emulation-prevention byte (00 00 03) taken out. */
private fun unescape(nal: ByteArray): ByteArray {
    val out = ArrayList<Byte>(nal.size)
    var zeros = 0
    for (byte in nal) {
        if (zeros >= 2 && byte.toInt() == 3) {
            zeros = 0
            continue
        }
        zeros = if (byte.toInt() == 0) zeros + 1 else 0
        out.add(byte)
    }
    return out.toByteArray()
}

/** Reads bits, most significant first; past the end throws. */
private class Bits(private val data: ByteArray) {
    private var pos = 0

    fun bit(): Boolean {
        val byte = data[pos / 8].toInt()
        val value = (byte shr (7 - pos % 8)) and 1
        pos++
        return value == 1
    }

    fun bits(n: Int): Int {
        var value = 0
        repeat(n) { value = (value shl 1) or (if (bit()) 1 else 0) }
        return value
    }

    /** Unsigned Exp-Golomb. */
    fun ue(): Int {
        var zeros = 0
        while (!bit()) {
            zeros++
            require(zeros < 31) { "bad Exp-Golomb code" }
        }
        return (1 shl zeros) - 1 + bits(zeros)
    }

    /** Signed Exp-Golomb. */
    fun se(): Int {
        val k = ue()
        return if (k % 2 == 1) (k + 1) / 2 else -(k / 2)
    }
}

private const val NAL_SPS = 7
private const val EXTENDED_SAR = 255
private val HIGH_PROFILES = setOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)

/** aspect_ratio_idc 1 to 16 (H.264 Table E-1); 0 is unspecified. */
private val SAR_TABLE = listOf(
    0 to 0, 1 to 1, 12 to 11, 10 to 11, 16 to 11, 40 to 33, 24 to 11, 20 to 11, 32 to 11,
    80 to 33, 18 to 11, 15 to 11, 64 to 33, 160 to 99, 4 to 3, 3 to 2, 2 to 1,
)

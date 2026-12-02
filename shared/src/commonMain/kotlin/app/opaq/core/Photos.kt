package app.opaq.core

import app.opaq.core.crypto.fromBase64
import app.opaq.core.model.AppState

/**
 * Checks on a profile photo from someone else's phone, before it reaches the image decoder (#212).
 *
 * Both apps send a small baseline JPEG, at most 320 px square (`PhotoProcessor` on Android,
 * `IosPhotoPicker` on iOS), so anything else is dropped and the person keeps their letter avatar.
 * The size counts as much as the format: a JPEG of a few KB can claim to be 20,000 px square, and
 * the decoder sets aside memory for the whole picture from that claim, before reading the rest.
 */
internal object Photos {
    /** The widest or tallest a received photo may be. The apps send at most 320 px. */
    const val MAX_SIDE = 640

    /**
     * At most this many JPEGs in one photo: the picture, a gain map (Android's Ultra HDR keeps one
     * after the picture, found through an MPF segment) and a thumbnail, with one to spare.
     */
    const val MAX_IMAGES = 4
}

/**
 * Whether a base64 profile photo is a JPEG of the kind either app sends (#212): every JPEG in it,
 * the picture and any gain map or thumbnail inside or after it, is sequential and at most
 * [Photos.MAX_SIDE] on each side. Decoders find an embedded image by its start, FF D8 FF, which
 * can't occur in a JPEG's compressed data, so each one is found and checked.
 */
internal fun isJpeg(base64: String): Boolean {
    val bytes = try {
        base64.fromBase64()
    } catch (_: IllegalArgumentException) {
        return false
    }
    if (!startsJpeg(bytes, 0)) return false
    var images = 0
    for (i in 0..bytes.size - 3) {
        if (!startsJpeg(bytes, i)) continue
        if (++images > Photos.MAX_IMAGES) return false
        val (width, height) = jpegSize(bytes, i) ?: return false
        if (width !in 1..Photos.MAX_SIDE || height !in 1..Photos.MAX_SIDE) return false
    }
    return true
}

/**
 * This state with every photo that fails [isJpeg] left out, so ones saved before the check, or
 * restored from a crafted backup file, never reach the decoder either. Those people show their
 * letter avatar until they send a photo that passes. Photos the apps make always pass.
 */
internal fun AppState.withoutBadPhotos(): AppState {
    fun ok(photo: String?) = photo == null || isJpeg(photo)
    if (ok(myPhoto) && profiles.values.all { ok(it.photo) }) return this
    return copy(
        myPhoto = myPhoto.takeIf { ok(it) },
        profiles = profiles.mapValues { (_, p) -> if (ok(p.photo)) p else p.copy(photo = null) },
    )
}

private fun startsJpeg(b: ByteArray, i: Int) =
    i + 2 < b.size && b[i] == 0xFF.toByte() && b[i + 1] == 0xD8.toByte() && b[i + 2] == 0xFF.toByte()

/**
 * The width and height in the frame header of the JPEG starting at [start], or null unless it's a
 * sequential (baseline or extended) 8-bit JPEG with one or three components and its header is
 * complete before the first scan. Progressive, lossless, hierarchical and arithmetic-coded JPEGs
 * give null: neither app makes them. A height of 0 (set later by a DNL marker) is returned as it is.
 */
internal fun jpegSize(b: ByteArray, start: Int = 0): Pair<Int, Int>? {
    fun at(i: Int) = b[i].toInt() and 0xFF
    fun word(i: Int) = (at(i) shl 8) or at(i + 1)
    if (start < 0 || start + 2 > b.size || at(start) != 0xFF || at(start + 1) != 0xD8) return null
    var i = start + 2
    var size: Pair<Int, Int>? = null
    while (true) {
        if (i >= b.size || at(i) != 0xFF) return null
        while (i < b.size && at(i) == 0xFF) i++ // fill bytes before a marker
        if (i >= b.size) return null
        val marker = at(i++)
        if (marker in 0xD0..0xD7 || marker == 0x01) continue // markers without a length
        if (marker == 0x00 || marker == 0xD8 || marker == 0xD9) return null
        if (i + 2 > b.size) return null
        val length = word(i) // counts its own two bytes
        if (length < 2 || i + length > b.size) return null
        when (marker) {
            0xC0, 0xC1 -> { // baseline or extended sequential frame
                if (size != null || length < 8) return null
                val components = at(i + 7)
                if (at(i + 2) != 8 || (components != 1 && components != 3) || length != 8 + 3 * components) return null
                size = word(i + 5) to word(i + 3)
            }
            0xC4, 0xC8, 0xCC -> Unit // Huffman tables, reserved, arithmetic conditioning: not frames
            in 0xC2..0xCF, 0xDE -> return null // progressive, lossless, arithmetic or hierarchical
            0xDA -> return size // the first scan: the frame header must have come before it
        }
        i += length
    }
}

package app.opaq.core

import app.opaq.core.crypto.fromBase64
import app.opaq.core.crypto.toBase64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Real 16 px JPEGs from the encoders the apps use, made with test colours only. */
internal object SamplePhotos {
    /** libjpeg-turbo (cjpeg -quality 80), the library behind Android's `Bitmap.compress`. */
    val android = (
        "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAYEBQYFBAYGBQYHBwYIChAKCgkJChQODwwQFxQYGBcUFhYaHSUfGhsjHBYWICwgIyYnKSopGR8tMC0oMCUoKSj/" +
        "2wBDAQcHBwoIChMKChMoGhYaKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCj/wAARCAAQABADASIAAhEBAxEB/8QA" +
        "HwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkK" +
        "FhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXG" +
        "x8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAEC" +
        "AxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOE" +
        "hYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwDyrSfDv3fk" +
        "/Suz0nw70+T9K7HSfDv3fk/Suz0nw7935P0rXHZ5vqLhXiP4dT//2Q=="
    ).fromBase64()

    /** Apple's ImageIO (sips, quality 80), the encoder behind iOS's `UIImageJPEGRepresentation`. */
    val ios = (
        "/9j/4AAQSkZJRgABAQAASABIAAD/4QBMRXhpZgAATU0AKgAAAAgAAYdpAAQAAAABAAAAGgAAAAAAA6ABAAMAAAABAAEAAKACAAQAAAABAAAAEKADAAQAAAAB" +
        "AAAAEAAAAAD/wAARCAAQABADASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIh" +
        "MUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKT" +
        "lJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQF" +
        "BgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZH" +
        "SElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq" +
        "8vP09fb3+Pn6/9sAQwACAgICAgIDAgIDBAMDAwQFBAQEBAUHBQUFBQUHCAcHBwcHBwgICAgICAgICgoKCgoKCwsLCwsNDQ0NDQ0NDQ0N/9sAQwECAgIDAwMG" +
        "AwMGDQkHCQ0NDQ0NDQ0NDQ0NDQ0NDQ0NDQ0NDQ0NDQ0NDQ0NDQ0NDQ0NDQ0NDQ0NDQ0NDQ0NDQ0N/90ABAAB/9oADAMBAAIRAxEAPwD4A8J/Cr/V/uf/AB2v" +
        "pnwn8Kvu/uf/AB2vpPwn8Kv9X+5/8dr6Z8J/Cr/V/uf/AB2vS4w8YPj98j6N/jx/C98//9k="
    ).fromBase64()

    /** An 8 px grey one-component JPEG (libjpeg-turbo), like an Ultra HDR gain map. */
    val grey = (
        "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAYEBQYFBAYGBQYHBwYIChAKCgkJChQODwwQFxQYGBcUFhYaHSUfGhsjHBYWICwgIyYnKSopGR8tMC0oMCUoKSj/" +
        "wAALCAAIAAgBAREA/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEI" +
        "I0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ip" +
        "qrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/9oACAEBAAA/ACv/2Q=="
    ).fromBase64()

    /** [jpeg] with its frame header saying [width] × [height] (the data stays 16 px). */
    fun claiming(jpeg: ByteArray, width: Int, height: Int): ByteArray = jpeg.copyOf().also {
        val sof = frameAt(it)
        it[sof + 5] = (height shr 8).toByte(); it[sof + 6] = height.toByte()
        it[sof + 7] = (width shr 8).toByte(); it[sof + 8] = width.toByte()
    }

    /** Where the frame header's marker (FF C0) is. */
    fun frameAt(jpeg: ByteArray): Int =
        (0 until jpeg.size - 1).first { jpeg[it] == 0xFF.toByte() && jpeg[it + 1] == 0xC0.toByte() }
}

class PhotosTest {
    private fun ok(bytes: ByteArray) = isJpeg(bytes.toBase64())

    @Test
    fun photosFromBothAppsPass() {
        assertEquals(16 to 16, jpegSize(SamplePhotos.android))
        assertEquals(16 to 16, jpegSize(SamplePhotos.ios))
        assertEquals(8 to 8, jpegSize(SamplePhotos.grey))
        assertTrue(ok(SamplePhotos.android))
        assertTrue(ok(SamplePhotos.ios))
        assertTrue(ok(SamplePhotos.grey))
        // The largest either app sends, and the limit itself.
        assertTrue(ok(SamplePhotos.claiming(SamplePhotos.android, 320, 320)))
        assertTrue(ok(SamplePhotos.claiming(SamplePhotos.ios, Photos.MAX_SIDE, Photos.MAX_SIDE)))
    }

    @Test
    fun aPhotoClaimingABigPictureIsRefused() {
        assertEquals(20_000 to 20_000, jpegSize(SamplePhotos.claiming(SamplePhotos.android, 20_000, 20_000)))
        assertFalse(ok(SamplePhotos.claiming(SamplePhotos.android, 20_000, 20_000)))
        assertFalse(ok(SamplePhotos.claiming(SamplePhotos.ios, Photos.MAX_SIDE + 1, 16)))
        assertFalse(ok(SamplePhotos.claiming(SamplePhotos.ios, 16, Photos.MAX_SIDE + 1)))
        assertFalse(ok(SamplePhotos.claiming(SamplePhotos.android, 65_535, 1)))
        // A height left for a later DNL marker, and an empty picture.
        assertFalse(ok(SamplePhotos.claiming(SamplePhotos.android, 16, 0)))
        assertFalse(ok(SamplePhotos.claiming(SamplePhotos.android, 0, 16)))
    }

    @Test
    fun onlySequentialJpegsPass() {
        assertFalse(isJpeg("not base64 at all!"))
        assertFalse(ok(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()) + ByteArray(64)))
        // The start of a JPEG with no frame header (what the first check let through).
        assertFalse(ok(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 16)))
        // Progressive, lossless and arithmetic-coded frames.
        for (marker in listOf(0xC2, 0xC3, 0xC9, 0xCA)) {
            val other = SamplePhotos.android.copyOf().also { it[SamplePhotos.frameAt(it) + 1] = marker.toByte() }
            assertNull(jpegSize(other), "frame marker ${marker.toString(16)}")
            assertFalse(ok(other))
        }
        // 12-bit samples, and four components (CMYK).
        val twelveBit = SamplePhotos.android.copyOf().also { it[SamplePhotos.frameAt(it) + 4] = 12 }
        assertFalse(ok(twelveBit))
        val four = SamplePhotos.android.copyOf().also { it[SamplePhotos.frameAt(it) + 9] = 4 }
        assertFalse(ok(four))
    }

    @Test
    fun aCutOffOrBrokenHeaderIsRefused() {
        val photo = SamplePhotos.android
        val sof = SamplePhotos.frameAt(photo)
        // Cut off before, inside and just after the frame header: no scan, so no answer.
        for (end in listOf(2, 4, sof + 1, sof + 10, sof + 19)) assertFalse(ok(photo.copyOf(end)), "cut at $end")
        // A segment length running past the end, and one too short to hold itself.
        assertFalse(ok(photo.copyOf().also { it[4] = 0x7F }))
        assertFalse(ok(photo.copyOf().also { it[4] = 0; it[5] = 1 }))
        // Two frame headers.
        val header = photo.copyOfRange(sof, sof + 19)
        assertFalse(ok(photo.copyOfRange(0, sof) + header + photo.copyOfRange(sof, photo.size)))
    }

    @Test
    fun everyImageInsideAPhotoIsChecked() {
        val photo = SamplePhotos.android
        // A gain map after the picture, as Android's Ultra HDR photos have, is fine when it's small...
        assertTrue(ok(photo + SamplePhotos.grey))
        // ...but not when it claims a big picture, since Android decodes it too.
        assertFalse(ok(photo + SamplePhotos.claiming(SamplePhotos.grey, 20_000, 20_000)))
        // A big picture hidden in a comment segment, where an MPF segment could point the decoder.
        val hidden = SamplePhotos.claiming(SamplePhotos.grey, 20_000, 20_000)
        val comment = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), ((hidden.size + 2) shr 8).toByte(), (hidden.size + 2).toByte()) + hidden
        val withComment = photo.copyOfRange(0, 2) + comment + photo.copyOfRange(2, photo.size)
        assertEquals(16 to 16, jpegSize(withComment), "check: the picture itself is still small")
        assertFalse(ok(withComment))
        // The same comment holding a small picture passes, and so do up to four images in all, not five.
        val small = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), ((SamplePhotos.grey.size + 2) shr 8).toByte(), (SamplePhotos.grey.size + 2).toByte()) + SamplePhotos.grey
        assertTrue(ok(photo.copyOfRange(0, 2) + small + photo.copyOfRange(2, photo.size)))
        assertTrue(ok(photo + SamplePhotos.grey + SamplePhotos.grey + SamplePhotos.grey))
        assertFalse(ok(photo + SamplePhotos.grey + SamplePhotos.grey + SamplePhotos.grey + SamplePhotos.grey))
    }
}

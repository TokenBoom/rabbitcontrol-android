package com.rabbitcontrol.android.core.host

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HostWallpaperCaptureTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun computeScaledSizePreservesAspectNeverUpscalesAndHandlesEvenAndZero() {
        // Portrait 1200x2670 constrained by height 400 -> 179x400 (even -> 178x400)
        assertEquals(179 to 400, HostWallpaperCapture.computeScaledSize(1200, 2670))
        assertEquals(178 to 400, HostWallpaperCapture.computeScaledSize(1200, 2670, evenDimensions = true))

        // Landscape 2560x1440 constrained by width 640 -> 640x360
        assertEquals(640 to 360, HostWallpaperCapture.computeScaledSize(2560, 1440))
        assertEquals(640 to 360, HostWallpaperCapture.computeScaledSize(2560, 1440, evenDimensions = true))

        // Smaller than max -> does not upscale
        assertEquals(320 to 200, HostWallpaperCapture.computeScaledSize(320, 200))
        assertEquals(321 to 201, HostWallpaperCapture.computeScaledSize(321, 201, evenDimensions = false))
        assertEquals(320 to 200, HostWallpaperCapture.computeScaledSize(321, 201, evenDimensions = true))

        // Invalid dimensions clamp cleanly
        assertEquals(1 to 1, HostWallpaperCapture.computeScaledSize(0, 0))
        assertEquals(2 to 2, HostWallpaperCapture.computeScaledSize(-10, 500, evenDimensions = true))
    }

    @Test
    fun isValidWallpaperJpegEnforcesHeaderAndByteCeiling() {
        val valid = jpegBytes(1024)
        assertTrue(HostWallpaperCapture.isValidWallpaperJpeg(valid))

        val exactMax = jpegBytes(HostWallpaperCapture.MAX_WALLPAPER_BYTES)
        assertTrue(HostWallpaperCapture.isValidWallpaperJpeg(exactMax))

        val tooLarge = jpegBytes(HostWallpaperCapture.MAX_WALLPAPER_BYTES + 1)
        assertFalse(HostWallpaperCapture.isValidWallpaperJpeg(tooLarge))

        assertFalse(HostWallpaperCapture.isValidWallpaperJpeg(null))
        assertFalse(HostWallpaperCapture.isValidWallpaperJpeg(byteArrayOf()))
        assertFalse(HostWallpaperCapture.isValidWallpaperJpeg(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))
        assertFalse(HostWallpaperCapture.isValidWallpaperJpeg(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A)))
    }

    @Test
    fun selectFittingJpegSkipsOversizedAndInvalidCandidates() {
        val oversized = jpegBytes(HostWallpaperCapture.MAX_WALLPAPER_BYTES + 256)
        val nonJpeg = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2)
        val fitting = jpegBytes(4096)

        val chosen = HostWallpaperCapture.selectFittingJpeg(sequenceOf(oversized, nonJpeg, fitting))
        assertArrayEquals(fitting, chosen)

        assertNull(HostWallpaperCapture.selectFittingJpeg(sequenceOf(oversized, nonJpeg)))
    }

    @Test
    fun saveAndLoadPreviewFileRoundTripsValidJpegAndRejectsInvalid() {
        val file = File(tempFolder.root, "nested/host-wallpaper-preview.jpg")
        val valid = jpegBytes(2048)

        assertTrue(HostWallpaperCapture.savePreviewToFile(file, valid))
        assertArrayEquals(valid, HostWallpaperCapture.loadPreviewFromFile(file))

        val oversized = jpegBytes(HostWallpaperCapture.MAX_WALLPAPER_BYTES + 10)
        assertFalse(HostWallpaperCapture.savePreviewToFile(file, oversized))
        // Previous valid file remains intact when invalid save is rejected
        assertArrayEquals(valid, HostWallpaperCapture.loadPreviewFromFile(file))

        // Corrupt file on disk is rejected by loadPreviewFromFile
        file.writeBytes(byteArrayOf(1, 2, 3, 4, 5))
        assertNull(HostWallpaperCapture.loadPreviewFromFile(file))
    }

    private fun jpegBytes(size: Int): ByteArray {
        val out = ByteArray(size)
        if (size >= 3) {
            out[0] = 0xFF.toByte()
            out[1] = 0xD8.toByte()
            out[2] = 0xFF.toByte()
        }
        return out
    }
}

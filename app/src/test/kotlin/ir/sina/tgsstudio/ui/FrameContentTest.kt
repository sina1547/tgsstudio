package ir.sina.tgsstudio.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameContentTest {
    @Test
    fun transparentExportTreatsOnlyNonZeroAlphaAsVisible() {
        assertFalse(hasVisiblePixels(intArrayOf(0x00000000, 0x00ffffff), 2, null))
        assertTrue(hasVisiblePixels(intArrayOf(0x00000000, 0x01000000), 2, null))
    }

    @Test
    fun opaqueExportIgnoresBackgroundAndFindsDifferentPixels() {
        val background = 0xff000000.toInt()
        assertFalse(hasVisiblePixels(intArrayOf(background, background), 2, background))
        assertTrue(hasVisiblePixels(intArrayOf(background, 0xffffffff.toInt()), 2, background))
    }

    @Test
    fun emptyPixelBuffersAreNotVisible() {
        assertFalse(hasVisiblePixels(intArrayOf(), 0, null))
        assertFalse(hasVisiblePixels(intArrayOf(0xffffffff.toInt()), 0, null))
    }
}

package ir.sina.tgsstudio.ui

import ir.sina.tgsstudio.editor.Mask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TextRasterTest {
    @Test
    fun glyphOutlinesUseCubicHandlesAndPreserveCounterWinding() {
        val size = 64
        val mask = Mask(size, size, BooleanArray(size * size) { index ->
            val x = index % size - 32
            val y = index / size - 32
            val radiusSquared = x * x + y * y
            radiusSquared <= 24 * 24 && radiusSquared >= 10 * 10
        })
        val outlines = TextRaster.outlines(mask, tolerance = 1.0)
        assertEquals("A donut glyph has an outer contour and a counter", 2, outlines.size)
        assertTrue("Curved boundaries must contain cubic handles", outlines.any { contour ->
            contour.outT.any { abs(it) > 1e-6 } && contour.inT.any { abs(it) > 1e-6 }
        })
        fun signedArea(v: DoubleArray): Double {
            val count = v.size / 2
            return (0 until count).sumOf { i ->
                val j = (i + 1) % count
                v[i * 2] * v[j * 2 + 1] - v[j * 2] * v[i * 2 + 1]
            } / 2.0
        }
        assertTrue("The counter must keep opposite winding from the outer glyph contour",
            signedArea(outlines[0].v) * signedArea(outlines[1].v) < 0.0)
    }
}

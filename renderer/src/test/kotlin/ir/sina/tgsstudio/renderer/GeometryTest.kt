package ir.sina.tgsstudio.renderer

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

fun near(expected: Double, actual: Double, eps: Double = 1e-6, msg: String = "") =
    assertTrue(abs(expected - actual) <= eps, "$msg expected $expected but was $actual")

class GeometryTest {
    @Test fun affineComposition() {
        val m = Affine.translate(10.0, 0.0) * Affine.scale(2.0, 2.0)  // scale first, then translate
        near(12.0, m.mapX(1.0, 0.0)); near(0.0, m.mapY(1.0, 0.0))
        val r = Affine.rotate(90.0) // clockwise on a y-down screen: +x maps to +y
        near(0.0, r.mapX(1.0, 0.0)); near(1.0, r.mapY(1.0, 0.0))
    }

    @Test fun lineLengthAndSlice() {
        val line = Cubic(0.0, 0.0, 0.0, 0.0, 100.0, 0.0, 100.0, 0.0)
        near(100.0, line.length, 0.5)
        val s = line.slice(25.0, 75.0)
        near(25.0, s.x0, 0.5); near(75.0, s.x3, 0.5)
    }

    @Test fun ellipseLengthIsCircumference() {
        near(Math.PI * 100, Shapes.ellipse(0.0, 0.0, 100.0, 100.0).length, 0.5)
    }

    @Test fun roundedRectPerimeter() {
        val c = Shapes.rect(0.0, 0.0, 100.0, 60.0, 10.0)
        near(2 * (80 + 40) + 2 * Math.PI * 10, c.length, 0.2)
    }

    @Test fun roundedCornersModifierCutsSharpRectangleCorners() {
        val sharp = Shapes.rect(0.0, 0.0, 100.0, 60.0, 0.0)
        val rounded = sharp.rounded(10.0)
        assertEquals(true, rounded.closed)
        assertEquals(8, rounded.segments.size)
        near(40.0, rounded.segments[0].x0, 0.5)
        near(-30.0, rounded.segments[0].y0, 0.5)
        assertTrue(rounded.length < sharp.length)
    }

    @Test fun roundedCornersKeepFiniteTangentAlignedObliqueGeometry() {
        val line = Contour(listOf(
            Cubic(0.0, 0.0, 0.0, 0.0, 50.0, 0.0, 50.0, 0.0),
            Cubic(50.0, 0.0, 50.0, 0.0, 75.0, 43.3012701892, 75.0, 43.3012701892),
        ), false)
        val result = line.rounded(8.0)
        assertEquals(3, result.segments.size)
        assertTrue(result.segments.all { it.length.isFinite() })
        val arc = result.segments[1]
        assertTrue(arc.x1 >= arc.x0)
        assertTrue(arc.y2 <= arc.y3)
    }

    @Test fun roundedCornersDoNotDuplicateSegmentsAndStayContinuousOnClosedPaths() {
        val sharp = Shapes.rect(0.0, 0.0, 120.0, 80.0, 0.0)
        val rounded = sharp.rounded(12.0)
        assertEquals(8, rounded.segments.size)
        assertTrue(rounded.length < sharp.length)
        for (i in rounded.segments.indices) {
            val current = rounded.segments[i]
            val next = rounded.segments[(i + 1) % rounded.segments.size]
            near(current.x3, next.x0, 1e-5, "closed x continuity at $i")
            near(current.y3, next.y0, 1e-5, "closed y continuity at $i")
        }
    }

    @Test fun roundedCornersRespectAcuteAndObtusePolylineJoins() {
        fun path(endX: Double, endY: Double) = Contour(listOf(
            Cubic(0.0, 0.0, 0.0, 0.0, 60.0, 0.0, 60.0, 0.0),
            Cubic(60.0, 0.0, 60.0, 0.0, endX, endY, endX, endY),
        ), false)
        for ((x, y) in listOf(45.0 to 45.0, 90.0 to 24.0, 35.0 to 85.0)) {
            val source = path(x, y)
            val rounded = source.rounded(9.0)
            assertEquals(3, rounded.segments.size)
            near(rounded.segments[0].x3, rounded.segments[1].x0, 1e-5)
            near(rounded.segments[1].x3, rounded.segments[2].x0, 1e-5)
            near(rounded.segments[1].y3, rounded.segments[2].y0, 1e-5)
            assertTrue(rounded.segments.all { it.length.isFinite() })
            assertTrue(rounded.length < source.length)
        }
    }

    @Test fun roundedCornersClampToShortSegments() {
        val line = Contour(listOf(
            Cubic(0.0, 0.0, 0.0, 0.0, 5.0, 0.0, 5.0, 0.0),
            Cubic(5.0, 0.0, 5.0, 0.0, 5.0, 5.0, 5.0, 5.0),
        ), false)
        val result = line.rounded(100.0)
        assertEquals(false, result.closed)
        assertTrue(result.segments.all { it.length.isFinite() })
    }

    @Test fun bezierFromLottieVertices() {
        val b = Bezier(true, doubleArrayOf(0.0, 0.0, 10.0, 0.0, 10.0, 10.0), DoubleArray(6), DoubleArray(6))
        val c = b.toContour()
        assertEquals(3, c.segments.size) // closed triangle
        near(0.0, c.segments.last().x3); near(0.0, c.segments.last().y3)
    }

    @Test fun standardRoundedRectangleBottomCornersKeepCorrectTangentsBeforeIndependentEditing() {
        val c = Shapes.rect(0.0, 0.0, 100.0, 60.0, 10.0)
        val bottomRight = c.segments[1]
        val bottomLeft = c.segments[3]

        assertTrue(bottomRight.x2 > bottomRight.x3)
        near(bottomRight.y3, bottomRight.y2)
        assertTrue(bottomLeft.x1 < bottomLeft.x0)
        near(bottomLeft.y0, bottomLeft.y1)
        assertTrue(bottomLeft.y2 > bottomLeft.y3)
    }

    @Test fun independentlyRoundedRectangleBottomCornersHaveCorrectBezierTangents() {
        val c = Shapes.rectCorners(0.0, 0.0, 100.0, 60.0, 0.0, 0.0, 10.0, 10.0)
        val bottomRight = c.segments[1]
        val bottomLeft = c.segments[3]

        // Bottom-right ends while travelling left: its second control point must sit right of the end.
        assertTrue(bottomRight.x2 > bottomRight.x3)
        near(bottomRight.y3, bottomRight.y2)

        // Bottom-left starts travelling left and ends travelling up.
        assertTrue(bottomLeft.x1 < bottomLeft.x0)
        near(bottomLeft.y0, bottomLeft.y1)
        assertTrue(bottomLeft.y2 > bottomLeft.y3)
    }

    @Test fun independentlyRoundedRectangleCornersKeepTheirOwnRadii() {
        val c = Shapes.rectCorners(0.0, 0.0, 100.0, 60.0, 5.0, 10.0, 15.0, 20.0)
        assertTrue(c.closed)
        assertEquals(8, c.segments.size)
        near(-20.0, c.segments[0].y0)
        near(-15.0, c.segments[1].x3 - c.segments[1].x0)
        near(10.0, c.segments[7].y3 - c.segments[7].y0)
    }
}

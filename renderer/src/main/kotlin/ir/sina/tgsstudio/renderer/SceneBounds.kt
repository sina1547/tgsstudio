package ir.sina.tgsstudio.renderer

import ir.sina.tgsstudio.document.LottieDocument
import kotlin.math.ceil
import kotlin.math.sqrt

/** Conservative visible geometry bounds in composition coordinates, including stroke extents. */
data class SceneBounds(
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double,
) {
    val width: Double get() = (right - left).coerceAtLeast(0.0)
    val height: Double get() = (bottom - top).coerceAtLeast(0.0)
    val centerX: Double get() = (left + right) / 2.0
    val centerY: Double get() = (top + bottom) / 2.0

    fun inside(width: Double, height: Double, margin: Double = 0.0): Boolean =
        left >= margin && top >= margin && right <= width - margin && bottom <= height - margin
}

/**
 * Samples the actual renderer scene rather than raw path coordinates. This includes layer-parent,
 * nested-group and precomposition transforms, animated geometry, and the visible stroke envelope.
 * Non-inverted alpha/luma mattes also clip the bounds: geometry outside its matte is not visible
 * and must not cause Telegram export to scale or translate otherwise correctly placed artwork.
 */
object SceneBoundsScanner {
    fun scan(
        document: LottieDocument,
        startFrame: Double = document.inPoint,
        endFrame: Double = document.outPoint,
        maxSamples: Int = 180,
    ): SceneBounds? {
        val span = endFrame - startFrame
        if (!startFrame.isFinite() || !endFrame.isFinite() || span <= 0.0 || maxSamples <= 0) return null
        val samples = ceil(span).toInt().coerceIn(1, maxSamples)
        val step = span / samples
        val builder = SceneBuilder(document)
        val accumulator = Accumulator()
        repeat(samples) { index ->
            val frame = startFrame + index * step
            accumulator.include(builder.build(frame))
        }
        return accumulator.result()
    }

    private class Accumulator {
        private var minX = Double.POSITIVE_INFINITY
        private var minY = Double.POSITIVE_INFINITY
        private var maxX = Double.NEGATIVE_INFINITY
        private var maxY = Double.NEGATIVE_INFINITY

        fun include(scene: Scene) {
            visit(scene.layers, Affine.IDENTITY, 1.0, null)
        }

        private fun visit(
            layers: List<SceneLayer>,
            outer: Affine,
            inheritedOpacity: Double,
            inheritedClip: SceneBounds?,
            applyMattes: Boolean = true,
        ) {
            for (layer in layers) {
                val opacity = inheritedOpacity * layer.opacity
                if (opacity <= 1e-8) continue
                val layerMatrix = outer * layer.matrix
                val hasMatteClip = applyMattes && layer.matte?.inverted == false
                val matteClip = if (hasMatteClip) layer.matte?.let { boundsOf(it.layer, outer) } else null
                if (hasMatteClip && matteClip == null) continue
                val clip = if (inheritedClip != null && matteClip != null) {
                    intersect(inheritedClip, matteClip) ?: continue
                } else inheritedClip ?: matteClip

                for (item in layer.items) {
                    if (item.paint.opacity * opacity <= 1e-8) continue
                    val matrix = layerMatrix * item.matrix
                    val strokeRadius = item.stroke?.let { stroke ->
                        val miterExpansion = if (stroke.join == Join.MITER)
                            stroke.miterLimit.takeIf { it.isFinite() }?.coerceAtLeast(1.0) ?: 1.0
                        else 1.0
                        val alignmentExpansion = if (stroke.alignment == 2) 1.0 else 0.5
                        stroke.width.takeIf { it.isFinite() }?.coerceAtLeast(0.0)?.let {
                            it * maxScale(matrix) * miterExpansion * alignmentExpansion
                        } ?: 0.0
                    } ?: 0.0
                    val itemBounds = PointBounds()
                    for (contour in item.contours) {
                        for (segment in contour.segments) {
                            val points = segment.flatten(16)
                            var index = 0
                            while (index + 1 < points.size) {
                                val x = matrix.mapX(points[index], points[index + 1])
                                val y = matrix.mapY(points[index], points[index + 1])
                                itemBounds.include(x, y, strokeRadius)
                                index += 2
                            }
                        }
                    }
                    val itemResult = itemBounds.result() ?: continue
                    val visible = if (clip == null) itemResult else intersect(itemResult, clip)
                    if (visible != null) includeBounds(visible)
                }
                visit(layer.children, layerMatrix, opacity, clip, applyMattes)
            }
        }

        /** Compute a matte's geometric envelope without recursively applying its own matte. */
        private fun boundsOf(layer: SceneLayer, outer: Affine): SceneBounds? {
            val bounds = Accumulator()
            bounds.visit(listOf(layer), outer, 1.0, null, applyMattes = false)
            return bounds.result()
        }

        private fun intersect(a: SceneBounds, b: SceneBounds): SceneBounds? {
            val left = maxOf(a.left, b.left)
            val top = maxOf(a.top, b.top)
            val right = minOf(a.right, b.right)
            val bottom = minOf(a.bottom, b.bottom)
            return if (right < left || bottom < top) null else SceneBounds(left, top, right, bottom)
        }

        private fun maxScale(matrix: Affine): Double {
            val trace = matrix.a * matrix.a + matrix.b * matrix.b + matrix.c * matrix.c + matrix.d * matrix.d
            val determinant = matrix.a * matrix.d - matrix.b * matrix.c
            val discriminant = (trace * trace - 4.0 * determinant * determinant).coerceAtLeast(0.0)
            return sqrt((trace + sqrt(discriminant)) / 2.0).takeIf { it.isFinite() } ?: 0.0
        }

        private fun includeBounds(bounds: SceneBounds) {
            minX = minOf(minX, bounds.left)
            minY = minOf(minY, bounds.top)
            maxX = maxOf(maxX, bounds.right)
            maxY = maxOf(maxY, bounds.bottom)
        }

        fun result(): SceneBounds? =
            if (minX.isFinite() && minY.isFinite() && maxX.isFinite() && maxY.isFinite())
                SceneBounds(minX, minY, maxX, maxY)
            else null
    }

    private class PointBounds {
        private var minX = Double.POSITIVE_INFINITY
        private var minY = Double.POSITIVE_INFINITY
        private var maxX = Double.NEGATIVE_INFINITY
        private var maxY = Double.NEGATIVE_INFINITY

        fun include(x: Double, y: Double, radius: Double) {
            if (!x.isFinite() || !y.isFinite()) return
            minX = minOf(minX, x - radius)
            minY = minOf(minY, y - radius)
            maxX = maxOf(maxX, x + radius)
            maxY = maxOf(maxY, y + radius)
        }

        fun result(): SceneBounds? =
            if (minX.isFinite() && minY.isFinite() && maxX.isFinite() && maxY.isFinite())
                SceneBounds(minX, minY, maxX, maxY)
            else null
    }
}

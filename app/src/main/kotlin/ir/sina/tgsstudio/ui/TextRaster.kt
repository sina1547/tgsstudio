package ir.sina.tgsstudio.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import ir.sina.tgsstudio.editor.Mask
import ir.sina.tgsstudio.renderer.Bezier
import java.nio.ByteBuffer
import kotlin.math.ceil

/**
 * Renders text with Android's shaping/layout engine before vector conversion.
 * Supports the persisted imported TTF/OTF font path, mixed RTL/LTR text and explicit line breaks.
 * TGS has no live-text primitive, so text is converted to editable vector strokes.
 */
object TextRaster {
    fun mask(
        text: String,
        sizePx: Float = 220f,
        bold: Boolean = false,
        fontPath: String? = null,
        lineSpacingMultiplier: Float = 1f,
        italic: Boolean = false,
        fontFamily: String? = null,
        alignment: Int = 2,
        tracking: Float = 0f,
        wrapWidth: Int? = null,
        lineHeightPx: Float? = null,
        fontWeight: Int? = null,
    ): Mask? {
        if (text.isBlank()) return null
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = sizePx.coerceIn(12f, 600f)
            color = android.graphics.Color.BLACK
            val resolvedWeight = fontWeight?.coerceIn(100, 900) ?: if (bold) 700 else 400
            val style = (if (resolvedWeight >= 600) Typeface.BOLD else Typeface.NORMAL) or (if (italic) Typeface.ITALIC else 0)
            val baseTypeface = if (!fontPath.isNullOrBlank()) {
                runCatching { Typeface.createFromFile(fontPath) }.getOrNull() ?: return null
            } else {
                fontFamily?.takeIf { it.isNotBlank() }?.let { Typeface.create(it, Typeface.NORMAL) } ?: Typeface.DEFAULT
            }
            this.typeface = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                Typeface.create(baseTypeface, resolvedWeight, italic)
            } else Typeface.create(baseTypeface, style)
            letterSpacing = if (sizePx > 0f) tracking / sizePx else 0f
        }
        val measuredWidth = text.split('\n').maxOfOrNull { paint.measureText(it) } ?: 0f
        val pad = 12
        val layoutWidth = (wrapWidth ?: ceil(measuredWidth).toInt()).coerceIn(8, 4096)
        val textAlignment = when (alignment) {
            1 -> Layout.Alignment.ALIGN_OPPOSITE
            2 -> Layout.Alignment.ALIGN_CENTER
            else -> Layout.Alignment.ALIGN_NORMAL
        }
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, layoutWidth)
            .setAlignment(textAlignment)
            .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .setIncludePad(false)
            .apply {
                if (lineHeightPx != null) setLineSpacing((lineHeightPx - paint.textSize).coerceAtLeast(0f), 1f)
                else setLineSpacing(0f, lineSpacingMultiplier.coerceIn(0.8f, 2.5f))
            }
            .build()
        val w = (layoutWidth + pad * 2).coerceIn(8, 4096)
        val h = (layout.height + pad * 2).coerceIn(8, 2048)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        val canvas = Canvas(bmp)
        canvas.save()
        canvas.translate(pad.toFloat(), pad.toFloat())
        layout.draw(canvas)
        canvas.restore()
        val buf = ByteBuffer.allocate(bmp.byteCount)
        bmp.copyPixelsToBuffer(buf)
        val bytes = buf.array()
        val stride = bmp.rowBytes
        val ink = BooleanArray(w * h) { i ->
            (bytes[(i / w) * stride + (i % w)].toInt() and 0xFF) > 127
        }
        bmp.recycle()
        return Mask(w, h, ink)
    }

    data class VectorTextOutlines(val width: Int, val height: Int, val contours: List<Bezier>)

    /**
     * Extracts actual Android font glyph paths. Unlike [mask] + [outlines], this does not
     * trace a bitmap: Paint.getTextPath returns the font's vector glyph contours after Android
     * text layout/shaping, including closed counter contours.
     */
    fun vectorOutlines(
        text: String,
        sizePx: Float = 220f,
        bold: Boolean = false,
        fontPath: String? = null,
        lineSpacingMultiplier: Float = 1f,
        italic: Boolean = false,
        fontFamily: String? = null,
        alignment: Int = 2,
        tracking: Float = 0f,
        wrapWidth: Int? = null,
        lineHeightPx: Float? = null,
        tolerance: Double = 1.0,
        fontWeight: Int? = null,
    ): VectorTextOutlines? {
        if (text.isBlank() || text.length > 16_384) return null
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = sizePx.coerceIn(12f, 600f)
            val resolvedWeight = fontWeight?.coerceIn(100, 900) ?: if (bold) 700 else 400
            val style = (if (resolvedWeight >= 600) Typeface.BOLD else Typeface.NORMAL) or (if (italic) Typeface.ITALIC else 0)
            val baseTypeface = if (!fontPath.isNullOrBlank()) {
                runCatching { Typeface.createFromFile(fontPath) }.getOrNull() ?: return null
            } else {
                fontFamily?.takeIf { it.isNotBlank() }?.let { Typeface.create(it, Typeface.NORMAL) } ?: Typeface.DEFAULT
            }
            typeface = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                Typeface.create(baseTypeface, resolvedWeight, italic)
            } else Typeface.create(baseTypeface, style)
            letterSpacing = if (sizePx > 0f) tracking / sizePx else 0f
        }
        val measuredWidth = text.split('\n').maxOfOrNull { paint.measureText(it) } ?: 0f
        val pad = 12
        val layoutWidth = (wrapWidth ?: ceil(measuredWidth).toInt()).coerceIn(8, 4096)
        val textAlignment = when (alignment) {
            1 -> Layout.Alignment.ALIGN_OPPOSITE
            2 -> Layout.Alignment.ALIGN_CENTER
            else -> Layout.Alignment.ALIGN_NORMAL
        }
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, layoutWidth)
            .setAlignment(textAlignment)
            .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .setIncludePad(false)
            .apply {
                if (lineHeightPx != null) setLineSpacing((lineHeightPx - paint.textSize).coerceAtLeast(0f), 1f)
                else setLineSpacing(0f, lineSpacingMultiplier.coerceIn(0.8f, 2.5f))
            }
            .build()
        val width = (layoutWidth + pad * 2).coerceIn(8, 4096)
        val height = (layout.height + pad * 2).coerceIn(8, 2048)
        val glyphPath = android.graphics.Path()
        for (line in 0 until layout.lineCount) {
            val start = layout.getLineStart(line)
            val end = layout.getLineVisibleEnd(line)
            if (end <= start) continue
            paint.getTextPath(
                text, start, end,
                pad + layout.getLineLeft(line),
                pad + layout.getLineBaseline(line).toFloat(),
                glyphPath,
            )
        }
        val contours = pathOutlines(glyphPath, tolerance)
        return contours.takeIf { it.isNotEmpty() }?.let { VectorTextOutlines(width, height, it) }
    }

    /** Converts closed native glyph contours into editable cubic Bezier paths without rasterizing. */
    private fun pathOutlines(path: android.graphics.Path, tolerance: Double): List<Bezier> {
        val measure = android.graphics.PathMeasure(path, false)
        val contours = ArrayList<Bezier>()
        var remainingPoints = 250_000
        do {
            val length = measure.length
            if (length > 0f && measure.isClosed && remainingPoints >= 8) {
                val step = tolerance.coerceIn(0.35, 4.0).toFloat()
                val samples = kotlin.math.ceil(length / step).toInt().coerceIn(8, minOf(8192, remainingPoints))
                val position = FloatArray(2)
                val points = ArrayList<Pair<Double, Double>>(samples)
                for (i in 0 until samples) {
                    if (measure.getPosTan(length * i / samples, position, null)) {
                        points += position[0].toDouble() to position[1].toDouble()
                    }
                }
                if (points.size >= 3) contours += fitClosedContour(points)
                remainingPoints -= points.size
            }
            if (remainingPoints < 8) break
        } while (measure.nextContour())
        return contours
    }
    /** Converts the rendered glyph mask to closed vector contours (outer edges and counters). */
    fun outlines(mask: Mask, tolerance: Double = 1.25): List<Bezier> {
        val w = mask.width
        val stride = w + 1
        val edges = LinkedHashMap<Long, MutableList<Long>>()
        fun key(x: Int, y: Int) = y.toLong() * stride + x
        fun edge(x1: Int, y1: Int, x2: Int, y2: Int) {
            edges.getOrPut(key(x1, y1)) { ArrayList() }.add(key(x2, y2))
        }
        for (y in 0 until mask.height) for (x in 0 until w) {
            if (!mask[x, y]) continue
            if (!mask[x, y - 1]) edge(x, y, x + 1, y)
            if (!mask[x + 1, y]) edge(x + 1, y, x + 1, y + 1)
            if (!mask[x, y + 1]) edge(x + 1, y + 1, x, y + 1)
            if (!mask[x - 1, y]) edge(x, y + 1, x, y)
        }
        val contours = ArrayList<Bezier>()
        while (edges.isNotEmpty()) {
            val start = edges.keys.first()
            var current = start
            val points = ArrayList<Pair<Double, Double>>()
            points += (current % stride).toDouble() to (current / stride).toDouble()
            var guard = edges.values.sumOf { it.size } + 2
            while (guard-- > 0) {
                val nexts = edges[current] ?: break
                if (nexts.isEmpty()) { edges.remove(current); break }
                val next = nexts.removeAt(0)
                if (nexts.isEmpty()) edges.remove(current)
                current = next
                if (current == start) break
                points += (current % stride).toDouble() to (current / stride).toDouble()
            }
            if (current != start || points.size < 4) continue
            val simplified = simplifyClosed(points, tolerance)
            if (simplified.size < 3) continue
            contours += fitClosedContour(simplified)
        }
        return contours
    }


    /**
     * Convert the simplified glyph boundary into cubic Bezier geometry.
     * Smooth spans use Catmull-Rom-derived handles; detected corners keep zero
     * handles so stems, terminals and counters remain crisp. Contour direction
     * is unchanged, preserving opposite winding for glyph counters.
     */
    private fun fitClosedContour(points: List<Pair<Double, Double>>): Bezier {
        val count = points.size
        val vertices = DoubleArray(count * 2)
        val incoming = DoubleArray(count * 2)
        val outgoing = DoubleArray(count * 2)
        points.forEachIndexed { i, point ->
            vertices[i * 2] = point.first
            vertices[i * 2 + 1] = point.second
        }
        for (i in 0 until count) {
            val previous = points[(i - 1 + count) % count]
            val current = points[i]
            val next = points[(i + 1) % count]
            val dx1 = current.first - previous.first
            val dy1 = current.second - previous.second
            val dx2 = next.first - current.first
            val dy2 = next.second - current.second
            val len1 = kotlin.math.hypot(dx1, dy1)
            val len2 = kotlin.math.hypot(dx2, dy2)
            if (len1 <= 1e-6 || len2 <= 1e-6) continue
            val directionCosine = ((dx1 * dx2 + dy1 * dy2) / (len1 * len2)).coerceIn(-1.0, 1.0)
            // Do not round genuine corners; smooth only gently turning boundary spans.
            if (directionCosine < 0.55) continue
            val hx = (next.first - previous.first) / 6.0
            val hy = (next.second - previous.second) / 6.0
            outgoing[i * 2] = hx
            outgoing[i * 2 + 1] = hy
            incoming[i * 2] = -hx
            incoming[i * 2 + 1] = -hy
        }
        return Bezier(true, vertices, incoming, outgoing)
    }

    private fun simplifyClosed(points: List<Pair<Double, Double>>, epsilon: Double): List<Pair<Double, Double>> {
        if (points.size <= 4) return points
        val origin = points.first()
        val split = points.indices.maxByOrNull { i ->
            val dx = points[i].first - origin.first
            val dy = points[i].second - origin.second
            dx * dx + dy * dy
        } ?: return points
        if (split <= 1 || split >= points.lastIndex) return points
        val a = simplifyOpen(points.subList(0, split + 1), epsilon)
        val bInput = points.subList(split, points.size) + listOf(points.first())
        val b = simplifyOpen(bInput, epsilon)
        return (a.dropLast(1) + b.dropLast(1)).distinct()
    }

    private fun simplifyOpen(points: List<Pair<Double, Double>>, epsilon: Double): List<Pair<Double, Double>> {
        if (points.size <= 2) return points
        val a = points.first()
        val b = points.last()
        val dx = b.first - a.first
        val dy = b.second - a.second
        val len2 = dx * dx + dy * dy
        var farthest = 0
        var maxDistance = 0.0
        for (i in 1 until points.lastIndex) {
            val p = points[i]
            val t = if (len2 == 0.0) 0.0 else (((p.first - a.first) * dx + (p.second - a.second) * dy) / len2).coerceIn(0.0, 1.0)
            val ex = p.first - (a.first + t * dx)
            val ey = p.second - (a.second + t * dy)
            val distance = kotlin.math.sqrt(ex * ex + ey * ey)
            if (distance > maxDistance) { maxDistance = distance; farthest = i }
        }
        if (maxDistance <= epsilon || farthest == 0) return listOf(a, b)
        return simplifyOpen(points.subList(0, farthest + 1), epsilon).dropLast(1) +
            simplifyOpen(points.subList(farthest, points.size), epsilon)
    }
}

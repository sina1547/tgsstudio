package ir.sina.tgsstudio.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.net.Uri
import android.media.MediaMetadataRetriever
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.graphics.Typeface
import android.os.Build
import android.util.Base64
import android.util.LruCache
import java.io.ByteArrayOutputStream
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import ir.sina.tgsstudio.renderer.Affine
import ir.sina.tgsstudio.renderer.Cap
import ir.sina.tgsstudio.renderer.Contour
import ir.sina.tgsstudio.renderer.Gradient
import ir.sina.tgsstudio.renderer.MatteLuma
import ir.sina.tgsstudio.renderer.Join
import ir.sina.tgsstudio.renderer.PaintItem
import ir.sina.tgsstudio.renderer.Scene
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ir.sina.tgsstudio.renderer.SceneLayer
import ir.sina.tgsstudio.renderer.SceneText

fun Affine.toMatrix(): Matrix = Matrix(
    floatArrayOf(
        a.toFloat(), b.toFloat(), 0f, 0f,
        c.toFloat(), d.toFloat(), 0f, 0f,
        0f, 0f, 1f, 0f,
        e.toFloat(), f.toFloat(), 0f, 1f,
    ),
)

fun List<Contour>.toPath(evenOdd: Boolean = false): Path = Path().also { p ->
    p.fillType = if (evenOdd) PathFillType.EvenOdd else PathFillType.NonZero
    for (c in this) {
        val first = c.segments.firstOrNull() ?: continue
        p.moveTo(first.x0.toFloat(), first.y0.toFloat())
        for (s in c.segments) p.cubicTo(s.x1.toFloat(), s.y1.toFloat(), s.x2.toFloat(), s.y2.toFloat(), s.x3.toFloat(), s.y3.toFloat())
        if (c.closed) p.close()
    }
}

/** Bound offscreen compositing to the active clip; giant fixed layers can exceed GPU texture limits. */
internal fun offscreenLayerBounds(left: Int, top: Int, right: Int, bottom: Int): Rect? =
    if (right <= left || bottom <= top) null
    else Rect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())

private fun androidx.compose.ui.graphics.Canvas.currentLayerBounds(): Rect {
    val clip = android.graphics.Rect()
    return if (nativeCanvas.getClipBounds(clip)) {
        offscreenLayerBounds(clip.left, clip.top, clip.right, clip.bottom) ?: Rect(0f, 0f, 1f, 1f)
    } else Rect(0f, 0f, 1f, 1f)
}

/** Draws a [Scene] in document coordinates. Alpha, masks and alpha mattes use offscreen layers only where needed. */
fun DrawScope.drawScene(scene: Scene, contentResolver: ContentResolver? = null) {
    for (l in scene.layers) drawSceneLayer(l, contentResolver)
}

private fun DrawScope.drawSceneLayer(l: SceneLayer, contentResolver: ContentResolver?) {
    val needsLayer = l.opacity < 0.999 || l.matte != null || l.blendMode != 0
    if (!needsLayer) { drawLayerBody(l, contentResolver); return }
    drawIntoCanvas { canvas ->
        canvas.saveLayer(canvas.currentLayerBounds(), Paint().apply {
            alpha = l.opacity.toFloat().coerceIn(0f, 1f)
            blendMode = l.blendMode.toComposeBlendMode()
        })
        drawLayerBody(l, contentResolver)
        l.matte?.let { m ->
            if (!m.luma) {
                canvas.saveLayer(canvas.currentLayerBounds(), Paint().apply {
                    blendMode = if (m.inverted) BlendMode.DstOut else BlendMode.DstIn
                })
                drawSceneLayer(m.layer, contentResolver)
                canvas.restore()
            } else {
                // Luma is an alpha operation, not a grayscale color operation. First convert
                // source RGB to luminance in the alpha channel, then multiply by the source
                // alpha in a second pass. This preserves transparent/partially-transparent
                // matte pixels and source-layer opacity instead of accidentally treating every
                // non-transparent matte pixel as fully opaque.
                canvas.saveLayer(canvas.currentLayerBounds(), Paint().apply {
                    blendMode = if (m.inverted) BlendMode.DstOut else BlendMode.DstIn
                })
                canvas.saveLayer(canvas.currentLayerBounds(), Paint().apply {
                    colorFilter = ColorFilter.colorMatrix(ColorMatrix(MatteLuma.colorMatrix()))
                })
                drawSceneLayer(m.layer.withOpacity(1.0), contentResolver)
                canvas.restore()
                canvas.saveLayer(canvas.currentLayerBounds(), Paint().apply { blendMode = BlendMode.DstIn })
                drawSceneLayer(m.layer, contentResolver)
                canvas.restore()
                canvas.restore()
            }
        }
        canvas.restore()
    }
}

private fun SceneLayer.withOpacity(value: Double): SceneLayer = SceneLayer(
    ref, name, matrix, value, items, children, masks, matte, blendMode,
    imageData, imageWidth, imageHeight, videoPath, videoTimeUs, text, imagePath,
)

private fun Int.toComposeBlendMode(): BlendMode = when (this) {
    1 -> BlendMode.Multiply
    2 -> BlendMode.Screen
    3 -> BlendMode.Overlay
    4 -> BlendMode.Darken
    5 -> BlendMode.Lighten
    6 -> BlendMode.ColorDodge
    7 -> BlendMode.ColorBurn
    8 -> BlendMode.Hardlight
    9 -> BlendMode.Softlight
    10 -> BlendMode.Difference
    11 -> BlendMode.Exclusion
    12 -> BlendMode.Hue
    13 -> BlendMode.Saturation
    14 -> BlendMode.Color
    15 -> BlendMode.Luminosity
    16 -> BlendMode.Plus
    else -> BlendMode.SrcOver
}

private const val MAX_MEDIA_BITMAP_DIMENSION = 2048

private fun sampledImageSize(width: Int, height: Int): Int {
    var sample = 1
    val largest = maxOf(width, height).coerceAtLeast(1)
    while (largest / sample > MAX_MEDIA_BITMAP_DIMENSION) sample *= 2
    return sample
}

private fun imageBitmapCache(): LruCache<String, androidx.compose.ui.graphics.ImageBitmap> =
    object : LruCache<String, androidx.compose.ui.graphics.ImageBitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: androidx.compose.ui.graphics.ImageBitmap): Int =
            (value.width.toLong() * value.height.toLong() * 4L / 1024L).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
    }

private object EmbeddedImageCache {
    private val cache = imageBitmapCache()
    @Synchronized
    fun get(dataUri: String): androidx.compose.ui.graphics.ImageBitmap? {
        val key = "${dataUri.length}:${dataUri.hashCode()}"
        cache.get(key)?.let { return it }
        val payload = dataUri.substringAfter("base64,", "")
        if (payload.isBlank() || payload.length > 44_739_244) return null
        val bytes = runCatching { Base64.decode(payload, Base64.DEFAULT) }.getOrNull() ?: return null
        if (bytes.size > 32 * 1024 * 1024) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply { inSampleSize = sampledImageSize(bounds.outWidth, bounds.outHeight) }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap() ?: return null
        cache.put(key, bitmap)
        return bitmap
    }
}

private object ExternalImageCache {
    private const val MAX_EXTERNAL_IMAGE_BYTES = 32L * 1024L * 1024L
    private val cache = imageBitmapCache()

    @Synchronized
    fun get(path: String, contentResolver: ContentResolver?): androidx.compose.ui.graphics.ImageBitmap? {
        cache.get(path)?.let { return it }
        val image = if (path.startsWith("content://", ignoreCase = true)) {
            val resolver = contentResolver ?: return null
            val bytes = runCatching {
                resolver.openInputStream(Uri.parse(path))?.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_EXTERNAL_IMAGE_BYTES) { "External image exceeds the 32 MB decode limit." }
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                } ?: error("External image URI is unavailable.")
            }.getOrNull() ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sampledImageSize(bounds.outWidth, bounds.outHeight) },
            )?.asImageBitmap()
        } else {
            val file = java.io.File(path.removePrefix("file://"))
            if (!file.isFile || file.length() > MAX_EXTERNAL_IMAGE_BYTES) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sampledImageSize(bounds.outWidth, bounds.outHeight) },
            )?.asImageBitmap()
        } ?: return null
        cache.put(path, image)
        return image
    }
}

suspend fun preloadSceneImages(scene: Scene, contentResolver: ContentResolver?): List<String> = withContext(Dispatchers.IO) {
    val errors = mutableListOf<String>()
    fun visit(layer: SceneLayer) {
        val label = layer.name.ifBlank { "image layer" }
        val embedded = layer.imageData
        val external = layer.imagePath
        if (embedded != null && EmbeddedImageCache.get(embedded) == null && errors.size < 3) {
            errors += "$label: embedded image is invalid or exceeds the 32 MB decode limit"
        } else if (embedded == null && external != null && ExternalImageCache.get(external, contentResolver) == null && errors.size < 3) {
            errors += "$label: external image is missing, inaccessible, or invalid; its URI permission may have expired"
        }
        layer.children.forEach(::visit)
    }
    scene.layers.forEach(::visit)
    errors
}

private object VideoFrameCache {
    private val lock = Any()
    private val frames = LruCache<String, androidx.compose.ui.graphics.ImageBitmap>(6)
    private val retrievers = object : LruCache<String, MediaMetadataRetriever>(3) {
        override fun entryRemoved(evicted: Boolean, key: String, oldValue: MediaMetadataRetriever, newValue: MediaMetadataRetriever?) {
            runCatching { oldValue.release() }
        }
    }

    fun get(path: String, timeUs: Long): androidx.compose.ui.graphics.ImageBitmap? = synchronized(lock) {
        val key = "$path#" + timeUs.coerceAtLeast(0L).toString()
        frames.get(key)?.let { return@synchronized it }
        val retriever = retrievers.get(path) ?: runCatching {
            MediaMetadataRetriever().apply { setDataSource(path) }.also { retrievers.put(path, it) }
        }.getOrNull() ?: return@synchronized null
        val bitmap = runCatching { retriever.getFrameAtTime(timeUs.coerceAtLeast(0L), MediaMetadataRetriever.OPTION_CLOSEST) }.getOrNull()
            ?: return@synchronized null
        val image = bitmap.asImageBitmap()
        frames.put(key, image)
        image
    }
}

private fun DrawScope.drawLayerBody(l: SceneLayer, contentResolver: ContentResolver?) {
    withTransform({ transform(l.matrix.toMatrix()) }) {
        val body: DrawScope.() -> Unit = {
            val mediaFrame = l.videoPath?.let { VideoFrameCache.get(it, l.videoTimeUs) }
            val image = mediaFrame ?: l.imageData?.let { EmbeddedImageCache.get(it) } ?: l.imagePath?.let { ExternalImageCache.get(it, contentResolver) }
            if (image != null) drawImage(
                image,
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(
                    l.imageWidth.takeIf { it > 0 } ?: image.width,
                    l.imageHeight.takeIf { it > 0 } ?: image.height,
                ),
            )
            l.text?.let { drawTextLayer(it) }
            for (item in l.items) drawItem(item)
            for (child in l.children) drawSceneLayer(child, contentResolver)
        }
        var content: DrawScope.() -> Unit = body
        val activeMasks = l.masks.filter { it.enabled && it.opacity > 0.0 }
        val additive = activeMasks.filter { it.mode == "a" && !it.inverted }
        if (additive.isNotEmpty()) {
            val clip = additive.flatMap { it.contours }.toPath()
            val inner = content
            content = { clipPath(clip) { inner() } }
        }
        activeMasks.filterNot { it in additive }.forEach { mask ->
            val clip = mask.contours.toPath()
            val op = when {
                mask.mode == "i" && !mask.inverted -> ClipOp.Intersect
                mask.mode in setOf("s", "f") && !mask.inverted -> ClipOp.Difference
                mask.mode == "a" && mask.inverted -> ClipOp.Difference
                mask.mode in setOf("s", "f") && mask.inverted -> ClipOp.Intersect
                else -> ClipOp.Difference
            }
            val inner = content
            content = { clipPath(clip, op) { inner() } }
        }
        content()
    }
}

private fun DrawScope.drawTextLayer(text: SceneText) {
    if (text.text.isEmpty()) return
    val width = text.wrapWidth.toInt().coerceIn(1, 8192)
    val size = text.fontSize.toFloat().coerceIn(1f, 1536f)
    val paint = TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(
            (text.color.a * 255).toInt().coerceIn(0, 255),
            (text.color.r * 255).toInt().coerceIn(0, 255),
            (text.color.g * 255).toInt().coerceIn(0, 255),
            (text.color.b * 255).toInt().coerceIn(0, 255),
        )
        textSize = size
        val style = (if (text.fontWeight >= 600) Typeface.BOLD else Typeface.NORMAL) or
            (if (text.italic) Typeface.ITALIC else Typeface.NORMAL)
        val baseTypeface = Typeface.create(text.fontFamily.ifBlank { "sans-serif" }, Typeface.NORMAL)
        typeface = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(baseTypeface, text.fontWeight.coerceIn(100, 900), text.italic)
        } else Typeface.create(baseTypeface, style)
        letterSpacing = (text.tracking / size).toFloat()
    }
    val alignment = when (text.alignment) {
        1 -> Layout.Alignment.ALIGN_OPPOSITE
        2 -> Layout.Alignment.ALIGN_CENTER
        else -> Layout.Alignment.ALIGN_NORMAL
    }
    val layout = StaticLayout.Builder.obtain(text.text, 0, text.text.length, paint, width)
        .setAlignment(alignment)
        .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
        .setIncludePad(false)
        .setLineSpacing((text.lineHeight - text.fontSize).coerceAtLeast(0.0).toFloat(), 1f)
        .build()
    val anchorOffset = when (text.alignment) {
        1 -> -width.toFloat()
        2 -> -width / 2f
        else -> 0f
    }
    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        val save = native.save()
        native.translate(anchorOffset, 0f)
        val stroke = text.strokeColor
        if (stroke != null && text.strokeWidth > 0.0) {
            paint.color = android.graphics.Color.argb(
                (stroke.a * 255).toInt().coerceIn(0, 255),
                (stroke.r * 255).toInt().coerceIn(0, 255),
                (stroke.g * 255).toInt().coerceIn(0, 255),
                (stroke.b * 255).toInt().coerceIn(0, 255),
            )
            paint.style = android.graphics.Paint.Style.STROKE
            paint.strokeWidth = text.strokeWidth.toFloat()
            layout.draw(native)
        }
        paint.color = android.graphics.Color.argb(
            (text.color.a * 255).toInt().coerceIn(0, 255),
            (text.color.r * 255).toInt().coerceIn(0, 255),
            (text.color.g * 255).toInt().coerceIn(0, 255),
            (text.color.b * 255).toInt().coerceIn(0, 255),
        )
        paint.style = android.graphics.Paint.Style.FILL
        layout.draw(native)
        native.restoreToCount(save)
    }
}

private fun DrawScope.drawItem(item: PaintItem) {
    if (item.contours.isEmpty()) return
    val path = item.contours.toPath(item.evenOdd)
    val st = item.stroke
    val style = if (st == null) androidx.compose.ui.graphics.drawscope.Fill else Stroke(
        width = st.width.toFloat(), miter = st.miterLimit.toFloat(),
        cap = when (st.cap) { Cap.BUTT -> StrokeCap.Butt; Cap.ROUND -> StrokeCap.Round; Cap.SQUARE -> StrokeCap.Square },
        join = when (st.join) { Join.MITER -> StrokeJoin.Miter; Join.ROUND -> StrokeJoin.Round; Join.BEVEL -> StrokeJoin.Bevel },
        pathEffect = st.dashes?.let { PathEffect.dashPathEffect(FloatArray(it.size) { i -> it[i].toFloat().coerceAtLeast(0.01f) }, st.dashPhase.toFloat()) },
    )
    withTransform({ transform(item.matrix.toMatrix()) }) {
        val color = item.paint.color
        val paintStroke: DrawScope.() -> Unit = {
            if (color != null) {
                drawPath(path, Color(color.r.toFloat().coerceIn(0f, 1f), color.g.toFloat().coerceIn(0f, 1f), color.b.toFloat().coerceIn(0f, 1f)), (color.a * item.paint.opacity).toFloat().coerceIn(0f, 1f), style)
            } else item.paint.gradient?.let { g -> drawPath(path, brushOf(g), item.paint.opacity.toFloat().coerceIn(0f, 1f), style) }
        }
        when (st?.alignment) {
            1 -> clipPath(path, ClipOp.Intersect) { paintStroke() } // inside
            2 -> clipPath(path, ClipOp.Difference) { paintStroke() } // outside
            else -> paintStroke()
        }
    }
}

private fun brushOf(g: Gradient): Brush {
    val stops = g.stops.map { it.position.toFloat().coerceIn(0f, 1f) to Color(it.color.r.toFloat().coerceIn(0f, 1f), it.color.g.toFloat().coerceIn(0f, 1f), it.color.b.toFloat().coerceIn(0f, 1f), it.color.a.toFloat().coerceIn(0f, 1f)) }
        .ifEmpty { listOf(0f to Color.Transparent, 1f to Color.Transparent) }.toTypedArray()
    val start = Offset(g.x0.toFloat(), g.y0.toFloat()); val end = Offset(g.x1.toFloat(), g.y1.toFloat())
    return if (g.radial) Brush.radialGradient(colorStops = stops, center = start, radius = (end - start).getDistance().coerceAtLeast(0.01f))
    else Brush.linearGradient(colorStops = stops, start = start, end = end)
}

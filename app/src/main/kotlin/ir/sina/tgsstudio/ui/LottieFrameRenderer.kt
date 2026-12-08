package ir.sina.tgsstudio.ui

import android.graphics.Bitmap
import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.net.Uri
import android.graphics.Canvas
import android.util.Base64
import com.airbnb.lottie.LottieCompositionFactory
import com.airbnb.lottie.LottieDrawable
import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.LayerRef
import ir.sina.tgsstudio.document.json.JsonWriter
import ir.sina.tgsstudio.document.json.JsonArr
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonValue
import ir.sina.tgsstudio.document.json.JsonParser
import ir.sina.tgsstudio.document.json.deepCopy
import java.io.Closeable
import java.io.ByteArrayOutputStream

/**
 * Standards-compliant export fallback for Lottie features not yet represented by the native vector Scene.
 * It renders the original document rather than dropping masks, text, image layers, effects or operators.
 */
internal class LottieFrameRenderer(
    private val document: LottieDocument,
    private val width: Int,
    private val height: Int,
    soloLayers: Set<LayerRef> = emptySet(),
    private val contentResolver: ContentResolver? = null,
) : Closeable {
    // TGS projects can coexist with app-only audio tracks (layer type 6). Audio is mixed by
    // FFmpeg after video rendering; passing those private layer types into Airbnb Lottie makes
    // its parser reject an otherwise valid composition. Keep the editable source untouched.
    private val renderRoot = sanitizeLottieExportRoot(normalizeTrackMatteOrder(soloFilteredRoot(document, soloLayers)))
    private val composition = run {
        val result = LottieCompositionFactory.fromJsonStringSync(JsonWriter.write(renderRoot), null)
        result.value ?: throw IllegalStateException(
            "Lottie fallback could not parse the imported TGS composition: " +
                (result.exception?.message ?: result.exception?.javaClass?.simpleName ?: "unknown Lottie parser error"),
            result.exception,
        )
    }

    private val drawable = LottieDrawable().apply {
        setImageAssetDelegate { imageAsset ->
            val raw = renderRoot.arr("assets")?.items
                ?.filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>()
                ?.firstOrNull { it.string("id") == imageAsset.id }
            val uri = raw?.string("p").orEmpty()
            val embedded = uri.startsWith("data:image/") && uri.contains(";base64,")
            if (embedded) {
                val encoded = uri.substringAfter("base64,")
                if (encoded.length > 44_739_244) null else {
                    val bytes = runCatching { Base64.decode(encoded, Base64.DEFAULT) }.getOrNull()
                    bytes?.takeIf { it.size <= 32 * 1024 * 1024 }?.let { data ->
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
                        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null else
                            BitmapFactory.decodeByteArray(
                                data, 0, data.size,
                                BitmapFactory.Options().apply { inSampleSize = exportImageSampleSize(bounds.outWidth, bounds.outHeight) },
                            )
                    }
                }
            } else {
                val path = raw?.string("sinaImagePath")?.takeIf { it.isNotBlank() }
                    ?: uri.takeIf { it.isNotBlank() && !it.startsWith("data:") }
                path?.let { source ->
                    if (source.startsWith("content://", ignoreCase = true)) {
                        val bytes = runCatching {
                            contentResolver?.openInputStream(Uri.parse(source))?.use { input ->
                                val output = ByteArrayOutputStream()
                                val buffer = ByteArray(64 * 1024)
                                var total = 0L
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    total += count
                                    require(total <= 32L * 1024L * 1024L) { "External image exceeds the 32 MB export limit." }
                                    output.write(buffer, 0, count)
                                }
                                output.toByteArray()
                            } ?: error("External image URI is unavailable.")
                        }.getOrNull()
                        bytes?.let { data ->
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
                            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null else
                                BitmapFactory.decodeByteArray(
                                    data, 0, data.size,
                                    BitmapFactory.Options().apply { inSampleSize = exportImageSampleSize(bounds.outWidth, bounds.outHeight) },
                                )
                        }
                    } else {
                        val file = java.io.File(source.removePrefix("file://"))
                        if (!file.isFile || file.length() > 32L * 1024L * 1024L) null else {
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeFile(file.absolutePath, bounds)
                            BitmapFactory.decodeFile(
                                file.absolutePath,
                                BitmapFactory.Options().apply { inSampleSize = exportImageSampleSize(bounds.outWidth, bounds.outHeight) },
                            )
                        }
                    }
                }
            }
        }
        enableMergePathsForKitKatAndAbove(true)
        setComposition(composition)
        setBounds(0, 0, width, height)
    }

    @Synchronized
    fun render(frame: Double, background: Int?): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (background != null) canvas.drawColor(background)
        // Use the source composition frame directly. Progress is relative to the parsed
        // composition duration and can drift when Telegram TGS has a non-zero in-point.
        drawable.setFrame(frame.toInt().coerceIn(document.inPoint.toInt(), (document.outPoint - 1.0).toInt().coerceAtLeast(document.inPoint.toInt())))
        drawable.draw(canvas)
        return bitmap
    }

    @Synchronized
    override fun close() {
        drawable.clearComposition()
    }

}


private fun exportImageSampleSize(width: Int, height: Int): Int {
    var sample = 1
    val largest = maxOf(width, height).coerceAtLeast(1)
    while (largest / sample > 2048) sample *= 2
    return sample
}

private fun soloFilteredRoot(
    document: LottieDocument,
    soloLayers: Set<LayerRef>,
): ir.sina.tgsstudio.document.json.JsonObj {
    val copy = document.root.deepCopy() as ir.sina.tgsstudio.document.json.JsonObj
    val layers = document.layers
    val selected = soloLayers.asSequence()
        .filter { it.scope == null }
        .mapNotNull { layers.getOrNull(it.index)?.index }
        .toSet()
    if (selected.isEmpty()) return copy

    val byIndex = layers.mapNotNull { layer -> layer.index?.let { it to layer } }.toMap()
    // A selected target needs its matte source too, even though that source is normally
    // suppressed as a standalone layer.
    val selectedMatteSourceIds = selected.mapNotNull { byIndex[it]?.raw?.int("sinaMatteSourceInd") }.toSet()
    val selectedWithMatteSources = selected + layers.filter { layer ->
        layer.raw.int("ind")?.let { it in selectedMatteSourceIds } == true
    }.mapNotNull { it.index }
    val children = layers.filter { it.parentIndex != null }.groupBy { it.parentIndex!! }
    val visible = linkedSetOf<Int>()
    val ancestors = linkedSetOf<Int>()

    fun includeDescendants(parent: Int) {
        children[parent].orEmpty().forEach { child ->
            val index = child.index ?: return@forEach
            if (visible.add(index)) includeDescendants(index)
        }
    }

    selectedWithMatteSources.forEach { index ->
        visible += index
        includeDescendants(index)
        var parent = byIndex[index]?.parentIndex
        val seen = hashSetOf<Int>()
        while (parent != null && seen.add(parent)) {
            ancestors += parent
            parent = byIndex[parent]?.parentIndex
        }
    }
    ancestors.removeAll(visible)

    copy.arr("layers")?.items?.filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>()?.forEach { raw ->
        val index = raw.int("ind") ?: return@forEach
        when {
            index !in visible && index !in ancestors -> raw.putBool("hd", true)
            index in ancestors -> {
                // Ancestors supply transforms only; do not show their own artwork while soloing a child.
                raw.putInt("ty", 3)
                raw.putBool("hd", false)
                raw.remove("shapes")
                raw.remove("sc")
                raw.remove("sw")
                raw.remove("sh")
            }
        }
    }
    return copy
}

/**
 * Lottie requires a track-matte source to be immediately above its target. The editor keeps
 * the relationship by stable layer ID, so normalize only the render copy before handing it to
 * Airbnb Lottie. Matte source layers are non-rendering by definition; moving them does not
 * change the visible stacking order of artwork layers.
 */
internal fun normalizeTrackMatteOrder(root: JsonObj): JsonObj {
    val copy = root.deepCopy() as JsonObj
    fun normalize(value: JsonValue) {
        when (value) {
            is JsonObj -> {
                value.arr("layers")?.let { layerArray ->
                    val ordered = layerArray.items.filterIsInstance<JsonObj>().toMutableList()
                    val targets = ordered.filter {
                        it.int("tt")?.let { type -> type in 1..4 } == true &&
                            it.int("sinaMatteSourceInd") != null
                    }
                    targets.forEach { target ->
                        val sourceId = target.int("sinaMatteSourceInd") ?: return@forEach
                        val source = ordered.firstOrNull {
                            it.int("ind") == sourceId && it.int("td") == 1
                        } ?: return@forEach
                        if (ordered.indexOf(source) == ordered.indexOf(target) - 1) return@forEach
                        ordered.remove(source)
                        val targetIndex = ordered.indexOf(target)
                        if (targetIndex >= 0) ordered.add(targetIndex, source)
                    }
                    layerArray.items.clear()
                    layerArray.items.addAll(ordered)
                }
                value.fields.values.toList().forEach(::normalize)
            }
            is JsonArr -> value.items.toList().forEach(::normalize)
            else -> Unit
        }
    }
    normalize(copy)
    return copy
}

internal fun sanitizeLottieExportRoot(root: ir.sina.tgsstudio.document.json.JsonObj): ir.sina.tgsstudio.document.json.JsonObj {
    val copy = root.deepCopy() as ir.sina.tgsstudio.document.json.JsonObj
    fun clean(value: JsonValue) {
        when (value) {
            is ir.sina.tgsstudio.document.json.JsonObj -> {
                value.arr("layers")?.items?.removeAll { layer ->
                    val raw = layer as? ir.sina.tgsstudio.document.json.JsonObj
                    raw?.int("ty") == 6
                }
                // Some Telegram TGS exporters emit an empty `ks` object for parented
                // artwork layers. Lottie requires the standard transform properties;
                // an empty transform is semantically the identity transform. Normalize
                // only the render copy so the editable source JSON remains lossless.
                value.arr("layers")?.items?.filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>()?.forEach { layer ->
                    val transform = layer.obj("ks")
                    if (transform == null || transform.fields.isEmpty()) {
                        layer["ks"] = defaultLayerTransform()
                    }
                }
                value.fields.values.toList().forEach(::clean)
            }
            is JsonArr -> value.items.toList().forEach(::clean)
            else -> Unit
        }
    }
    clean(copy)
    return copy
}

private fun defaultLayerTransform(): ir.sina.tgsstudio.document.json.JsonObj =
    JsonParser.parse("""{"o":{"a":0,"k":100},"r":{"a":0,"k":0},"p":{"a":0,"k":[0,0,0]},"a":{"a":0,"k":[0,0,0]},"s":{"a":0,"k":[100,100,100]}}""") as ir.sina.tgsstudio.document.json.JsonObj

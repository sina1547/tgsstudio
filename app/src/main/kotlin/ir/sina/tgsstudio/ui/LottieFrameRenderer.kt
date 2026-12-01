package ir.sina.tgsstudio.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.util.Base64
import com.airbnb.lottie.LottieCompositionFactory
import com.airbnb.lottie.LottieDrawable
import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.json.JsonWriter
import ir.sina.tgsstudio.document.json.JsonArr
import ir.sina.tgsstudio.document.json.JsonValue
import ir.sina.tgsstudio.document.json.deepCopy
import java.io.Closeable

/**
 * Standards-compliant export fallback for Lottie features not yet represented by the native vector Scene.
 * It renders the original document rather than dropping masks, text, image layers, effects or operators.
 */
internal class LottieFrameRenderer(
    private val document: LottieDocument,
    private val width: Int,
    private val height: Int,
) : Closeable {
    // TGS projects can coexist with app-only audio tracks (layer type 6). Audio is mixed by
    // FFmpeg after video rendering; passing those private layer types into Airbnb Lottie makes
    // its parser reject an otherwise valid composition. Give Lottie a render-only copy.
    private val renderRoot = sanitizeForLottie(document.root)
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
            if (!uri.startsWith("data:image/") || !uri.contains(";base64,")) null
            else {
                val encoded = uri.substringAfter("base64,")
                val bytes = runCatching { Base64.decode(encoded, Base64.DEFAULT) }.getOrNull()
                bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            }
        }
        enableMergePathsForKitKatAndAbove(true)
        setComposition(composition)
        setBounds(0, 0, width, height)
    }

    fun render(frame: Double, background: Int?): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (background != null) canvas.drawColor(background)
        val span = (document.outPoint - document.inPoint).coerceAtLeast(1.0)
        drawable.progress = ((frame - document.inPoint) / span).toFloat().coerceIn(0f, 1f)
        drawable.draw(canvas)
        return bitmap
    }

    override fun close() {
        drawable.clearComposition()
    }

    private fun sanitizeForLottie(root: ir.sina.tgsstudio.document.json.JsonObj): ir.sina.tgsstudio.document.json.JsonObj {
        val copy = root.deepCopy() as ir.sina.tgsstudio.document.json.JsonObj
        fun clean(value: JsonValue) {
            when (value) {
                is ir.sina.tgsstudio.document.json.JsonObj -> {
                    value.arr("layers")?.items?.removeAll { layer ->
                        val raw = layer as? ir.sina.tgsstudio.document.json.JsonObj
                        // ty=6 is this editor's private audio layer, not a Lottie visual layer.
                        raw?.int("ty") == 6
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
}

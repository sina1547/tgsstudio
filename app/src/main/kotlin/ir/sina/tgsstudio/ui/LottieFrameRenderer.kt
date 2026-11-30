package ir.sina.tgsstudio.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.util.Base64
import com.airbnb.lottie.LottieCompositionFactory
import com.airbnb.lottie.LottieDrawable
import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.json.JsonWriter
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
    private val composition = LottieCompositionFactory
        .fromJsonStringSync(JsonWriter.write(document.root), null)
        .value ?: error("Lottie could not parse this composition for fallback rendering.")

    private val drawable = LottieDrawable().apply {
        setImageAssetDelegate { imageAsset ->
            val raw = document.root.arr("assets")?.items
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
}

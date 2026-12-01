package ir.sina.tgsstudio.ui

import android.graphics.Bitmap
import ir.sina.tgsstudio.document.LayerType
import ir.sina.tgsstudio.document.LottieDocument

/**
 * Detects whether a rendered frame contains visible animation pixels.
 * For transparent exports, alpha is the visibility signal; for MP4, pixels
 * must differ from the selected opaque background.
 */
internal fun hasVisiblePixels(pixels: IntArray, count: Int, background: Int?): Boolean {
    val limit = count.coerceIn(0, pixels.size)
    for (index in 0 until limit) {
        val pixel = pixels[index]
        if (background == null) {
            if ((pixel ushr 24) != 0) return true
        } else if (pixel != background) {
            return true
        }
    }
    return false
}

internal fun hasVisiblePixels(bitmap: Bitmap, background: Int?): Boolean {
    val width = bitmap.width
    val height = bitmap.height
    val rowsPerBatch = minOf(32, height).coerceAtLeast(1)
    val pixels = IntArray(width * rowsPerBatch)
    var top = 0
    while (top < height) {
        val rows = minOf(rowsPerBatch, height - top)
        val count = width * rows
        bitmap.getPixels(pixels, 0, width, 0, top, width, rows)
        if (hasVisiblePixels(pixels, count, background)) return true
        top += rows
    }
    return false
}


/**
 * Imported TGS compositions are kept as namespaced Lottie precompositions.
 * Route those documents through Airbnb Lottie instead of trusting the native
 * scene renderer, which may silently omit valid Lottie constructs.
 */
internal fun requiresLottieRendererForImportedTgs(document: LottieDocument): Boolean =
    document.root.int("tgs") == 1 || document.layers.any { layer ->
        layer.type == LayerType.PRECOMP
    }

/**
 * Telegram TGS files are always rendered by Airbnb Lottie on the canvas. The native
 * renderer intentionally implements only a subset of the Lottie/TGS specification and
 * can miss valid constructs (for example mattes or merge-path variants) without reliably
 * reporting them for every frame. Keep the native renderer for ordinary non-TGS projects.
 */
internal fun requiresLottieRendererForCanvasPreview(
    document: LottieDocument,
    hasUnsupportedSceneContent: Boolean,
): Boolean = requiresLottieRendererForImportedTgs(document) || hasUnsupportedSceneContent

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
 * TGS imports are wrapped by EditorSession.addTgsComposition in a namespaced
 * precomposition (import_<id>_composition). Do not use the document-level
 * "tgs" marker here: TGS Studio's own editable documents also carry tgs=1,
 * and routing every such document through Airbnb Lottie bypasses the native
 * renderer for ordinary editable vector layers.
 */
internal fun requiresLottieRendererForImportedTgs(document: LottieDocument): Boolean =
    document.layers.any { layer ->
        layer.type == LayerType.PRECOMP && layer.refId?.startsWith("import_") == true
    }

/**
 * Use Airbnb Lottie for imported TGS precompositions and scene constructs that
 * the native renderer explicitly reports as unsupported. Ordinary TGS Studio
 * documents continue through the native renderer.
 */
internal fun requiresLottieRendererForCanvasPreview(
    document: LottieDocument,
    hasUnsupportedSceneContent: Boolean,
): Boolean = requiresLottieRendererForImportedTgs(document) || hasUnsupportedSceneContent

package ir.sina.tgsstudio.ui

import android.graphics.Bitmap
import ir.sina.tgsstudio.document.LayerType
import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.renderer.Scene
import ir.sina.tgsstudio.renderer.SceneLayer


/**
 * True when the native scene renderer has at least one drawable payload anywhere
 * in the precomposition tree. Alight Motion XML is imported as nested precomps;
 * these vectors should remain visible even if an unsupported text/effect makes
 * the optional Lottie fallback return a transparent frame.
 */
internal fun Scene.hasNativeRenderableContent(): Boolean =
    layers.any { it.hasNativeRenderableContent() }

private fun SceneLayer.hasNativeRenderableContent(): Boolean =
    items.any { item -> item.contours.isNotEmpty() } ||
        imageData != null || videoPath != null ||
        children.any { child -> child.hasNativeRenderableContent() }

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
 * This broader predicate is retained for export fallback decisions.
 */
internal fun requiresLottieRendererForImportedTgs(document: LottieDocument): Boolean =
    document.root.int("tgs") == 1 || document.layers.any { layer ->
        layer.type == LayerType.PRECOMP
    }

/**
 * Keep ordinary TGS vector layers on the native canvas renderer. Use Airbnb Lottie for
 * precompositions or constructs the native scene renderer explicitly reports unsupported.
 * The broader imported-TGS predicate above is intentionally not used for canvas routing:
 * TGS Studio's own editable documents also carry tgs=1.
 */
internal fun requiresLottieRendererForCanvasPreview(
    document: LottieDocument,
    hasUnsupportedSceneContent: Boolean,
): Boolean = hasUnsupportedSceneContent || document.layers.any { layer ->
    layer.type == LayerType.PRECOMP
}
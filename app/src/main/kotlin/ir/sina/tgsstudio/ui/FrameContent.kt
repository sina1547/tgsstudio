package ir.sina.tgsstudio.ui

import android.graphics.Bitmap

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

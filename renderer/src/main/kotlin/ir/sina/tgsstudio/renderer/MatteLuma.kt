package ir.sina.tgsstudio.renderer

/**
 * Luma-matte transfer function shared by native rendering and renderer-level tests.
 *
 * The matrix writes Rec. 709 luminance into output alpha. Source alpha is multiplied in a
 * separate DstIn pass by the native renderer because a linear 4x5 color matrix cannot multiply
 * luminance by alpha.
 */
object MatteLuma {
    private const val RED = 0.2126f
    private const val GREEN = 0.7152f
    private const val BLUE = 0.0722f

    fun colorMatrix(): FloatArray = floatArrayOf(
        0f, 0f, 0f, 0f, 0f,
        0f, 0f, 0f, 0f, 0f,
        0f, 0f, 0f, 0f, 0f,
        RED, GREEN, BLUE, 0f, 0f,
    )

    /** Expected normalized matte alpha for a non-premultiplied RGBA sample. */
    fun alpha(red: Double, green: Double, blue: Double, sourceAlpha: Double): Double {
        val luminance = RED * red.toFloat() + GREEN * green.toFloat() + BLUE * blue.toFloat()
        return (luminance * sourceAlpha.toFloat()).coerceIn(0f, 1f).toDouble()
    }
}

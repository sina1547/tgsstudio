package ir.sina.tgsstudio.renderer

import kotlin.test.Test
import kotlin.test.assertEquals

class MatteLumaTest {
    @Test fun colorMatrixWritesRec709LuminanceToAlphaOnly() {
        val matrix = MatteLuma.colorMatrix()
        assertEquals(20, matrix.size)
        assertEquals(listOf(0f, 0f, 0f, 0f, 0f), matrix.slice(0..4))
        assertEquals(listOf(0f, 0f, 0f, 0f, 0f), matrix.slice(5..9))
        assertEquals(listOf(0f, 0f, 0f, 0f, 0f), matrix.slice(10..14))
        assertEquals(listOf(0.2126f, 0.7152f, 0.0722f, 0f, 0f), matrix.slice(15..19))
    }

    @Test fun lumaAlphaUsesBothLuminanceAndSourceAlpha() {
        assertEquals(0.0, MatteLuma.alpha(0.0, 0.0, 0.0, 1.0), 0.00001)
        assertEquals(1.0, MatteLuma.alpha(1.0, 1.0, 1.0, 1.0), 0.00001)
        assertEquals(0.5, MatteLuma.alpha(1.0, 1.0, 1.0, 0.5), 0.00001)
        assertEquals(0.1063, MatteLuma.alpha(1.0, 0.0, 0.0, 0.5), 0.0001)
        assertEquals(0.0, MatteLuma.alpha(1.0, 1.0, 1.0, 0.0), 0.00001)
    }
}

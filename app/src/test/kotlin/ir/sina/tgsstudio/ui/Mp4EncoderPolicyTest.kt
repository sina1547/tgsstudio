package ir.sina.tgsstudio.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class Mp4EncoderPolicyTest {
    @Test
    fun prefersHardwareH264ThenSoftwareH264AndKeepsFallback() {
        val output = """
            V..... h264_mediacodec Android MediaCodec H.264 encoder
            V..... libopenh264 OpenH264 H.264 encoder
        """.trimIndent()
        assertEquals(
            listOf("h264_mediacodec", "libopenh264", "mpeg4"),
            selectMp4EncoderCandidates(output, true),
        )
    }

    @Test
    fun retainsMpeg4WhenOnlyOneH264EncoderIsAvailable() {
        assertEquals(
            listOf("libopenh264", "mpeg4"),
            selectMp4EncoderCandidates("V..... libopenh264 OpenH264", true),
        )
    }

    @Test
    fun usesMpeg4WhenEncoderQueryFailsOrReturnsNoH264() {
        assertEquals(listOf("mpeg4"), selectMp4EncoderCandidates("", false))
        assertEquals(listOf("mpeg4"), selectMp4EncoderCandidates("V..... png PNG encoder", true))
    }
}

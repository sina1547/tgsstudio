package ir.sina.tgsstudio.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class Mp4EncoderPolicyTest {
    @Test
    fun prefersPortableSoftwareH264BeforeDeviceHardwareAndKeepsFallback() {
        val output = """
            V..... h264_mediacodec Android MediaCodec H.264 encoder
            V..... libopenh264 OpenH264 H.264 encoder
            V..... libx264 libx264 H.264 encoder
        """.trimIndent()
        assertEquals(
            listOf("libx264", "libopenh264", "h264_mediacodec", "mpeg4"),
            selectMp4EncoderCandidates(output, true),
        )
    }

    @Test
    fun retainsMpeg4WhenOnlyOneH264EncoderIsAvailable() {
        assertEquals(
            listOf("libopenh264", "mpeg4"),
            selectMp4EncoderCandidates("V..... libopenh264 OpenH264", true),
        )
        assertEquals(
            listOf("h264_mediacodec", "mpeg4"),
            selectMp4EncoderCandidates("V..... h264_mediacodec Android H.264", true),
        )
    }

    @Test
    fun usesMpeg4WhenEncoderQueryFailsOrReturnsNoH264() {
        assertEquals(listOf("mpeg4"), selectMp4EncoderCandidates("", false))
        assertEquals(listOf("mpeg4"), selectMp4EncoderCandidates("V..... png PNG encoder", true))
    }
}

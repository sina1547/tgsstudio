package ir.sina.tgsstudio.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun mp4RenderScaleUpscalesVectorArtworkAndHonorsMaximumEdge() {
        assertEquals(2.0, mp4RenderScale(512, 512, 2048), 0.0)
        assertEquals(1.0, mp4RenderScale(2048, 1024, 2048), 0.0)
        assertEquals(0.5, mp4RenderScale(4096, 2048, 2048), 0.0)
    }
    @Test
    fun libx264UsesHighQualityAnimationTuning() {
        val args = mp4QualityArguments("libx264")
        assertTrue(args.containsAll(listOf("-crf", "15", "-preset", "medium", "-tune", "animation")))
        assertFalse(args.contains("baseline"))
        assertFalse(args.contains("-level:v"))
    }

    @Test
    fun otherH264EncodersUseHigherBitrate() {
        assertTrue(mp4QualityArguments("libopenh264").containsAll(listOf("-b:v", "12M")))
        assertTrue(mp4QualityArguments("h264_mediacodec").containsAll(listOf("-b:v", "12M")))
    }

}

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
        val args = mp4QualityArguments("libx264", 15)
        assertTrue(args.containsAll(listOf("-crf", "15", "-preset", "medium", "-tune", "animation")))
        assertFalse(args.contains("baseline"))
        assertFalse(args.contains("-level:v"))
    }

    @Test
    fun otherH264EncodersUseQualityDependentBitrate() {
        assertTrue(mp4QualityArguments("libopenh264", 18).contains("-b:v"))
        assertTrue(mp4QualityArguments("h264_mediacodec", 18).contains("-b:v"))
    }

    @Test
    fun h265UsesOnlyHevcEncodersAndWritesHvc1Tag() {
        val listing = " V..... libx265             libx265 H.265 / HEVC"
        assertEquals(listOf("libx265"), selectMp4EncoderCandidates(listing, true, "h265"))
        assertTrue(mp4QualityArguments("libx265", 20).containsAll(listOf("-crf", "20", "-tag:v", "hvc1")))
        assertTrue(selectMp4EncoderCandidates("", false, "h265").isEmpty())
    }

}

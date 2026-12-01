package ir.sina.tgsstudio.editor

import ir.sina.tgsstudio.document.json.JsonObj
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class VideoAudioMediaLayerTest {
    @Test
    fun videoStaysOneNativeMediaLayerAndAudioGetsItsOwnTimelineRow() {
        val doc = Creator.blankDocument("Media import test", width = 320, height = 240, frameRate = 30.0)
        val session = EditorSession(doc)

        assertNotNull(session.addVideoAsset("clip.mp4", "/private/media/clip.mp4", 128, 72, "aGVsbG8=", 2_000_000L))
        session.frame = 15.0
        val scene = session.scene()
        val video = scene.layers.single { it.videoPath != null }
        assertEquals("/private/media/clip.mp4", video.videoPath)
        assertEquals(500_000L, video.videoTimeUs)
        assertTrue(scene.unsupported.isEmpty())

        assertNotNull(session.addAudioTrack("clip · Audio", "/private/media/music.mp3", 1_000_000L))
        val audioLayer = doc.root.arr("layers")!!.items.filterIsInstance<JsonObj>()
            .first { it.int("ty") == 6 }
        val audioAssetId = audioLayer.string("refId")
        val audioAsset = doc.root.arr("assets")!!.items.filterIsInstance<JsonObj>()
            .first { it.string("id") == audioAssetId }
        assertEquals("/private/media/music.mp3", audioAsset.string("sinaAudioPath"))
        assertEquals("clip · Audio", audioLayer.string("nm"))
        assertTrue(session.scene().unsupported.isEmpty())
    }
    @Test
    fun importedTgsCompositionBuildsRenderableNativePrecompLayers() {
        val imported = Creator.blankDocument("Imported sticker", width = 512, height = 512, frameRate = 60.0)
        val source = EditorSession(imported)
        assertNotNull(source.addRect(256.0, 256.0, 180.0, 180.0))

        val host = EditorSession(Creator.blankDocument("Host", width = 320, height = 240, frameRate = 30.0))
        assertNotNull(host.addTgsComposition(imported))
        val outerLayer = host.doc.root.arr("layers")!!.items.filterIsInstance<JsonObj>().first()
        assertTrue(outerLayer.string("refId")?.startsWith("import_") == true)
        val scene = host.scene()
        assertTrue(scene.unsupported.isEmpty(), "Imported TGS precomps must be supported by the native recursive scene renderer")
        val importedLayers = scene.layers.flatMap { it.children }
        assertTrue(importedLayers.isNotEmpty(), "Imported TGS precomp must create child scene layers")
        assertTrue(importedLayers.any { it.items.isNotEmpty() }, "Imported TGS child layers must contain drawable vector items")
    }

}

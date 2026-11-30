package ir.sina.tgsstudio.editor

import ir.sina.tgsstudio.document.json.JsonObj
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MediaAssetImportTest {
    @Test
    fun importsEmbeddedPngAsAnEditableLottieImageLayer() {
        val doc = Creator.blankDocument("Image import test", width = 256, height = 256)
        val session = EditorSession(doc)

        val target = session.addImageAsset("sample.png", "image/png", 64, 32, "aGVsbG8=")

        assertNotNull(target)
        val layer = doc.root.arr("layers")!!.items.single() as JsonObj
        assertEquals(2, layer.int("ty"))
        val assetId = layer.string("refId")
        val asset = doc.root.arr("assets")!!.items.filterIsInstance<JsonObj>().single()
        assertEquals(assetId, asset.string("id"))
        assertTrue(asset.string("p")!!.startsWith("data:image/png;base64,"))
        val scene = session.scene()
        assertTrue(scene.unsupported.isEmpty(), "Image layers should be handled by the native scene renderer")
        assertEquals(64, scene.layers.single().imageWidth)
        assertEquals(32, scene.layers.single().imageHeight)
    }
}

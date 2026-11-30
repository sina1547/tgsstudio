package ir.sina.tgsstudio.editor

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RasterSequenceImportTest {
    @Test
    fun createsOnePrecompositionWithPerFrameTiming() {
        val doc = Creator.blankDocument("Sequence test", width = 320, height = 240, frameRate = 30.0)
        val session = EditorSession(doc)
        val target = session.addImageSequence(
            "PNG Sequence",
            listOf(
                RasterFrameAsset("frame_1.png", "image/png", 64, 64, "aGVsbG8=", 1),
                RasterFrameAsset("frame_2.png", "image/png", 64, 64, "aGVsbG8=", 2),
            ),
        )
        assertNotNull(target)
        assertEquals(1, doc.layers.size)
        assertTrue(doc.outPoint >= 3.0)
        val first = session.scene(0.0).layers.single().children.single()
        val second = session.scene(1.0).layers.single().children.single()
        assertEquals("frame_1.png", first.name)
        assertEquals("frame_2.png", second.name)
        assertTrue(session.scene(2.0).layers.single().children.single().imageData!!.startsWith("data:image/png;base64,"))
    }
}

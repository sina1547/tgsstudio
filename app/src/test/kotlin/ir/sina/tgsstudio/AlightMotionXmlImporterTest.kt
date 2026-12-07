package ir.sina.tgsstudio

import ir.sina.tgsstudio.document.json.JsonObj
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlightMotionXmlImporterTest {
    @Test
    fun importsSceneSizeShapeTextAndAnimatedTransform() {
        val xml = """
            <scene title="XML Test" width="1080" height="1920" fps="30" totalTime="2000" bgcolor="#FF101010">
              <shape id="1" label="Box" startTime="0" endTime="2000" fillType="color" s=".rect">
                <transform>
                  <location value="540,960"/>
                  <scale><kf t="0" v="1,1"/><kf t="1" v="2,2"/></scale>
                  <rotation value="15"/><opacity value="1"/>
                </transform>
                <fillColor value="#FFFF8800"/>
                <property name="size" type="size" value="300,180"/>
              </shape>
              <text id="2" label="Caption" startTime="0" endTime="2000" size="52" font="googlefonts?name=Roboto&amp;weight=400" align="center">
                <transform><location value="540,1200"/></transform>
                <fillColor value="#FFFFFFFF"/><content>Hello XML</content>
              </text>
            </scene>
        """.trimIndent().toByteArray()
        val result = AlightMotionXmlImporter.parse(xml, "fallback")
        assertEquals(2, result.importedLayers)
        assertEquals(0, result.skippedLayers)
        assertEquals(1080, result.document.width)
        assertEquals(1920, result.document.height)
        assertEquals(30.0, result.document.frameRate, 0.001)
        assertEquals(60.0, result.document.outPoint, 0.001)
        val layers = result.document.root.arr("layers")!!
        val shape = layers.items[0] as JsonObj
        assertEquals(4, shape.int("ty"))
        assertTrue(shape.obj("ks")!!.obj("s")!!.bool("a") == true)
        val text = layers.items[1] as JsonObj
        assertEquals(5, text.int("ty"))
        val textContent = (((text.obj("t")!!.obj("d")!!.arr("k")!!.items[0] as JsonObj).obj("s")!!.string("t")))
        assertEquals("Hello XML", textContent)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonSceneXml() {
        AlightMotionXmlImporter.parse("<svg/>".toByteArray(), "not a scene")
    }
}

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

    @Test
    fun importsLayersNestedUnderProjectRootAndNamespace() {
        val xml = """
            <am:project xmlns:am="urn:alight-motion" name="Wrapped XML" width="640" height="360" fps="24" duration="1500">
              <am:layers>
                <am:group name="Group A">
                  <am:shape type="rectangle" label="Nested Box" width="120" height="80">
                    <am:transform><am:location value="320,180"/></am:transform>
                    <am:fill value="#FF00AA88"/>
                  </am:shape>
                </am:group>
              </am:layers>
            </am:project>
        """.trimIndent().toByteArray()
        val result = AlightMotionXmlImporter.parse(xml, "fallback")
        assertEquals(1, result.importedLayers)
        assertEquals(640, result.document.width)
        assertEquals(360, result.document.height)
        assertEquals(24.0, result.document.frameRate, 0.001)
    }

    @Test
    fun ignoresNestedColorNodesInsteadOfImportingCanvasSizedSolidLayers() {
        val xml = """
            <scene width="512" height="512">
              <layer name="Artwork">
                <shape type="rectangle" label="Visible shape" width="120" height="80">
                  <fillColor value="#FFFF0000"/>
                </shape>
                <color value="#FFFFFFFF"/>
              </layer>
            </scene>
        """.trimIndent().toByteArray()
        val result = AlightMotionXmlImporter.parse(xml, "fallback")
        assertEquals(1, result.importedLayers)
        val layers = result.document.root.arr("layers")!!
        assertEquals(4, (layers.items.single() as JsonObj).int("ty"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsXmlWithoutEditableLayers() {
        AlightMotionXmlImporter.parse("<svg/>".toByteArray(), "not a scene")
    }
}

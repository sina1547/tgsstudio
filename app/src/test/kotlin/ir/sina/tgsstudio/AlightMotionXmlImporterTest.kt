package ir.sina.tgsstudio

import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.renderer.SceneBuilder
import ir.sina.tgsstudio.ui.hasNativeRenderableContent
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


    @Test
    fun nativeAlightMotionEmbedSceneImportsPaintableGeometryOnCanvas() {
        // Mirrors the native AM export structure: embedScene -> scene -> shape,
        // with both direct path d attributes and nested path-stroke colors.
        val xml = """
            <scene title="Native AM" width="1080" height="1080" fps="30" totalTime="3033">
              <embedScene id="group-1" label="Group 1" startTime="0" endTime="3033">
                <transform><location value="540,540,0"/></transform>
                <scene title="" width="1080" height="1080" fps="30" totalTime="3033">
                  <shape id="1" label="Filled path" startTime="0" endTime="3033" fillType="color">
                    <transform><location value="540,540,0"/></transform>
                    <fillColor value="#ffff0000"/>
                    <path d="M -40 -40 L 40 -40 L 40 40 L -40 40 Z"/>
                  </shape>
                  <shape id="2" label="Stroke path" startTime="0" endTime="3033" fillType="none">
                    <transform><location value="540,540,0"/></transform>
                    <path-stroke direction="centered" end-size="6">
                      <color value="#ff00ff00"/>
                    </path-stroke>
                    <path d="M -80 0 C -40 -50 40 50 80 0"/>
                  </shape>
                </scene>
              </embedScene>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "fallback")
        assertEquals(1, imported.document.layers.size)
        val scene = SceneBuilder(imported.document).build(0.0)
        val precomp = scene.layers.single()
        assertTrue(scene.hasNativeRenderableContent())
        assertEquals(2, precomp.children.size)
        val filled = precomp.children.first { it.name == "Filled path" }.items
        val stroked = precomp.children.first { it.name == "Stroke path" }.items
        assertTrue(filled.isNotEmpty())
        assertTrue(filled.any { it.contours.isNotEmpty() && it.paint.color?.r == 1.0 })
        assertTrue(stroked.any { it.contours.isNotEmpty() && it.stroke != null })
    }


    @Test
    fun importsNativeKnotContoursAndUsesActualStrokeSize() {
        val xml = """
            <scene title="Knot contour" width="512" height="512" fps="30" totalTime="3000">
              <shape label="Native path" startTime="0" endTime="3000" fillType="none">
                <transform><location value="256,256,0"/></transform>
                <path-stroke direction="centered" end-size="1.500000">
                  <color value="#ffff4444"/>
                  <size value="12.500000"/>
                </path-stroke>
                <path>
                  <contour closed="true">
                    <knot><p value="-60,-60"/></knot>
                    <knot><p value="60,-60"/></knot>
                    <knot><p value="60,60"/></knot>
                    <knot><p value="-60,60"/></knot>
                  </contour>
                </path>
              </shape>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "fallback")
        val scene = SceneBuilder(imported.document).build(0.0)
        val paint = scene.layers.single().items.single()
        assertTrue(paint.contours.isNotEmpty())
        assertTrue(paint.stroke != null)
        assertEquals(12.5, paint.stroke!!.width, 0.001)
    }

    @Test
    fun importsAnimatedKnotPositionsAsEditablePathKeyframes() {
        val xml = """
            <scene title="Animated knots" width="512" height="512" fps="30" totalTime="3000">
              <shape label="Animated path" startTime="0" endTime="3000" fillType="color">
                <transform><location value="256,256,0"/></transform>
                <fillColor value="#ffff0000"/>
                <path>
                  <contour closed="true">
                    <knot><p><kf t="0" v="-40,-40"/><kf t="1" v="-80,-40"/></p></knot>
                    <knot><p value="40,-40"/></knot>
                    <knot><p value="40,40"/></knot>
                    <knot><p value="-40,40"/></knot>
                  </contour>
                </path>
              </shape>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "fallback")
        val first = SceneBuilder(imported.document).build(0.0).layers.single().items.single().contours.single()
        val last = SceneBuilder(imported.document).build(89.0).layers.single().items.single().contours.single()
        assertTrue(first.segments.isNotEmpty())
        assertTrue(last.segments.isNotEmpty())
        assertTrue(kotlin.math.abs(first.segments.first().x0 - last.segments.first().x0) > 30.0)
    }

    @Test
    fun rendersNativePrimitiveWhenScaleAndOpacityAreOmitted() {
        // Real Alight Motion primitive exports commonly omit default scale/opacity nodes.
        // In AM, an omitted scale/opacity means 1.0 (100%), not 1% in Lottie's model.
        val xml = """
            <scene title="Implicit defaults" width="512" height="512" fps="30" totalTime="3000">
              <shape id="1" label="Rectangle 1" startTime="0" endTime="3000" fillType="color" s=".rect">
                <transform><location value="256,256,0"/></transform>
                <fillColor value="#ffff0000"/>
                <property name="size" type="vec2" value="120,80"/>
              </shape>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "fallback")
        val layer = SceneBuilder(imported.document).build(0.0).layers.single()
        assertEquals(1.0, layer.opacity, 0.001)
        assertEquals(1.0, layer.matrix.a, 0.001)
        assertEquals(1.0, layer.matrix.d, 0.001)
        assertTrue(layer.items.any { item -> item.contours.isNotEmpty() && item.paint.color?.r == 1.0 })
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsXmlWithoutEditableLayers() {
        AlightMotionXmlImporter.parse("<svg/>".toByteArray(), "not a scene")
    }
}

package ir.sina.tgsstudio

import ir.sina.tgsstudio.document.DocIndex
import ir.sina.tgsstudio.document.LayerRef
import ir.sina.tgsstudio.document.json.JsonArr
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonValue
import ir.sina.tgsstudio.editor.AnimatedProps
import ir.sina.tgsstudio.editor.LayerTarget
import ir.sina.tgsstudio.document.json.JsonWriter
import java.util.zip.GZIPInputStream
import ir.sina.tgsstudio.renderer.SceneBuilder
import ir.sina.tgsstudio.renderer.hasDrawableContent
import ir.sina.tgsstudio.ui.hasNativeRenderableContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlightMotionXmlImporterTest {
    @Test
    fun preservesNegativeLayerInPointsInsteadOfDelayingThemToCompositionZero() {
        val xml = """
            <scene title="Negative timing" width="512" height="512" fps="60" totalTime="3000">
              <nullobj id="1" label="Early layer" startTime="-500" endTime="1500">
                <transform><location value="256,256,0"/></transform>
              </nullobj>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "negative").document
        val layer = imported.layers.single()

        assertEquals(-30.0, layer.inPoint, 0.000001)
        assertEquals(90.0, layer.outPoint, 0.000001)
    }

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
        // Imported Lottie arrays are top-to-bottom, unlike Alight Motion's source XML.
        val importedLayers = layers.items.filterIsInstance<JsonObj>()
        val shape = importedLayers.single { it.string("nm") == "Box" }
        assertEquals(4, shape.int("ty"))
        assertTrue(shape.obj("ks")!!.obj("s")!!.bool("a") == true)
        val text = importedLayers.single { it.string("nm") == "Caption" }
        assertEquals(5, text.int("ty"))
        val textContent = (((text.obj("t")!!.obj("d")!!.arr("k")!!.items[0] as JsonObj).obj("s")!!.string("t")))
        assertEquals("Hello XML", textContent)
        val renderedText = SceneBuilder(result.document).build(0.0).layers.first { it.name == "Caption" }.text
        assertNotNull(renderedText)
        assertEquals("Hello XML", renderedText!!.text)
        assertEquals(156.0, renderedText.fontSize, 0.001)
        assertTrue("Referenced font files must be reported as not embedded", result.fontWarnings.contains("Roboto"))
    }


    @Test
    fun importsStaticAndAnimatedTransformPropertiesAsEditableTimelineTracks() {
        val xml = """
            <scene title="Transform tracks" width="512" height="512" fps="30" totalTime="2000">
              <shape id="static" label="Static transform" s=".rect" fillType="color">
                <transform>
                  <location value="120,140,0"/>
                  <pivot value="10,20,0"/>
                  <scale value="1,1,1"/>
                  <rotation value="15"/>
                  <opacity value="0.75"/>
                </transform>
                <fillColor value="#ffff0000"/>
                <property name="size" type="vec2" value="80,60"/>
              </shape>
              <shape id="animated" label="Animated transform" s=".rect" fillType="color">
                <transform>
                  <location><kf t="0" v="10,20,0"/><kf t="1" v="110,120,0"/></location>
                  <scale><kf t="0" v="1,1,1"/><kf t="1" v="2,2,1"/></scale>
                  <rotation><kf t="0" v="0"/><kf t="1" v="90"/></rotation>
                  <opacity><kf t="0" v="1"/><kf t="1" v="0.5"/></opacity>
                </transform>
                <fillColor value="#ff00ff00"/>
                <property name="size" type="vec2" value="80,60"/>
              </shape>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "fallback")
        val index = DocIndex(imported.document)
        val staticLayerIndex = imported.document.layers.indexOfFirst { it.name == "Static transform" }
        val animatedLayerIndex = imported.document.layers.indexOfFirst { it.name == "Animated transform" }
        assertTrue(staticLayerIndex >= 0)
        assertTrue(animatedLayerIndex >= 0)

        val staticTracks = AnimatedProps.of(index, LayerTarget(LayerRef(null, staticLayerIndex)))
        val animatedTracks = AnimatedProps.of(index, LayerTarget(LayerRef(null, animatedLayerIndex)))
        for (key in listOf("a", "p", "s", "r", "o")) {
            assertTrue("Static transform track '$key' missing", staticTracks.any { it.key == key })
            assertTrue("Animated transform track '$key' missing", animatedTracks.any { it.key == key })
        }
        assertTrue("Static position must remain a non-keyframed editable property", staticTracks.first { it.key == "p" }.let { !it.isAnimated })
        assertTrue("Animated position must retain its two keyframes", animatedTracks.first { it.key == "p" }.let { it.isAnimated && it.prop.arr("k")!!.items.size == 2 })
    }

    @Test
    fun convertsAlightMotionHalfExtentShapeSizesAndTextEmScale() {
        val xml = """
            <scene title="AM size units" width="512" height="512" fps="30" totalTime="1000">
              <shape id="rect" label="Rect" s=".rect" fillType="color">
                <transform><location value="256,256,0"/></transform>
                <fillColor value="#ffff0000"/>
                <property name="size" type="vec2" value="120,80"/>
              </shape>
              <text id="text" label="Text" size="40" font="googlefonts?name=Roboto&amp;weight=400">
                <transform><location value="256,256,0"/></transform>
                <content>سلام</content>
              </text>
            </scene>
        """.trimIndent().toByteArray()
        val imported = AlightMotionXmlImporter.parse(xml, "size units")
        val scene = SceneBuilder(imported.document).build(0.0)
        val rect = scene.layers.single { it.name == "Rect" }
        val points = rect.items.flatMap { it.contours }.flatMap { contour ->
            contour.segments.flatMap { segment ->
                listOf(segment.x0, segment.x1, segment.x2, segment.x3)
            }
        }
        assertEquals(240.0, points.maxOrNull()!! - points.minOrNull()!!, 0.001)
        val text = scene.layers.single { it.name == "Text" }.text
        assertNotNull(text)
        assertEquals(120.0, text!!.fontSize, 0.001)
    }

    @Test
    fun interpolatesNativeContourKeyframesWithAlightMotionCubicBezierEasing() {
        val xml = """
            <scene title="Knot easing" width="512" height="512" fps="30" totalTime="1000">
              <shape id="eased" label="Eased contour" s=".custom" fillType="color">
                <transform><location value="256,256,0"/></transform>
                <fillColor value="#ffff0000"/>
                <contour closed="false">
                  <knot>
                    <p><kf t="0" v="0,0" e="cubicBezier 0.42 0 1 1"/><kf t="1" v="100,0"/></p>
                    <in value="0,0"/><out value="0,0"/>
                  </knot>
                  <knot><p value="0,100"/><in value="0,0"/><out value="0,0"/></knot>
                </contour>
              </shape>
            </scene>
        """.trimIndent().toByteArray()
        val imported = AlightMotionXmlImporter.parse(xml, "knot easing")
        fun findPath(value: JsonValue): JsonObj? = when (value) {
            is JsonObj -> if (value.string("ty") == "sh") value else value.fields.values.firstNotNullOfOrNull(::findPath)
            is JsonArr -> value.items.firstNotNullOfOrNull(::findPath)
            else -> null
        }
        val pathProperty = findPath(imported.document.root)?.obj("ks") ?: error("Imported contour path missing")
        val pathFrames = pathProperty.arr("k")!!
        assertEquals("Shared cubic easing must stay on the original path keyframes, not expand to 8 samples per segment", 2, pathFrames.items.size)
        assertNotNull((pathFrames.items.first() as JsonObj).obj("o"))
        assertNotNull((pathFrames.items.first() as JsonObj).obj("i"))

        val layer = SceneBuilder(imported.document).build(15.0).layers.single()
        val firstX = layer.items.flatMap { it.contours }.first().segments.first().x0
        // cubic-bezier(0.42, 0, 1, 1) at x=.5 evaluates to about .315, not .5.
        assertEquals(31.5, firstX, 0.8)
    }

    @Test
    fun importsMediaAsAssetLayersAndRetainsExternalVideoReferences() {
        val xml = """
            <scene title="Media import" width="640" height="360" fps="30" totalTime="2000">
              <media id="still" label="Embedded still" type="image" src="data:image/png;base64,AAAA" width="320" height="180"/>
              <media id="still-file" label="External still file" type="image" src="/storage/emulated/0/Pictures/still.png" width="320" height="180"/>
              <media id="clip" label="External clip" type="video" src="/storage/emulated/0/Movies/demo.mp4" width="640" height="360"/>
            </scene>
        """.trimIndent().toByteArray()
        val imported = AlightMotionXmlImporter.parse(xml, "media")
        assertEquals(3, imported.importedLayers)
        assertEquals(0, imported.skippedLayers)
        assertEquals(2, imported.skippedMedia)
        val rawLayers = imported.document.root.arr("layers")!!.items.filterIsInstance<JsonObj>()
        assertTrue(rawLayers.all { it.int("ty") == 2 })
        val assets = imported.document.root.arr("assets")!!.items.filterIsInstance<JsonObj>().associateBy { it.string("id") }
        val videoLayer = rawLayers.single { it.string("nm") == "External clip" }
        val videoAsset = assets[videoLayer.string("refId")]!!
        assertEquals("/storage/emulated/0/Movies/demo.mp4", videoAsset.string("sinaVideoPath"))
        val scene = SceneBuilder(imported.document).build(0.0)
        assertEquals("/storage/emulated/0/Movies/demo.mp4", scene.layers.single { it.name == "External clip" }.videoPath)
        assertEquals("/storage/emulated/0/Pictures/still.png", scene.layers.single { it.name == "External still file" }.imagePath)
        assertTrue(scene.hasDrawableContent())
        val stillLayer = rawLayers.single { it.string("nm") == "Embedded still" }
        assertTrue(assets[stillLayer.string("refId")]!!.string("p")!!.startsWith("data:image/png;base64,"))
    }

    @Test
    fun preservesContentUriForExternalStillImageAssets() {
        val source = "content://com.example.media/images/still-01"
        val xml = """
            <scene title="Content URI image" width="320" height="240" fps="30" totalTime="1000">
              <media id="uri-image" label="SAF image" type="image" src="$source" width="640" height="480"/>
            </scene>
        """.trimIndent().toByteArray()
        val imported = AlightMotionXmlImporter.parse(xml, "content uri")
        val layer = SceneBuilder(imported.document).build(0.0).layers.single()
        assertEquals(source, layer.imagePath)
        assertTrue(SceneBuilder(imported.document).build(0.0).hasDrawableContent())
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
        assertTrue(filled.any { item -> item.contours.isNotEmpty() && item.paint.color?.let { it.r == 1.0 && it.g == 0.0 && it.b == 0.0 } == true })
        assertTrue(stroked.any { it.contours.isNotEmpty() && it.stroke != null })
    }


    @Test
    fun importsNativeFillColorTagCaseAndPreservesRgbChannels() {
        val xml = """
            <scene title="RGB color regression" width="512" height="512" fps="30" totalTime="3000">
              <shape id="1" label="Red" s=".rect" fillType="color">
                <fillColor value="#ffff0000"/>
                <property name="size" type="vec2" value="80,80"/>
              </shape>
              <shape id="2" label="Green" s=".rect" fillType="color">
                <fillColor value="#ff00ff00"/>
                <property name="size" type="vec2" value="80,80"/>
              </shape>
              <shape id="3" label="Blue" s=".rect" fillType="color">
                <fillColor value="#ff0000ff"/>
                <property name="size" type="vec2" value="80,80"/>
              </shape>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "fallback")
        val scene = SceneBuilder(imported.document).build(0.0)
        val expected = listOf(
            "Red" to Triple(1.0, 0.0, 0.0),
            "Green" to Triple(0.0, 1.0, 0.0),
            "Blue" to Triple(0.0, 0.0, 1.0),
        )
        expected.forEach { (name, rgb) ->
            val paint = scene.layers.first { it.name == name }.items.first { it.contours.isNotEmpty() }.paint.color
            assertNotNull("Missing fill paint for $name", paint)
            assertEquals("$name red channel", rgb.first, paint!!.r, 0.001)
            assertEquals("$name green channel", rgb.second, paint.g, 0.001)
            assertEquals("$name blue channel", rgb.third, paint.b, 0.001)
        }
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
        assertTrue(layer.items.any { item -> item.contours.isNotEmpty() && item.paint.color?.let { it.r == 1.0 && it.g == 0.0 && it.b == 0.0 } == true })
    }

    @Test
    fun importsNativeAlightMotionCustomPrimitivesAsEditableCanvasGeometry() {
        val xml = """
            <scene title="AM custom primitives" width="512" height="512" fps="30" totalTime="3000">
              <shape id="1" label="Plus" s=".plus" fillType="color">
                <transform><location value="80,80,0"/></transform>
                <fillColor value="#ffff0000"/>
                <property name="size" type="vec2" value="100,100"/>
                <property name="stemSize" type="float" value="40"/>
              </shape>
              <shape id="2" label="Multifoil" s=".multifoil" fillType="color">
                <transform><location value="180,80,0"/></transform>
                <fillColor value="#ff00ff00"/>
                <property name="pointCount" type="float" value="8"/>
                <property name="outerRadius" type="float" value="48"/>
                <property name="innerRadius" type="float" value="32"/>
                <property name="offsetAngle" type="float" value="-90"/>
              </shape>
              <shape id="3" label="Arc" s=".arc" fillType="none">
                <transform><location value="280,80,0"/></transform>
                <path-stroke direction="centered"><color value="#ff0000ff"/><size value="8"/></path-stroke>
                <property name="startAngle" type="float" value="-30"/>
                <property name="endAngle" type="float" value="210"/>
                <property name="radius" type="float" value="42"/>
              </shape>
              <shape id="4" label="Arrow" s=".arrow" fillType="color">
                <transform><location value="380,80,0"/></transform>
                <fillColor value="#ffffff00"/>
                <property name="lineWidth" type="float" value="24"/>
                <property name="headWidth" type="float" value="64"/>
                <property name="headLength" type="float" value="32"/>
              </shape>
              <shape id="5" label="Teardrop" s=".teardrop" fillType="color">
                <transform><location value="80,220,0"/></transform>
                <fillColor value="#ffff00ff"/>
                <property name="radius" type="float" value="42"/>
              </shape>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "fallback")
        assertEquals(5, imported.importedLayers)
        assertEquals(0, imported.skippedLayers)
        val scene = SceneBuilder(imported.document).build(0.0)
        assertEquals(5, scene.layers.size)
        assertTrue(scene.hasNativeRenderableContent())
        assertEquals(5, scene.layers.sumOf { layer -> layer.items.count { item -> item.contours.isNotEmpty() } })
    }

    @Test
    fun preservesAlightMotionVisibilityParentAndBlendMetadata() {
        val xml = """
            <scene title="Layer metadata" width="512" height="512" fps="30" totalTime="3000">
              <nullobj id="root" label="Parent" startTime="0" endTime="3000"/>
              <shape id="child" parent="root" label="Child" hidden="true" blending="screen" s=".rect" fillType="color">
                <transform><location value="256,256,0"/></transform>
                <fillColor value="#ffff0000"/>
                <property name="size" type="vec2" value="100,100"/>
              </shape>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "fallback")
        val layers = imported.document.root.arr("layers")!!
        val child = layers.items[0] as JsonObj
        assertEquals(2, child.int("parent"))
        assertEquals(2, child.int("bm"))
        assertTrue(child.bool("hd") == true)
    }

    @Test
    fun mapsAlightMotionExcludeToRealExclusionBlendMode() {
        val xml = """
            <scene title="Exclude" width="512" height="512" fps="30" totalTime="3000">
              <shape id="1" label="Excluded" blending="exclude" s=".rect" fillType="color">
                <transform><location value="256,256,0"/></transform>
                <fillColor value="#ffff0000"/>
                <property name="size" type="vec2" value="100,100"/>
              </shape>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "fallback")
        val layer = imported.document.layers.single()
        assertEquals(11, layer.raw.int("bm"))
        assertEquals(11, SceneBuilder(imported.document).build(0.0).layers.single().blendMode)
        imported.document.layers.single().raw.putString("nm", "Excluded edited")
        val exported = AlightMotionXmlExporter.export(imported.document).toString(Charsets.UTF_8)
        assertTrue(exported.contains("blending=\"exclude\""))
    }

    @Test
    fun preservesEachContourExcludeFlagAcrossXmlRoundTrip() {
        val xml = """
            <scene title="Contour exclusion" width="512" height="512" fps="60" totalTime="1000">
              <shape id="contours" label="Mixed contours" s=".rect" fillType="color">
                <transform><location value="256,256,0"/></transform>
                <path>
                  <contour d="M 0 0 L 20 0 L 20 20 Z" exclude="false"/>
                  <contour d="M 5 5 L 15 5 L 15 15 Z" exclude="true"/>
                  <contour d="M 30 30 L 40 30 L 40 40 Z" exclude="false"/>
                </path>
                <fillColor value="#ffff0000"/>
              </shape>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "contours")
        val layer = imported.document.layers.single()
        val group = layer.raw.arr("shapes")!!.items.filterIsInstance<JsonObj>().single()
        val items = group.arr("it")!!.items.filterIsInstance<JsonObj>()
        val paths = items.filter { it.string("ty") == "sh" }
        assertEquals(listOf(0, 1, 0), paths.map { it.int("_amContourExclude") })
        assertEquals(2, items.single { it.string("ty") == "fl" }.int("r"))

        layer.raw.putString("nm", "Mixed contours edited")
        val exported = AlightMotionXmlExporter.export(imported.document).toString(Charsets.UTF_8)
        assertEquals(1, Regex("exclude=\\"true\\"").findAll(exported).count())
        assertEquals(2, Regex("exclude=\\"false\\"").findAll(exported).count())
    }

    @Test
    fun mapsAlightMotionAddBlendModeToNativePlusAndExportsIt() {
        val xml = """
            <scene title="Add blend" width="512" height="512" fps="30" totalTime="3000">
              <shape id="1" label="Additive" blending="add" s=".rect" fillType="color">
                <transform><location value="256,256,0"/></transform>
                <fillColor value="#ffff0000"/>
                <property name="size" type="vec2" value="100,100"/>
              </shape>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "fallback")
        val layer = imported.document.layers.single()
        assertEquals(16, layer.raw.int("sinaBlend"))
        assertEquals(16, SceneBuilder(imported.document).build(0.0).layers.single().blendMode)
        val exported = AlightMotionXmlExporter.export(imported.document).toString(Charsets.UTF_8)
        assertTrue(exported.contains("blending=\"add\""))
    }

    @Test
    fun prefersExplicitTextContentOverEarlierPropertyValueNodes() {
        val xml = """
            <scene title="Text payload priority" width="512" height="512" fps="30" totalTime="1000">
              <text id="1" label="Persian caption" size="48">
                <property name="fontSize"><value>12</value></property>
                <content>متن فارسی</content>
              </text>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "fallback")
        val layer = imported.document.layers.single().raw
        val content = (((layer.obj("t")!!.obj("d")!!.arr("k")!!.items.single() as JsonObj)
            .obj("s")!!.string("t")))
        assertEquals("متن فارسی", content)
    }

    @Test
    fun preservesIntentionalWhitespaceInImportedText() {
        val xml = """
            <scene title="Text whitespace" width="512" height="512" fps="30" totalTime="3000">
              <text id="1" label="Weekday" size="48" font="googlefonts?name=Roboto&amp;weight=400">
                <content>Friday </content>
              </text>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "fallback")
        val layer = imported.document.layers.single().raw
        val content = (((layer.obj("t")!!.obj("d")!!.arr("k")!!.items.single() as JsonObj)
            .obj("s")!!.string("t")))
        assertEquals("Friday ", content)
    }
    @Test
    fun preservesSceneGroupAsPrecompositionWithItsOwnTransformAndOpacity() {
        val xml = """
            <scene title="Group transform" width="512" height="512" fps="30" totalTime="1000">
              <group id="group" label="Transformed group" startTime="0" endTime="1000">
                <transform>
                  <location value="120,140,0"/>
                  <pivot value="0,0"/>
                  <scale value="1,1"/>
                  <opacity value="0.5"/>
                </transform>
                <layers>
                  <shape id="child" label="Child shape" s=".rect" fillType="color">
                    <transform><location value="30,40,0"/></transform>
                    <fillColor value="#ffff0000"/>
                    <property name="size" type="vec2" value="20,20"/>
                  </shape>
                </layers>
              </group>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "group transform")
        val scene = SceneBuilder(imported.document).build(0.0)
        val group = scene.layers.single()
        val child = group.children.single()
        val world = group.matrix * child.matrix

        assertEquals("Transformed group", group.name)
        assertEquals(0.5, group.opacity, 0.001)
        assertEquals("Child shape", child.name)
        assertEquals(150.0, world.mapX(0.0, 0.0), 0.001)
        assertEquals(180.0, world.mapY(0.0, 0.0), 0.001)
        assertEquals(1, imported.document.precomps.size)
    }

    @Test
    fun mapsAlightMotionPrecompPivotOffsetsFromNestedSceneCentre() {
        // Transform values mirror the nested Group 1 / day-card structure in
        // "تقویم اسفند.xml": the XML pivot is relative to each nested scene centre.
        val xml = """
            <scene title="Calendar pivot regression" width="1080" height="1080" fps="30" totalTime="3033">
              <embedScene id="outer" label="Group 1" startTime="0" endTime="3033">
                <transform>
                  <location value="1216.219971,603.699219,0"/>
                  <pivot value="0,0.149414"/>
                </transform>
                <scene width="2507" height="1080" totalTime="3033" fps="30">
                  <embedScene id="day" label="1 Esfand" startTime="0" endTime="3033">
                    <transform>
                      <location value="1253.5,-71.602539,0"/>
                      <pivot value="0,305.950684"/>
                    </transform>
                    <scene width="2507" height="1080" totalTime="3033" fps="30">
                      <shape id="card" label="Calendar card" s=".rect" fillType="color" startTime="0" endTime="3033">
                        <transform><location value="577.679199,854.201172,0"/></transform>
                        <fillColor value="#ffffd101"/>
                        <property name="size" type="vec2" value="489,100"/>
                      </shape>
                    </scene>
                  </embedScene>
                </scene>
              </embedScene>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "calendar")
        assertEquals(1080, imported.document.width)
        assertEquals(1080, imported.document.height)
        val outer = SceneBuilder(imported.document).build(0.0).layers.single()
        val day = outer.children.single()
        val card = day.children.single()
        val compositionMatrix = outer.matrix * day.matrix * card.matrix

        // embedScene.location already includes pivot compensation. The nested scene centre
        // is the Lottie anchor; applying the XML pivot offset again shifts the content twice.
        // x = 577.679 - 37.280; y = 854.201 - 611.603 + 63.699.
        assertEquals(540.399, compositionMatrix.mapX(0.0, 0.0), 0.05)
        assertEquals(306.298, compositionMatrix.mapY(0.0, 0.0), 0.05)
    }

    @Test
    fun defaultsEmbeddedSceneAnchorToItsOwnCompositionCentre() {
        val xml = """
            <scene width="1080" height="1080" fps="30" totalTime="1000">
              <embedScene id="precomp" label="Centered precomp" startTime="0" endTime="1000">
                <transform><location value="540,540,0"/></transform>
                <scene width="1080" height="1080" totalTime="1000" fps="30">
                  <shape id="box" label="Box" s=".rect" fillType="color">
                    <transform><location value="540,540,0"/></transform>
                    <fillColor value="#ffff0000"/>
                    <property name="size" type="vec2" value="100,100"/>
                  </shape>
                </scene>
              </embedScene>
            </scene>
        """.trimIndent().toByteArray()
        val outer = SceneBuilder(AlightMotionXmlImporter.parse(xml, "fallback").document).build(0.0).layers.single()
        val box = outer.children.single()
        val world = outer.matrix * box.matrix
        assertEquals(540.0, world.mapX(0.0, 0.0), 0.001)
        assertEquals(540.0, world.mapY(0.0, 0.0), 0.001)
    }


    @Test
    fun importsRealCalendarEsfandAndExportsRenderedCompositionFixture() {
        val stream = javaClass.getResourceAsStream("/calendar_esfand.xml.gz")
            ?: error("Missing real Alight Motion calendar fixture")
        val xml = GZIPInputStream(stream).use { it.readBytes() }
        val imported = AlightMotionXmlImporter.parse(xml, "تقویم اسفند")
        assertEquals(1080, imported.document.width)
        assertEquals(1080, imported.document.height)
        assertEquals(30.0, imported.document.frameRate, 0.001)

        // Frame 45 (1.5 s) is after the weekday group enters and all three date cards are active.
        val scene = SceneBuilder(imported.document).build(45.0)
        val outer = scene.layers.single { it.name == "Group 1" }
        val firstDay = outer.children.single { it.name == "1 اسفند" }
        val card = firstDay.children.single { it.name == "Rounded Rectangle 1" }
        assertTrue(card.items.any { item -> item.contours.isNotEmpty() })
        val dayText = firstDay.children.mapNotNull { it.text?.text }
        assertTrue(dayText.contains("اسفند"))
        assertTrue(dayText.contains("1403"))

        val world = outer.matrix * firstDay.matrix * card.matrix
        assertEquals(540.399, world.mapX(0.0, 0.0), 0.05)
        // The source pivot is already compensated in embedScene.location. Applying it
        // again shifted the first card to y=0 and moved the circular badge to the canvas centre.
        assertEquals(306.298, world.mapY(0.0, 0.0), 0.05)

        val circleGroup = firstDay.children.single { it.name == "Group 1" }
        val outerCircle = circleGroup.children.single { it.name == "Circle 1" }
        val circleWorld = outer.matrix * firstDay.matrix * circleGroup.matrix * outerCircle.matrix
        assertEquals(921.399, circleWorld.mapX(0.0, 0.0), 0.05)
        assertEquals(306.298, circleWorld.mapY(0.0, 0.0), 0.05)

        fun flatten(layers: List<ir.sina.tgsstudio.renderer.SceneLayer>): List<ir.sina.tgsstudio.renderer.SceneLayer> =
            layers.flatMap { listOf(it) + flatten(it.children) }
        val allLayers = flatten(scene.layers)
        assertEquals("All 8 nested precompositions must remain distinct", 8, allLayers.count { it.children.isNotEmpty() })
        assertEquals("All 11 text layers must remain live text", 11, allLayers.count { it.text != null })
        val rawAssets = imported.document.root.arr("assets")!!.items.filterIsInstance<JsonObj>()
        val assetsById = rawAssets.associateBy { it.string("id") }
        val rawLayers = mutableListOf<JsonObj>()
        fun collectRawLayers(layers: ir.sina.tgsstudio.document.json.JsonArr) {
            layers.items.filterIsInstance<JsonObj>().forEach { raw ->
                rawLayers += raw
                raw.string("refId")?.let { assetsById[it]?.arr("layers")?.let(::collectRawLayers) }
            }
        }
        collectRawLayers(imported.document.root.arr("layers")!!)
        assertEquals("All 17 shape layers must remain in the imported hierarchy", 17, rawLayers.count { it.int("ty") == 4 })
        assertEquals("All 11 text layers must remain in the imported hierarchy", 11, rawLayers.count { it.int("ty") == 5 })
        assertTrue("The scene must contain actual painted geometry", allLayers.sumOf { it.items.size } > 0)
        assertEquals("All 3 native path elements must be retained", 3,
            Regex("<path(?:\\s|>)").findAll(xml.toString(Charsets.UTF_8)).count())
        assertEquals("All 6 source effects must be counted once", 6, imported.skippedEffects)
        val precompIds = rawAssets.map { it.string("id") }
        assertEquals("Every nested precomposition needs a unique asset ID", 8, precompIds.toSet().size)

        // The real calendar must survive XML export/re-import without changing
        // its nested precomp transforms or losing the original text payloads.
        val exported = AlightMotionXmlExporter.export(imported.document)
        val exportedXml = exported.toString(Charsets.UTF_8)
        assertTrue(exportedXml.contains("<content>اسفند</content>"))
        assertTrue(exportedXml.contains("<content>1403</content>"))
        val roundTrip = AlightMotionXmlImporter.parse(exported, "calendar round-trip")
        assertEquals(1080, roundTrip.document.width)
        assertEquals(1080, roundTrip.document.height)
        val roundTripOuter = SceneBuilder(roundTrip.document).build(0.0).layers.single { it.name == "Group 1" }
        val roundTripDay = roundTripOuter.children.single { it.name == "1 اسفند" }
        val roundTripCard = roundTripDay.children.single { it.name == "Rounded Rectangle 1" }
        val roundTripWorld = roundTripOuter.matrix * roundTripDay.matrix * roundTripCard.matrix
        assertEquals(world.mapX(0.0, 0.0), roundTripWorld.mapX(0.0, 0.0), 0.001)
        assertEquals(world.mapY(0.0, 0.0), roundTripWorld.mapY(0.0, 0.0), 0.001)

        val output = java.io.File("build/calendar-esfand-import.json")
        output.parentFile?.mkdirs()
        output.writeText(JsonWriter.write(imported.document.root), Charsets.UTF_8)
    }


    @Test
    fun convertsAlightMotionBottomToTopSiblingOrderForLottieAndCanvas() {
        val xml = """
            <scene title="Layer order" width="512" height="512" fps="30" totalTime="1000">
              <shape id="bottom" label="Bottom" s=".rect" fillType="color">
                <transform><location value="256,256,0"/></transform>
                <fillColor value="#ffff0000"/><property name="size" value="100,100"/>
              </shape>
              <shape id="top" label="Top" s=".rect" fillType="color">
                <transform><location value="256,256,0"/></transform>
                <fillColor value="#ff00ff00"/><property name="size" value="80,80"/>
              </shape>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "order")
        assertEquals(listOf("Top", "Bottom"), imported.document.layers.map { it.name })
        // SceneBuilder traverses Lottie layers bottom-first, restoring AM's source draw order.
        assertEquals(listOf("Bottom", "Top"), SceneBuilder(imported.document).build(0.0).layers.map { it.name })
    }

    @Test
    fun importsAlightMotionAlphaTrackMatteAndConnectsItToThePreviousSourceSibling() {
        val xml = """
            <scene title="Alpha matte" width="512" height="512" fps="30" totalTime="1000">
              <shape id="target" label="Target" s=".rect" fillType="color">
                <transform><location value="256,256,0"/></transform>
                <fillColor value="#ffff0000"/><property name="size" value="120,120"/>
              </shape>
              <shape id="matte" label="Matte" blending="mask" s=".circle" fillType="color">
                <transform><location value="256,256,0"/></transform>
                <fillColor value="#ffffffff"/><property name="size" value="80,80"/>
              </shape>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "matte")
        val rawLayers = imported.document.root.arr("layers")!!.items.filterIsInstance<JsonObj>()
        assertEquals("Matte", rawLayers[0].string("nm"))
        assertEquals(1, rawLayers[0].int("td"))
        assertEquals("Target", rawLayers[1].string("nm"))
        assertEquals(1, rawLayers[1].int("tt"))
        assertEquals(rawLayers[0].int("ind"), rawLayers[1].int("sinaMatteSourceInd"))

        val rendered = SceneBuilder(imported.document).build(0.0)
        assertEquals(1, rendered.layers.size) // matte source is consumed by its target
        assertEquals("Target", rendered.layers.single().name)
        assertNotNull(rendered.layers.single().matte)
        assertEquals("Matte", rendered.layers.single().matte!!.layer.name)
        assertEquals(false, rendered.layers.single().matte!!.inverted)
    }



    @Test
    fun importsExcludeAsBlendModeWithoutCreatingTrackMatte() {
        val xml = """
            <scene title="Exclude mode" width="128" height="128" fps="30" totalTime="1000">
              <shape id="exclude" label="Exclude layer" blending="exclude" s=".rect" fillType="color">
                <transform><location value="64,64,0"/></transform>
                <fillColor value="#ffff0000"/><property name="size" value="20,20"/>
              </shape>
            </scene>
        """.trimIndent().toByteArray()
        val imported = AlightMotionXmlImporter.parse(xml, "exclude")
        val raw = imported.document.root.arr("layers")!!.items.filterIsInstance<JsonObj>().single()
        assertEquals(11, raw.int("bm"))
        assertTrue(raw.int("td") == null)
        assertTrue(raw.int("tt") == null)
        assertEquals(11, SceneBuilder(imported.document).build(0.0).layers.single().blendMode)
    }

    @Test
    fun importsAlphaInvertedAndLumaTrackMatteModes() {
        val modes = listOf("mask" to 1, "mask-inverted" to 2, "luma" to 3, "luma-inverted" to 4, "matte" to 1)
        modes.forEach { (sourceMode, expectedType) ->
            val xml = """
                <scene title="Matte $sourceMode" width="128" height="128" fps="30" totalTime="1000">
                  <shape id="target" label="Target" s=".rect" fillType="color">
                    <transform><location value="64,64,0"/></transform>
                    <fillColor value="#ffff0000"/><property name="size" value="30,30"/>
                  </shape>
                  <shape id="matte" label="Matte" blending="$sourceMode" s=".circle" fillType="color">
                    <transform><location value="64,64,0"/></transform>
                    <fillColor value="#ffffffff"/><property name="size" value="20,20"/>
                  </shape>
                </scene>
            """.trimIndent().toByteArray()
            val imported = AlightMotionXmlImporter.parse(xml, "matte $sourceMode")
            val raw = imported.document.root.arr("layers")!!.items.filterIsInstance<JsonObj>()
            assertEquals(sourceMode, 1, raw[0].int("td"))
            assertEquals(sourceMode, expectedType, raw[1].int("tt") ?: -1)
            val rendered = SceneBuilder(imported.document).build(0.0).layers.single()
            assertEquals(sourceMode, expectedType == 2 || expectedType == 4, rendered.matte!!.inverted)
            assertEquals(sourceMode, expectedType == 3 || expectedType == 4, rendered.matte!!.luma)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsXmlWithoutEditableLayers() {
        AlightMotionXmlImporter.parse("<svg/>".toByteArray(), "not a scene")
    }

    @Test
    fun skippedImmediateSiblingDoesNotStealOrRetargetTrackMatte() {
        val xml = """
            <scene title="Skipped matte target" width="128" height="128" fps="30" totalTime="1000">
              <shape id="target" label="Later target" s=".rect" fillType="color">
                <transform><location value="64,64,0"/></transform>
                <fillColor value="#ffff0000"/><property name="size" value="80,80"/>
              </shape>
              <embedscene id="missing-precomp" label="Skipped sibling"/>
              <shape id="matte" label="Matte source" blending="mask" s=".circle" fillType="color">
                <transform><location value="64,64,0"/></transform>
                <fillColor value="#ffffffff"/><property name="size" value="40,40"/>
              </shape>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "skipped matte sibling")
        val rawLayers = imported.document.root.arr("layers")!!.items.filterIsInstance<JsonObj>()
        assertTrue(rawLayers.single { it.string("nm") == "Matte source" }.int("td") == null)
        assertTrue(rawLayers.single { it.string("nm") == "Later target" }.int("tt") == null)
        val scene = SceneBuilder(imported.document).build(0.0)
        assertEquals(setOf("Later target", "Matte source"), scene.layers.map { it.name }.toSet())
        assertTrue(scene.layers.all { it.matte == null })
    }


    @Test
    fun exportsTimelineValuesAsIntegersForNativeSceneParser() {
        val root = ir.sina.tgsstudio.document.json.JsonParser.parse(
            """{"v":"5.0.0","fr":60,"ip":0,"op":180,"w":512,"h":512,"layers":[{"ddd":0,"ind":1,"ty":3,"nm":"Null","sr":1,"ks":{},"ip":0,"op":180,"st":0,"bm":0}]}""",
        ) as JsonObj
        val document = ir.sina.tgsstudio.document.LottieDocument(root)
        val xml = String(AlightMotionXmlExporter.export(document), Charsets.UTF_8)

        // The native scene model parses fps, totalTime, startTime and endTime as integers.
        assertTrue(xml.contains("fps=\"60\""))
        assertTrue(xml.contains("totalTime=\"3000\""))
        assertTrue(xml.contains("startTime=\"0\""))
        assertTrue(xml.contains("endTime=\"3000\""))

        val roundTrip = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "timeline")
        assertEquals(60.0, roundTrip.document.frameRate, 0.001)
        assertEquals(180.0, roundTrip.document.outPoint, 0.001)
    }


    @Test
    fun exportsPrimitiveLocalPositionAndNestedGroupTransformAsPathGeometry() {
        val root = ir.sina.tgsstudio.document.json.JsonParser.parse(
            """{"v":"5.0.0","fr":60,"ip":0,"op":180,"w":512,"h":512,"layers":[{"ddd":0,"ind":1,"ty":4,"nm":"Primitive","ip":0,"op":180,"st":0,"ks":{},"shapes":[{"ty":"gr","nm":"Group","it":[{"ty":"rc","p":{"a":0,"k":[20,30]},"s":{"a":0,"k":[40,20]},"r":{"a":0,"k":0}},{"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100}},{"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[100,100]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}]}]}]}""",
        ) as JsonObj
        val document = ir.sina.tgsstudio.document.LottieDocument(root)
        val xml = String(AlightMotionXmlExporter.export(document), Charsets.UTF_8)

        // Local rectangle center (20,30), size (40,20), plus group offset (100,100).
        assertTrue(xml.contains("""d="M 100.000000 120.000000"""))
        assertTrue(xml.contains("""L 140.000000 120.000000"""))

        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "geometry")
        assertEquals(1, imported.importedLayers)
        assertTrue(imported.document.layers.single().shapes.any { it.kind == ir.sina.tgsstudio.document.ShapeKind.GROUP })
    }


    @Test
    fun importsAndRetainsAllGradientColorStops() {
        val xml = """
            <scene title="Gradient stops" width="512" height="512" fps="60" totalTime="3000">
              <shape id="gradient" label="Three stop gradient" s=".rect" fillType="color" startTime="0" endTime="3000">
                <transform><location value="256,256,0"/></transform>
                <property name="size" type="vec2" value="100,100"/>
                <gradient type="linear" startColor="#FFFF0000" endColor="#FF0000FF"
                  stops="0.000000:#FFFF0000;0.500000:#FF00FF00;1.000000:#FF0000FF" start="0,0" end="1,0"/>
              </shape>
            </scene>
        """.trimIndent().toByteArray()
        val imported = AlightMotionXmlImporter.parse(xml, "gradient")
        val layer = imported.document.layers.single()
        val group = layer.raw.arr("shapes")!!.items.filterIsInstance<JsonObj>().single()
        val gradient = group.arr("it")!!.items.filterIsInstance<JsonObj>().single { it.string("ty") == "gf" }
        val gradientData = gradient.obj("g")!!
        assertEquals(3, gradientData.int("p"))
        val encoded = gradientData.obj("k")!!.arr("k")!!
        assertEquals(18, encoded.items.size)
        assertEquals(0.5, (encoded.items[4] as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble(), 0.0001)
        assertEquals(0.5, (encoded.items[14] as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble(), 0.0001)
        assertEquals(1.0, (encoded.items[15] as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble(), 0.0001)
    }



    @Test
    fun importsRadialGradientTypeForFillAndStroke() {
        val xml = """
            <scene title="Radial gradients" width="512" height="512" fps="60" totalTime="1000">
              <shape id="radial" label="Radial fill and stroke" s=".rect" fillType="color" startTime="0" endTime="1000">
                <transform><location value="256,256,0"/></transform>
                <property name="size" type="vec2" value="120,120"/>
                <gradient type="radial" startColor="#FFFF0000" endColor="#FF0000FF"
                  stops="0.000000:#FFFF0000;1.000000:#FF0000FF" start="0.5,0.5" end="1,0.5"/>
                <path-stroke><size value="4"/><gradient type="radial" startColor="#FFFFFFFF" endColor="#FF000000"
                  stops="0.000000:#FFFFFFFF;1.000000:#FF000000" start="0.5,0.5" end="1,0.5"/></path-stroke>
              </shape>
            </scene>
        """.trimIndent().toByteArray()
        val imported = AlightMotionXmlImporter.parse(xml, "radial")
        val group = imported.document.layers.single().raw.arr("shapes")!!.items.filterIsInstance<JsonObj>().single()
        val styles = group.arr("it")!!.items.filterIsInstance<JsonObj>()
        assertEquals(2, styles.single { it.string("ty") == "gf" }.int("t"))
        assertEquals(2, styles.single { it.string("ty") == "gs" }.int("t"))
    }

    @Test
    fun importsSplitDimensionLocationAndPivotWithoutFlatteningAnimation() {
        val xml = """
            <scene title="Split transform" width="512" height="512" fps="60" totalTime="1000">
              <shape id="split" label="Split transform" s=".rect" fillType="color" startTime="0" endTime="1000">
                <transform>
                  <location><x value="120"/><y><kf t="0" v="80"/><kf t="1" v="180"/></y></location>
                  <pivot><x value="10"/><y value="20"/></pivot>
                </transform>
                <fillColor value="#FFFF0000"/>
                <property name="size" type="vec2" value="40,40"/>
              </shape>
            </scene>
        """.trimIndent().toByteArray()
        val layer = AlightMotionXmlImporter.parse(xml, "split").document.layers.single()
        val ks = layer.raw.obj("ks")!!
        val position = ks.obj("p")!!
        val anchor = ks.obj("a")!!
        assertEquals(true, position.bool("s"))
        assertEquals(120.0, (position.obj("x")!!["k"] as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble(), 0.000001)
        assertEquals(2, (position.obj("y")!!.arr("k")!!.items.size))
        assertEquals(10.0, (anchor.obj("x")!!["k"] as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble(), 0.000001)
        assertEquals(20.0, (anchor.obj("y")!!["k"] as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble(), 0.000001)
    }

    @Test
    fun importsGradientFillWithoutTruncatingMoreThanNineStops() {
        val stops = (0 until 12).joinToString(";") { index ->
            val position = index / 11.0
            val red = (index * 20).coerceAtMost(255)
            "${"%.6f".format(java.util.Locale.ROOT, position)}:#FF${"%02X".format(red)}00FF"
        }
        val xml = """
            <scene title="Many gradient stops" width="512" height="512" fps="30" totalTime="1000">
              <shape id="gradient" label="12-stop fill" s=".rect" fillType="gradient">
                <transform><location value="256,256,0"/></transform>
                <gradient type="linear" startColor="#FF0000FF" endColor="#FFFF00FF" stops="$stops" start="0,0" end="1,0"/>
                <property name="size" type="vec2" value="120,80"/>
              </shape>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "gradient stops")
        val layer = imported.document.layers.single { it.name == "12-stop fill" }
        val group = layer.raw.arr("shapes")!!.items.filterIsInstance<JsonObj>().single()
        val gradient = group.arr("it")!!.items.filterIsInstance<JsonObj>().single { it.string("ty") == "gf" }
        assertEquals(12, gradient.obj("g")!!.int("p"))
    }

    @Test
    fun importsGradientStrokeAsEditableGradientStrokeStyle() {
        val xml = """
            <scene title="Gradient stroke" width="512" height="512" fps="30" totalTime="1000">
              <shape id="stroke" label="Gradient stroke" s=".rect" fillType="none">
                <transform><location value="256,256,0"/></transform>
                <path-stroke direction="centered" join="round">
                  <gradient type="linear" startColor="#FFFF0000" endColor="#FF0000FF"
                    stops="0.000000:#FFFF0000;0.500000:#FF00FF00;1.000000:#FF0000FF"
                    start="0,0" end="1,0"/>
                  <size value="7"/>
                </path-stroke>
                <property name="size" type="vec2" value="120,80"/>
              </shape>
            </scene>
        """.trimIndent().toByteArray()

        val imported = AlightMotionXmlImporter.parse(xml, "gradient stroke")
        val layer = imported.document.layers.single { it.name == "Gradient stroke" }
        val group = layer.raw.arr("shapes")!!.items.filterIsInstance<JsonObj>().single()
        val gradientStroke = group.arr("it")!!.items.filterIsInstance<JsonObj>().single { it.string("ty") == "gs" }
        assertEquals(3, gradientStroke.obj("g")!!.int("p"))
        assertEquals(7.0, gradientStroke.obj("w")!!.double("k")!!, 0.001)
    }
}

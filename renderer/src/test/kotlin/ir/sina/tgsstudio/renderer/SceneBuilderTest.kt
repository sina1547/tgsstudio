package ir.sina.tgsstudio.renderer

import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.LayerRef
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SceneBuilderTest {
    private fun doc(layers: String, assets: String = "[]", extra: String = "") =
        LottieDocument(JsonParser.parse("""{"fr":60,"ip":0,"op":60,"w":512,"h":512,"assets":$assets,"layers":$layers$extra}""") as JsonObj)

    private fun p(v: String) = """{"a":0,"k":$v}"""
    private fun ks(pos: String = "[0,0]", rot: String = "0", scale: String = "[100,100]", o: String = "100") =
        """{"o":${p(o)},"r":${p(rot)},"p":${p(pos)},"a":${p("[0,0]")},"s":${p(scale)}}"""
    private val tr = """{"ty":"tr","p":${p("[0,0]")},"a":${p("[0,0]")},"s":${p("[100,100]")},"r":${p("0")},"o":${p("100")}}"""
    private val rect = """{"ty":"rc","p":${p("[0,0]")},"s":${p("[100,100]")},"r":${p("0")}}"""
    private val fill = """{"ty":"fl","c":${p("[1,0,0,1]")},"o":${p("100")}}"""
    private val stroke = """{"ty":"st","c":${p("[0,0,1,1]")},"o":${p("50")},"w":${p("4")},"lc":2,"lj":2}"""
    private fun shapeLayer(ind: Int, name: String, ks: String, shapes: String, extra: String = "") =
        """{"ind":$ind,"ty":4,"nm":"$name","ks":$ks,"ip":0,"op":60,"st":0,"shapes":[$shapes]$extra}"""
    private fun group(vararg items: String) = """{"ty":"gr","it":[${items.joinToString(",")}]}"""

    @Test fun fillIsPaintedBelowStrokeAndSeesPathsAboveIt() {
        // AE order: path above stroke above fill -> fill paints first, stroke on top
        val d = doc("[${shapeLayer(1, "L", ks(), group(rect, stroke, fill, tr))}]")
        val items = SceneBuilder(d).build(0.0).layers.single().items
        assertEquals(2, items.size)
        assertNull(items[0].stroke); assertNotNull(items[1].stroke)
        near(0.5, items[1].paint.opacity)
        assertEquals(listOf(0, 2), items[0].shapePath); assertEquals(listOf(0, 1), items[1].shapePath)
        assertEquals(1, items[0].contours.size)
    }

    @Test fun parentFillIncludesContoursFromNestedGroupsAndComposesTheirTransforms() {
        val childTransform = """{"ty":"tr","p":${p("[10,20]")},"a":${p("[0,0]")},"s":${p("[100,100]")},"r":${p("0")},"o":${p("100")}}"""
        val parentTransform = """{"ty":"tr","p":${p("[100,200]")},"a":${p("[0,0]")},"s":${p("[100,100]")},"r":${p("0")},"o":${p("100")}}"""
        val nested = group(rect, childTransform)
        val d = doc("[${shapeLayer(1, "Nested", ks(), group(nested, fill, parentTransform))}]")

        val scene = SceneBuilder(d).build(0.0)
        val item = scene.layers.single().items.single()

        // The parent fill must receive the child's geometry. The child's transform is baked
        // into the returned contour; the parent transform remains on the PaintItem matrix.
        assertEquals(1, item.contours.size)
        near(60.0, item.contours.single().segments.first().x0)
        near(-30.0, item.contours.single().segments.first().y0)
        near(100.0, item.matrix.e)
        near(200.0, item.matrix.f)
    }

    @Test fun deeplyNestedGroupContoursReachTheOuterPaintOperator() {
        val innerTransform = """{"ty":"tr","p":${p("[3,4]")},"a":${p("[0,0]")},"s":${p("[100,100]")},"r":${p("0")},"o":${p("100")}}"""
        val middleTransform = """{"ty":"tr","p":${p("[10,20]")},"a":${p("[0,0]")},"s":${p("[100,100]")},"r":${p("0")},"o":${p("100")}}"""
        val outerTransform = """{"ty":"tr","p":${p("[100,200]")},"a":${p("[0,0]")},"s":${p("[100,100]")},"r":${p("0")},"o":${p("100")}}"""
        val nested = group(group(rect, innerTransform), middleTransform)
        val d = doc("[${shapeLayer(1, "Deep", ks(), group(nested, fill, outerTransform))}]")

        val item = SceneBuilder(d).build(0.0).layers.single().items.single()
        assertEquals(1, item.contours.size)
        near(63.0, item.contours.single().segments.first().x0)
        near(-26.0, item.contours.single().segments.first().y0)
        near(100.0, item.matrix.e)
        near(200.0, item.matrix.f)
    }

    @Test fun paintOnlyAppliesToPathsAboveIt() {
        val ell = """{"ty":"el","p":${p("[0,0]")},"s":${p("[10,10]")}}"""
        val d = doc("[${shapeLayer(1, "L", ks(), group(rect, fill, ell, tr))}]")
        assertEquals(1, SceneBuilder(d).build(0.0).layers.single().items.single().contours.size)
    }

    @Test fun parentChainComposesTransforms() {
        val parent = """{"ind":1,"ty":3,"nm":"P","ks":${ks(pos = "[100,0]", rot = "90")},"ip":0,"op":60}"""
        val child = shapeLayer(2, "C", ks(pos = "[10,0]"), group(rect, fill, tr), ""","parent":1""")
        val scene = SceneBuilder(doc("[$child,$parent]")).build(0.0)
        val m = scene.layers.first { it.name == "C" }.matrix
        // child point (0,0) -> +10 in x, rotated 90deg clockwise -> +10 in y, then parent offset +100 in x
        near(100.0, m.mapX(0.0, 0.0), 1e-6); near(10.0, m.mapY(0.0, 0.0), 1e-6)
    }

    @Test fun splitDimensionPositionAndAnchorAreBothApplied() {
        val ks = JsonParser.parse(
            """{"p":{"s":true,"x":{"a":0,"k":120},"y":{"a":0,"k":80}},"a":{"s":true,"x":{"a":0,"k":10},"y":{"a":0,"k":20}},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0}}"""
        ) as JsonObj
        val matrix = Transforms.of(ks, 0.0)
        near(110.0, matrix.e)
        near(60.0, matrix.f)
    }

    @Test fun layersOutsideTheirTimeRangeAreSkipped() {
        val l = shapeLayer(1, "L", ks(), group(rect, fill, tr)).replace(""""ip":0,"op":60""", """"ip":10,"op":20""")
        val b = SceneBuilder(doc("[$l]"))
        assertEquals(0, b.build(5.0).layers.size); assertEquals(1, b.build(15.0).layers.size); assertEquals(0, b.build(20.0).layers.size)
    }

    @Test fun bottomLayerPaintsFirst() {
        val a = shapeLayer(1, "top", ks(), group(rect, fill, tr)); val b = shapeLayer(2, "bottom", ks(), group(rect, fill, tr))
        assertEquals(listOf("bottom", "top"), SceneBuilder(doc("[$a,$b]")).build(0.0).layers.map { it.name })
    }

    @Test fun soloShowsOnlySelectedRootLayersWithoutChangingDocumentVisibility() {
        val a = shapeLayer(1, "first", ks(), group(rect, fill, tr))
        val b = shapeLayer(2, "second", ks(), group(rect, fill, tr))
        val c = shapeLayer(3, "third", ks(), group(rect, fill, tr))
        val d = doc("[$a,$b,$c]")
        val builder = SceneBuilder(d)

        val solo = builder.build(0.0, setOf(LayerRef(null, 1)))

        assertEquals(listOf("second"), solo.layers.map { it.name })
        assertEquals(listOf("third", "second", "first"), builder.build(0.0).layers.map { it.name })
        assertTrue(d.layers.none { it.hidden })
    }

    @Test fun soloSupportsMoreThanOneSelectedRootLayer() {
        val a = shapeLayer(1, "first", ks(), group(rect, fill, tr))
        val b = shapeLayer(2, "second", ks(), group(rect, fill, tr))
        val c = shapeLayer(3, "third", ks(), group(rect, fill, tr))
        val solo = SceneBuilder(doc("[$a,$b,$c]")).build(0.0, setOf(LayerRef(null, 0), LayerRef(null, 2)))

        assertEquals(setOf("first", "third"), solo.layers.map { it.name }.toSet())
    }

    @Test fun precompUsesLocalTimeAndKeepsRefs() {
        val inner = """{"id":"c","layers":[${shapeLayer(1, "in", ks(pos = """[0,0]"""), group(rect, fill, tr))}]}"""
        val pre = """{"ind":1,"ty":0,"nm":"pre","refId":"c","ks":${ks()},"ip":0,"op":60,"st":10}"""
        val s = SceneBuilder(doc("[$pre]", "[$inner]")).build(5.0)   // inner time -5 is outside inner ip..op
        assertEquals(0, s.layers.single().children.size)
        val s2 = SceneBuilder(doc("[$pre]", "[$inner]")).build(20.0)
        val child = s2.layers.single().children.single()
        assertEquals("c", child.ref.scope); assertEquals(0, child.ref.index)
    }

    @Test fun animatedTransformFollowsKeyframes() {
        val anim = """{"a":1,"k":[{"t":0,"s":[0,0],"e":[100,0]},{"t":60,"s":[100,0]}]}"""
        val ksA = """{"o":${p("100")},"r":${p("0")},"p":$anim,"a":${p("[0,0]")},"s":${p("[100,100]")}}"""
        val d = doc("[${shapeLayer(1, "L", ksA, group(rect, fill, tr))}]")
        near(50.0, SceneBuilder(d).build(30.0).layers.single().matrix.e)
    }

    @Test fun reportsUnsupportedFeaturesInsteadOfDroppingSilently() {
        val rep = """{"ty":"rp","c":${p("3")}}"""
        val d = doc("[${shapeLayer(1, "L", ks(), group(rect, fill, rep, tr))}]")
        assertTrue("repeater" in SceneBuilder(d).build(0.0).unsupported)
        val text = """{"ind":2,"ty":5,"nm":"t","ks":${ks()},"t":{"d":{"k":[{"s":{"t":"hello","s":40,"f":"Roboto","j":0,"lh":48,"ls":0,"fc":[1,1,1],"sc":[0,0,0],"sw":2,"sz":[512,0]}}]}},"ip":0,"op":60}"""
        val textScene = SceneBuilder(doc("[$text]")).build(0.0)
        assertEquals("hello", textScene.layers.single().text?.text)
        val textStroke = textScene.layers.single().text?.strokeColor ?: error("Text stroke should be parsed")
        assertEquals(0.0, textStroke.r)
        assertEquals(0.0, textStroke.g)
        assertEquals(0.0, textStroke.b)
        assertEquals(1.0, textStroke.a)
        assertEquals(2.0, textScene.layers.single().text?.strokeWidth)
        assertTrue("text layers" !in textScene.unsupported)
    }

    @Test fun roundedCornersModifierChangesSceneGeometry() {
        val rounded = """{"ty":"rd","r":${p("10")}}"""
        val d = doc("[${shapeLayer(1, "L", ks(), group(rect, rounded, fill, tr))}]")
        val scene = SceneBuilder(d).build(0.0)
        val contour = scene.layers.single().items.single().contours.single()
        assertTrue(contour.length < Shapes.rect(0.0, 0.0, 100.0, 100.0, 0.0).length)
        assertTrue("rounded corners modifier" !in scene.unsupported)
    }

    @Test fun excludeMergePathsWithStrokeUseLottieFallback() {
        val source = """[{"ind":1,"ty":4,"nm":"L","ks":{"o":{"a":0,"k":100},"r":{"a":0,"k":0},"p":{"a":0,"k":[0,0]},"a":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]}},"ip":0,"op":60,"st":0,"shapes":[{"ty":"gr","it":[{"ty":"rc","p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]}},{"ty":"rc","p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[60,60]}},{"ty":"mm","mm":5},{"ty":"st","c":{"a":0,"k":[1,0,0,1]},"w":{"a":0,"k":2}},{"ty":"tr","p":{"a":0,"k":[0,0]},"a":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}]}]}]"""
        val scene = SceneBuilder(doc(source)).build(0.0)
        assertTrue(
            "exclude merge paths with stroke" in scene.unsupported,
            "exclude merge path strokes require the exact Lottie boolean boundary"
        )
    }

    @Test fun mergePathsModeOneKeepsAllPathsInOnePaintOperation() {
        val merge = """{"ty":"mm","mm":1}"""
        val scene = SceneBuilder(doc("[${shapeLayer(1, "L", ks(), group(rect, rect, merge, fill, tr))}]")).build(0.0)

        assertTrue(scene.unsupported.isEmpty())
        assertEquals(1, scene.layers.single().items.size)
        assertEquals(2, scene.layers.single().items.single().contours.size)
    }

    @Test fun excludeMergePathsUseEvenOddFillWithoutFallback() {
        val source = """[{"ind":1,"ty":4,"nm":"L","ks":{"o":{"a":0,"k":100},"r":{"a":0,"k":0},"p":{"a":0,"k":[0,0]},"a":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]}},"ip":0,"op":60,"st":0,"shapes":[{"ty":"gr","it":[{"ty":"rc","p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]}},{"ty":"rc","p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]}},{"ty":"mm","mm":5},{"ty":"fl","c":{"a":0,"k":[1,0,0,1]}},{"ty":"tr","p":{"a":0,"k":[0,0]},"a":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}]}]}]"""
        val scene = SceneBuilder(doc(source)).build(0.0)
        assertTrue(scene.unsupported.isEmpty())
        val paint = scene.layers.single().items.single()
        assertTrue(paint.evenOdd)
        assertEquals(2, paint.contours.size)
    }

    @Test fun booleanMergePathsModesRemainUnsupported() {
        val merge = """{"ty":"mm","mm":2}"""
        val scene = SceneBuilder(doc("[${shapeLayer(1, "L", ks(), group(rect, rect, merge, fill, tr))}]")).build(0.0)

        assertTrue("merge paths mode 2" in scene.unsupported)
    }

    @Test fun trimAppliesToPathsAboveIt() {
        val line = """{"ty":"sh","ks":${p("""{"c":false,"i":[[0,0],[0,0]],"o":[[0,0],[0,0]],"v":[[0,0],[100,0]]}""")}}"""
        val trim = """{"ty":"tm","s":${p("0")},"e":${p("50")},"o":${p("0")},"m":1}"""
        val d = doc("[${shapeLayer(1, "L", ks(), group(line, trim, stroke, tr))}]")
        val c = SceneBuilder(d).build(0.0).layers.single().items.single().contours.single()
        near(50.0, c.length, 0.5)
    }

    @Test fun layerBlendModeIsPreservedForCompositing() {
        val layer = shapeLayer(1, "multiply", ks(), group(rect, fill, tr), ""","bm":1""")
        val scene = SceneBuilder(doc("[$layer]")).build(0.0)
        assertEquals(1, scene.layers.single().blendMode)
        assertTrue("blend modes" !in scene.unsupported)
    }

    @Test fun lumaAndInvertedLumaMattesAreRecognized() {
        val src = shapeLayer(1, "luma source", ks(), group(rect, fill, tr), ""","td":1""")
        val target = shapeLayer(2, "luma target", ks(), group(rect, fill, tr), ""","tt":3""")
        val scene = SceneBuilder(doc("[$src,$target]")).build(0.0)
        assertEquals(1, scene.layers.size)
        assertEquals(false, scene.layers.single().matte!!.inverted)
        assertEquals(true, scene.layers.single().matte!!.luma)
        assertTrue("luma matte" !in scene.unsupported)
    }

    @Test fun subtractAndIntersectMaskModesArePreserved() {
        val masks = ""","masksProperties":[
            {"mode":"a","pt":{"a":0,"k":{"c":true,"v":[[0,0],[20,0],[20,20]],"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]]}}},
            {"mode":"s","pt":{"a":0,"k":{"c":true,"v":[[5,5],[15,5],[15,15]],"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]]}}},
            {"mode":"i","pt":{"a":0,"k":{"c":true,"v":[[1,1],[19,1],[19,19]],"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]]}}}
        ]"""
        val layer = shapeLayer(1, "Masked", ks(), group(rect, fill, tr), masks)
        val scene = SceneBuilder(doc("[$layer]")).build(0.0)
        assertEquals(listOf("a", "s", "i"), scene.layers.single().masks.map { it.mode })
        assertTrue("mask modes other than Add" !in scene.unsupported)
    }

    @Test fun alphaMatteIsLinked() {
        val src = shapeLayer(1, "matte", ks(), group(rect, fill, tr), ""","td":1""")
        val tgt = shapeLayer(2, "target", ks(), group(rect, fill, tr), ""","tt":1""")
        val s = SceneBuilder(doc("[$src,$tgt]")).build(0.0)
        assertEquals(1, s.layers.size); assertEquals("matte", s.layers[0].matte!!.layer.name)
    }

    @Test fun matteSourceHonorsItsVisibilityWindow() {
        val src = shapeLayer(1, "timed matte", ks(), group(rect, fill, tr), ""","td":1""")
            .replace("\"ip\":0,\"op\":60", "\"ip\":10,\"op\":20")
        val target = shapeLayer(2, "target", ks(), group(rect, fill, tr), ""","tt":1""")

        val before = SceneBuilder(doc("[$src,$target]")).build(0.0).layers.single().matte!!.layer
        assertEquals(0.0, before.opacity)
        assertTrue(before.items.isEmpty())

        val active = SceneBuilder(doc("[$src,$target]")).build(15.0).layers.single().matte!!.layer
        assertTrue(active.opacity > 0.99)
        assertTrue(active.items.isNotEmpty())
    }

    @Test fun realisticFixtureBuildsAndReportsTheUnknowns() {
        val d = LottieDocument(JsonParser.parse(javaClass.getResourceAsStream("/sample.json")!!.readBytes().toString(Charsets.UTF_8)) as JsonObj)
        val s = SceneBuilder(d).build(30.0)
        assertTrue(s.layers.isNotEmpty())
        assertTrue(s.layers.any { it.text?.text == "سلام" })
        assertTrue("text layers" !in s.unsupported)
        assertTrue(s.unsupported.any { it.startsWith("layer type 99") })
        assertTrue(s.unsupported.any { it.contains("zz_future") })
    }

    @Test fun maskOpacityFeatherExpansionAndDisabledStateArePreserved() {
        val path = """{"a":0,"k":{"c":true,"v":[[0,0],[20,0],[20,20]],"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]]}}"""
        val masks = ""","masksProperties":[
            {"mode":"a","inv":true,"pt":$path,"o":${p("50")},"f":${p("[4,6]")},"x":${p("2")}},
            {"mode":"n","pt":$path}
        ]"""
        val layer = shapeLayer(1, "Mask metadata", ks(), group(rect, fill, tr), masks)
        val scene = SceneBuilder(doc("[$layer]")).build(0.0)
        val active = scene.layers.single().masks[0]
        assertEquals(true, active.inverted)
        assertEquals(0.5, active.opacity, 0.0001)
        assertEquals(4.0, active.featherX, 0.0001)
        assertEquals(6.0, active.featherY, 0.0001)
        assertEquals(2.0, active.expansion, 0.0001)
        assertEquals(true, active.enabled)
        val disabled = scene.layers.single().masks[1]
        assertEquals("n", disabled.mode)
        assertEquals(false, disabled.enabled)
        assertTrue("mask opacity" in scene.unsupported)
        assertTrue("mask feather" in scene.unsupported)
        assertTrue("mask expansion" in scene.unsupported)
    }

    @Test fun explicitTrackMatteSourceSurvivesLayerReordering() {
        val source = shapeLayer(10, "Moved matte", ks(), group(rect, fill, tr), ""","td":1""")
        val target = shapeLayer(20, "Moved target", ks(), group(rect, fill, tr), ""","tt":1,"sinaMatteSourceInd":10""")
        val scene = SceneBuilder(doc("[$target,$source]")).build(0.0)
        assertEquals(1, scene.layers.size)
        assertEquals("Moved target", scene.layers.single().name)
        assertEquals("Moved matte", scene.layers.single().matte?.layer?.name)
    }

    @Test fun unreferencedMatteSourceIsNotSilentlyHidden() {
        val source = shapeLayer(10, "Orphan matte", ks(), group(rect, fill, tr), ""","td":1""")
        val scene = SceneBuilder(doc("[$source]")).build(0.0)
        assertEquals(listOf("Orphan matte"), scene.layers.map { it.name })
        assertTrue(scene.layers.single().items.isNotEmpty())
    }


}

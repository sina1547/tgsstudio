package ir.sina.tgsstudio.editor

import ir.sina.tgsstudio.document.LayerRef
import ir.sina.tgsstudio.document.ShapeRef
import ir.sina.tgsstudio.document.json.JsonArr
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonNum
import ir.sina.tgsstudio.document.json.JsonValue
import ir.sina.tgsstudio.document.json.deepCopy
import ir.sina.tgsstudio.renderer.SceneBuilder
import ir.sina.tgsstudio.renderer.SceneBoundsScanner
import kotlin.test.*

class TgsPrepareTest {
    @Test fun starAndPolygonToolsCreateStandardPaths() {
        val s = EditorSession(Creator.blankDocument("t"))
        s.addStar(256.0, 256.0, 100.0); s.addPolygon(256.0, 256.0, 100.0)
        val types = s.doc.layers.flatMap { l -> l.shapes.flatMap { g -> g.children.map { it.typeCode } } }
        assertTrue("sr" !in types, types.toString()); assertEquals(2, types.count { it == "sh" })
        // and they still behave like any path: editable in the node editor
        s.select(listOf(ShapeTarget(ShapeRef(LayerRef(null, 0), listOf(0)))))
        assertNotNull(s.pathShape()); assertEquals(6, s.pathBezier(s.pathShape()!!)!!.count)   // the default polygon is a hexagon
    }

    @Test fun staticStarsAreConvertedOnExportWithoutChangingTheDrawing() {
        val doc = docOf("[${layerJson(1, "L", ks(pos = "[256,256,0]"), groupJson("""{"ty":"sr","sy":1,"p":${p("[0,0]")},"r":${p("0")},"pt":${p("5")},"or":${p("80")},"ir":${p("35")},"os":${p("0")},"is":${p("0")}}""", fillJson, trJson))}]")
        val before = SceneBuilder(doc).build(0.0).layers.single().items.single().contours.single().length
        val original = doc.root.deepCopy()
        val (copy, report) = TgsPrepare.repaired(doc)
        assertEquals(1, report.starsConverted); assertEquals(original, doc.root, "exporting must not modify the open project")
        assertEquals("sh", copy.layers.single().shapes.single().children.first().typeCode)
        near(before, SceneBuilder(copy).build(0.0).layers.single().items.single().contours.single().length, 1e-2)   // coordinates are stored to 3 decimals
    }

    @Test fun animatedOrRoundedStarsAreLeftAloneForTheValidatorToReport() {
        val anim = """{"a":1,"k":[{"t":0,"s":[60],"i":{"x":[0.8],"y":[0.8]},"o":{"x":[0.2],"y":[0.2]}},{"t":30,"s":[90]}]}"""
        val animated = docOf("[${layerJson(1, "L", ks(), groupJson("""{"ty":"sr","sy":1,"p":${p("[0,0]")},"r":${p("0")},"pt":${p("5")},"or":$anim,"ir":${p("30")},"os":${p("0")},"is":${p("0")}}""", fillJson, trJson))}]")
        assertEquals(0, TgsPrepare.repaired(animated).second.starsConverted)
        val rounded = docOf("[${layerJson(1, "L", ks(), groupJson("""{"ty":"sr","sy":1,"p":${p("[0,0]")},"r":${p("0")},"pt":${p("5")},"or":${p("80")},"ir":${p("30")},"os":${p("40")},"is":${p("0")}}""", fillJson, trJson))}]")
        assertEquals(0, TgsPrepare.repaired(rounded).second.starsConverted)
    }

    @Test fun telegramExportRemovesOnlyVisuallyRedundantMergePaths() {
        val merge = """{"ty":"mm","mm":1}"""
        val intersect = """{"ty":"mm","mm":4}"""
        val source = docOf("[${layerJson(1, "L", ks(pos = "[256,256,0]"), groupJson(rectJson(), rectJson(), merge, fillJson, trJson))}]")
        val before = SceneBuilder(source).build(0.0).layers.single().items.single().contours.size

        val (clean, _) = TgsPrepare.telegramExport(source)
        val shapeItems = clean.layers.single().shapes.single().children
        assertFalse(shapeItems.any { it.typeCode == "mm" && (it.raw.int("mm") ?: 1) == 1 })
        assertEquals(before, SceneBuilder(clean).build(0.0).layers.single().items.single().contours.size)

        val singleOperand = docOf("[${layerJson(1, "L", ks(pos = "[256,256,0]"), groupJson(rectJson(), intersect, fillJson, trJson))}]")
        val (singleClean, _) = TgsPrepare.telegramExport(singleOperand)
        assertFalse(singleClean.layers.single().shapes.single().children.any { it.typeCode == "mm" },
            "An intersect with one path operand is a no-op and must not block Telegram export")

        val mergedThenIntersected = docOf("[${layerJson(1, "L", ks(pos = "[256,256,0]"), groupJson(rectJson(), rectJson(), merge, intersect, fillJson, trJson))}]")
        val (mergedClean, _) = TgsPrepare.telegramExport(mergedThenIntersected)
        assertFalse(mergedClean.layers.single().shapes.single().children.any { it.typeCode == "mm" },
            "An intersect after a merge has one effective path operand and is also a no-op")

        val unsupported = docOf("[${layerJson(1, "L", ks(pos = "[256,256,0]"), groupJson(rectJson(), rectJson(), intersect, fillJson, trJson))}]")
        val (kept, _) = TgsPrepare.telegramExport(unsupported)
        assertTrue(kept.layers.single().shapes.single().children.any { it.typeCode == "mm" && it.raw.int("mm") == 4 },
            "Boolean merge operations must not be deleted or approximated")
    }

    @Test fun telegramExportConvertsFillOnlyExcludeToEvenOddAndKeepsRequiredStrokeBooleanOps() {
        val exclude = """{"ty":"mm","mm":5}"""
        val stroke = """{"ty":"st","nm":"Stroke","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100},"w":{"a":0,"k":2},"lc":2,"lj":2,"ml":4}"""
        val position = ks(pos = "[256,256,0]")

        val fillSource = docOf("[${layerJson(1, "Fill", position, groupJson(rectJson(), rectJson(), exclude, fillJson, trJson))}]")
        val beforeEvenOdd = SceneBuilder(fillSource).build(0.0).layers.single().items.single().evenOdd
        val (fillClean, _) = TgsPrepare.telegramExport(fillSource)
        val fillGroup = fillClean.layers.single().shapes.single()
        assertFalse(fillGroup.children.any { it.typeCode == "mm" })
        assertEquals(2, fillGroup.children.single { it.typeCode == "fl" }.raw.int("r"))
        assertEquals(beforeEvenOdd, SceneBuilder(fillClean).build(0.0).layers.single().items.single().evenOdd)

        val strokeSource = docOf("[${layerJson(1, "Stroke", position, groupJson(rectJson(), rectJson(), exclude, stroke, trJson))}]")
        val (strokeClean, _) = TgsPrepare.telegramExport(strokeSource)
        assertTrue(strokeClean.layers.single().shapes.single().children.any { it.typeCode == "mm" && it.raw.int("mm") == 5 },
            "A multi-path Exclude stroke must retain its real boolean boundary")

        val singleStrokeSource = docOf("[${layerJson(1, "Single stroke", position, groupJson(rectJson(), exclude, stroke, trJson))}]")
        val (singleStrokeClean, _) = TgsPrepare.telegramExport(singleStrokeSource)
        assertFalse(singleStrokeClean.layers.single().shapes.single().children.any { it.typeCode == "mm" },
            "A one-operand Exclude is a no-op even when followed by a stroke")
    }

    @Test fun telegramExportRemovesOnlyStaticSelfReferentialScaleExpressions() {
        val identity = """{"a":0,"k":[32.371,36.97,100],"x":"var ${'
        val bad = docOf("""[{"ind":1,"ty":3,"nm":"n","ks":{"o":${p("100")},"r":${p("0")},"p":{"a":1,"k":[{"t":0,"s":[0,0,0]},{"t":60,"s":[100,0,0]}]},"a":${p("[0,0,0]")},"s":${p("[100,100,100]")}},"ip":0,"op":180}]""")
        assertEquals(1, TgsPrepare.repaired(bad).second.keyframeListsRepaired)
        val s = EditorSession(Creator.blankDocument("t")); s.addRect(256.0, 256.0, 50.0, 50.0)
        assertFalse(TgsPrepare.repaired(s.doc).second.any)
    }

    @Test fun telegramExportWrapsOversizedAndLongRootScenesInACompliantPrecomp() {
        val doc = Creator.blankDocument("oversized source")
        EditorSession(doc).addRect(540.0, 540.0, 120.0, 120.0)
        doc.root.putDouble("w", 1080.0)
        doc.root.putDouble("h", 1080.0)
        doc.root.putDouble("ip", 60.0)
        doc.root.putDouble("op", 243.0)
        val originalLayerCount = doc.layers.size

        val (clean, _) = TgsPrepare.telegramExport(doc)
        val rootLayer = clean.layers.single()
        val source = clean.precomps.single()

        assertEquals(512, clean.width)
        assertEquals(512, clean.height)
        assertEquals(60.0, clean.inPoint, 0.000001)
        assertEquals(240.0, clean.outPoint, 0.000001)
        assertEquals(3.0, clean.durationSeconds, 0.000001)
        assertEquals(60.0, rootLayer.inPoint, 0.000001)
        assertEquals(240.0, rootLayer.outPoint, 0.000001)
        assertEquals(0.0, rootLayer.startTime, 0.000001)
        assertEquals(ir.sina.tgsstudio.document.LayerType.PRECOMP, rootLayer.type)
        assertEquals("tgs_export_source", rootLayer.refId)
        assertEquals(1080, source.raw.int("w"))
        assertEquals(1080, source.raw.int("h"))
        assertEquals(60.0, source.raw.double("ip")!!, 0.000001)
        assertEquals(243.0, source.raw.double("op")!!, 0.000001)
        assertEquals(originalLayerCount, source.layers.size)
        assertEquals(1080.0, doc.width.toDouble(), 0.000001, "export must not mutate the editable source project")
        assertEquals(3.05, doc.durationSeconds, 0.000001)
    }

    @Test fun telegramExportWrapsTheUploaded1080By1080OverThreeSecondSample() {
        val doc = Creator.blankDocument("uploaded output.tgs")
        EditorSession(doc).addRect(540.0, 540.0, 120.0, 120.0)
        doc.root.putDouble("w", 1080.0)
        doc.root.putDouble("h", 1080.0)
        doc.root.putDouble("op", 182.0)

        val (clean, _) = TgsPrepare.telegramExport(doc)
        val wrapper = clean.layers.single()
        val source = clean.precomps.single()

        assertEquals(512, clean.width)
        assertEquals(512, clean.height)
        assertEquals(0.0, clean.inPoint, 0.000001)
        assertEquals(180.0, clean.outPoint, 0.000001)
        assertEquals(3.0, clean.durationSeconds, 0.000001)
        assertEquals(ir.sina.tgsstudio.document.LayerType.PRECOMP, wrapper.type)
        assertEquals(182.0, source.raw.double("op")!!, 0.000001)
        assertEquals(1080, source.raw.int("w"))
        assertEquals(1080, source.raw.int("h"))
        assertEquals(3.033333, doc.durationSeconds, 0.00001)
    }

    @Test fun telegramExportKeepsArtworkThatAlreadyTouchesTheCanvasInsideItsOriginalCoordinates() {
        val doc = Creator.blankDocument("edge-safe source")
        EditorSession(doc).addRect(50.0, 50.0, 100.0, 100.0)
        val before = SceneBoundsScanner.scan(doc)
        assertNotNull(before)
        assertTrue(before!!.inside(512.0, 512.0))
        assertEquals(0.0, before.left, 0.000001)
        assertEquals(0.0, before.top, 0.000001)

        val (clean, _) = TgsPrepare.telegramExport(doc)
        val after = SceneBoundsScanner.scan(clean)

        assertTrue(clean.precomps.isEmpty(), "Already-valid 512×512 artwork must not be wrapped or translated")
        assertEquals(ir.sina.tgsstudio.document.LayerType.SHAPE, clean.layers.single().type)
        assertNotNull(after)
        assertEquals(before.left, after!!.left, 0.000001)
        assertEquals(before.top, after.top, 0.000001)
        assertEquals(before.right, after.right, 0.000001)
        assertEquals(before.bottom, after.bottom, 0.000001)
    }

    @Test fun telegramExportBoundsTrackMattedArtworkByItsVisibleMatte() {
        val matte = layerJson(1, "matte", ks(pos = "[256,256,0]"), groupJson(rectJson(100, 100), fillJson, trJson), ""","td":1""")
        val target = layerJson(2, "target", ks(pos = "[256,256,0]"), groupJson(rectJson(700, 700), fillJson, trJson), ""","tt":1""")
        val doc = docOf("[$matte,$target]")

        val bounds = assertNotNull(SceneBoundsScanner.scan(doc))
        assertEquals(206.0, bounds.left, 0.000001)
        assertEquals(206.0, bounds.top, 0.000001)
        assertEquals(306.0, bounds.right, 0.000001)
        assertEquals(306.0, bounds.bottom, 0.000001)

        val (clean, _) = TgsPrepare.telegramExport(doc)
        assertTrue(clean.precomps.isEmpty(), "Geometry hidden by its matte must not trigger an unnecessary export wrapper")
        assertEquals(256.0, SceneBuilder(clean).build(0.0).layers.single().matrix.e, 0.000001)
        assertEquals(256.0, SceneBuilder(clean).build(0.0).layers.single().matrix.f, 0.000001)
    }

    @Test fun telegramExportClipsLayerRangesToEachParentCompositionAndKeepsBoundaryKeyframes() {
        val doc = Creator.blankDocument("nested timing")
        doc.root.putDouble("ip", 10.0)
        doc.root.putDouble("op", 100.0)

        fun layer(index: Int, from: Double, to: Double) = JsonObj().also {
            it.putInt("ind", index)
            it.putInt("ty", 3)
            it.putString("nm", "Layer $index")
            it.putDouble("ip", from)
            it.putDouble("op", to)
        }

        val rootLayer = layer(1, -20.0, 140.0)
        val opacity = JsonObj().also {
            it.putInt("a", 1)
            it["k"] = JsonArr(mutableListOf<JsonValue>(
                JsonObj().also { frame ->
                    frame.putDouble("t", 0.0)
                    frame["s"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.0)))
                    frame["i"] = JsonObj().also { curve ->
                        curve["x"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.833)))
                        curve["y"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.833)))
                    }
                    frame["o"] = JsonObj().also { curve ->
                        curve["x"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.167)))
                        curve["y"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.167)))
                    }
                },
                JsonObj().also { frame ->
                    frame.putDouble("t", 100.0)
                    frame["s"] = JsonArr(mutableListOf<JsonValue>(JsonNum(100.0)))
                },
            ))
        }
        rootLayer["ks"] = JsonObj().also { it["o"] = opacity }
        val beforeKeyframes = opacity["k"]!!.deepCopy()
        doc.root["layers"] = JsonArr(mutableListOf<JsonValue>(
            rootLayer,
            layer(2, -40.0, 0.0),
            layer(3, 120.0, 150.0),
        ))

        val asset = JsonObj().also {
            it.putString("id", "nested")
            it.putDouble("ip", 20.0)
            it.putDouble("op", 80.0)
            it["layers"] = JsonArr(mutableListOf<JsonValue>(
                layer(1, -10.0, 120.0),
                layer(2, -30.0, 0.0),
                layer(3, 90.0, 110.0),
            ))
        }
        doc.root["assets"] = JsonArr(mutableListOf<JsonValue>(asset))

        val (clean, _) = TgsPrepare.telegramExport(doc)
        val rootLayers = clean.root.arr("layers")!!.items.map { it as JsonObj }
        val nestedLayers = clean.precomps.single().raw.arr("layers")!!.items.map { it as JsonObj }

        assertEquals(10.0, rootLayers[0].double("ip"))
        assertEquals(100.0, rootLayers[0].double("op"))
        assertEquals(10.0, rootLayers[1].double("ip"))
        assertEquals(10.0, rootLayers[1].double("op"))
        assertEquals(100.0, rootLayers[2].double("ip"))
        assertEquals(100.0, rootLayers[2].double("op"))

        assertEquals(20.0, nestedLayers[0].double("ip"))
        assertEquals(80.0, nestedLayers[0].double("op"))
        assertEquals(20.0, nestedLayers[1].double("ip"))
        assertEquals(20.0, nestedLayers[1].double("op"))
        assertEquals(80.0, nestedLayers[2].double("ip"))
        assertEquals(80.0, nestedLayers[2].double("op"))

        val retainedOpacity = rootLayers[0].obj("ks")!!.obj("o")!!
        assertEquals(beforeKeyframes, retainedOpacity["k"], "Clipping must not discard the keyframe at the cut boundary")
        assertEquals(listOf(0.0, 100.0), PropWrite.keyframesOf(retainedOpacity)!!.map { it.double("t") })
        val originalLayer = doc.root.arr("layers")!!.items.first() as JsonObj
        assertEquals(-20.0, originalLayer.double("ip"))
        assertEquals(140.0, originalLayer.double("op"))
    }

    @Test fun telegramExportFitsAnimatedGeometryAndStrokeExtentsInsideTheCanvas() {
        val doc = Creator.blankDocument("animated off-canvas source")
        EditorSession(doc).addRect(256.0, 256.0, 100.0, 100.0)
        val layer = doc.layers.single()
        layer.raw.obj("ks")!!["p"] = JsonObj(linkedMapOf(
            "a" to JsonNum(1),
            "k" to JsonArr(mutableListOf<JsonValue>(
                JsonObj(linkedMapOf(
                    "t" to JsonNum(0),
                    "s" to JsonArr(mutableListOf<JsonValue>(JsonNum(256), JsonNum(256), JsonNum(0))),
                    "e" to JsonArr(mutableListOf<JsonValue>(JsonNum(560), JsonNum(256), JsonNum(0))),
                )),
                JsonObj(linkedMapOf(
                    "t" to JsonNum(179),
                    "s" to JsonArr(mutableListOf<JsonValue>(JsonNum(560), JsonNum(256), JsonNum(0))),
                )),
            )),
        ))
        val original = doc.root.deepCopy()

        val (clean, _) = TgsPrepare.telegramExport(doc)
        val wrapper = clean.layers.single()
        assertEquals(ir.sina.tgsstudio.document.LayerType.PRECOMP, wrapper.type)
        assertEquals("tgs_export_source", wrapper.refId)
        val bounds = SceneBoundsScanner.scan(clean)
        assertNotNull(bounds, "The normalized source must still contain drawable geometry")
        assertTrue(
            bounds!!.inside(512.0, 512.0, 7.9),
            "The whole animated geometry and stroke envelope must fit inside Telegram's 512×512 canvas",
        )
        assertEquals(original, doc.root, "Export must not mutate the open source project")
    }

    @Test fun telegramExportPreservesVisualPrecisionWhileCompactingMetadata() {
        val doc = Creator.blankDocument("precision")
        doc.root.putDouble("precisionProbe", 1.234567)
        doc.root.putDouble("fr", 60.123456)
        val visualValues = JsonObj()
        visualValues["p"] = JsonObj().also { it["k"] = JsonArr(mutableListOf<JsonValue>(JsonNum(123.456789))) }
        visualValues["c"] = JsonObj().also { it["k"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.123456))) }
        visualValues["g"] = JsonObj().also { it["k"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.654321))) }
        visualValues["o"] = JsonObj().also { it["k"] = JsonNum(98.765432) }
        doc.root["visualValues"] = visualValues
        val (clean, _) = TgsPrepare.telegramExport(doc)
        val visual = clean.root.obj("visualValues")!!

        assertEquals(1.235, clean.root.double("precisionProbe")!!, 0.000001)
        assertEquals(1.234567, doc.root.double("precisionProbe")!!, 0.000001)
        assertEquals(60.123456, clean.root.double("fr")!!, 0.000001, "Frame rate must remain exact")
        assertEquals(123.456789, (visual.obj("p")!!.arr("k")!!.items.single() as JsonNum).value.toDouble(), 0.000001)
        assertEquals(0.123456, (visual.obj("c")!!.arr("k")!!.items.single() as JsonNum).value.toDouble(), 0.000001)
        assertEquals(0.654321, (visual.obj("g")!!.arr("k")!!.items.single() as JsonNum).value.toDouble(), 0.000001)
        assertEquals(98.765432, visual.obj("o")!!.double("k")!!, 0.000001)
    }

    @Test fun telegramExportDropsPrivateXmlSnapshotsWithoutMutatingTheProject() {
        val doc = Creator.blankDocument("metadata")
        EditorSession(doc).addRect(256.0, 256.0, 80.0, 80.0)
        val layer = doc.root.arr("layers")!!.items.first() as JsonObj
        layer.putString("_amXml", "<shape>".repeat(1000))
        layer.putString("_amSnapshot", "{\"cached\":true}")
        doc.root.putString("_amXmlRootAttrs", "cached root metadata")
        val original = doc.root.deepCopy()

        val (clean, _) = TgsPrepare.telegramExport(doc)
        val cleanLayer = clean.root.arr("layers")!!.items.first() as JsonObj

        assertEquals(original, doc.root, "TGS preparation must not mutate the editable project")
        assertNull(cleanLayer["_amXml"])
        assertNull(cleanLayer["_amSnapshot"])
        assertNull(clean.root["_amXmlRootAttrs"])
    }

    @Test fun telegramExportRemovesRedundantLinearPathMorphSamples() {
        val path = """{"ty":"sh","nm":"Path","ks":{"a":1,"k":[
            {"t":0,"s":[{"c":false,"v":[[0,0],[10,0]],"i":[[0,0],[0,0]],"o":[[0,0],[0,0]]}]},
            {"t":30,"s":[{"c":false,"v":[[5,0],[15,0]],"i":[[0,0],[0,0]],"o":[[0,0],[0,0]]}]},
            {"t":60,"s":[{"c":false,"v":[[10,0],[20,0]],"i":[[0,0],[0,0]],"o":[[0,0],[0,0]]}]}
        ]}}"""
        val doc = docOf("[${layerJson(1, "L", ks(), groupJson(path, fillJson, trJson))}]")
        val (clean, _) = TgsPrepare.telegramExport(doc)

        fun findPath(value: JsonValue): JsonObj? = when (value) {
            is JsonObj -> if (value.string("ty") == "sh") value else value.fields.values.firstNotNullOfOrNull(::findPath)
            is JsonArr -> value.items.firstNotNullOfOrNull(::findPath)
            else -> null
        }
        val property = findPath(clean.root)?.obj("ks") ?: error("Path shape missing")
        assertEquals(2, PropWrite.keyframesOf(property)?.size)
        assertEquals(3, findPath(doc.root)?.obj("ks")?.let { PropWrite.keyframesOf(it)?.size }, "the open project must keep every original keyframe")
    }
}
}bm_rt;\\n${'
        val bad = docOf("""[{"ind":1,"ty":3,"nm":"n","ks":{"o":${p("100")},"r":${p("0")},"p":{"a":1,"k":[{"t":0,"s":[0,0,0]},{"t":60,"s":[100,0,0]}]},"a":${p("[0,0,0]")},"s":${p("[100,100,100]")}},"ip":0,"op":180}]""")
        assertEquals(1, TgsPrepare.repaired(bad).second.keyframeListsRepaired)
        val s = EditorSession(Creator.blankDocument("t")); s.addRect(256.0, 256.0, 50.0, 50.0)
        assertFalse(TgsPrepare.repaired(s.doc).second.any)
    }

    @Test fun telegramExportWrapsOversizedAndLongRootScenesInACompliantPrecomp() {
        val doc = Creator.blankDocument("oversized source")
        EditorSession(doc).addRect(540.0, 540.0, 120.0, 120.0)
        doc.root.putDouble("w", 1080.0)
        doc.root.putDouble("h", 1080.0)
        doc.root.putDouble("ip", 60.0)
        doc.root.putDouble("op", 243.0)
        val originalLayerCount = doc.layers.size

        val (clean, _) = TgsPrepare.telegramExport(doc)
        val rootLayer = clean.layers.single()
        val source = clean.precomps.single()

        assertEquals(512, clean.width)
        assertEquals(512, clean.height)
        assertEquals(60.0, clean.inPoint, 0.000001)
        assertEquals(240.0, clean.outPoint, 0.000001)
        assertEquals(3.0, clean.durationSeconds, 0.000001)
        assertEquals(60.0, rootLayer.inPoint, 0.000001)
        assertEquals(240.0, rootLayer.outPoint, 0.000001)
        assertEquals(0.0, rootLayer.startTime, 0.000001)
        assertEquals(ir.sina.tgsstudio.document.LayerType.PRECOMP, rootLayer.type)
        assertEquals("tgs_export_source", rootLayer.refId)
        assertEquals(1080, source.raw.int("w"))
        assertEquals(1080, source.raw.int("h"))
        assertEquals(60.0, source.raw.double("ip")!!, 0.000001)
        assertEquals(243.0, source.raw.double("op")!!, 0.000001)
        assertEquals(originalLayerCount, source.layers.size)
        assertEquals(1080.0, doc.width.toDouble(), 0.000001, "export must not mutate the editable source project")
        assertEquals(3.05, doc.durationSeconds, 0.000001)
    }

    @Test fun telegramExportWrapsTheUploaded1080By1080OverThreeSecondSample() {
        val doc = Creator.blankDocument("uploaded output.tgs")
        EditorSession(doc).addRect(540.0, 540.0, 120.0, 120.0)
        doc.root.putDouble("w", 1080.0)
        doc.root.putDouble("h", 1080.0)
        doc.root.putDouble("op", 182.0)

        val (clean, _) = TgsPrepare.telegramExport(doc)
        val wrapper = clean.layers.single()
        val source = clean.precomps.single()

        assertEquals(512, clean.width)
        assertEquals(512, clean.height)
        assertEquals(0.0, clean.inPoint, 0.000001)
        assertEquals(180.0, clean.outPoint, 0.000001)
        assertEquals(3.0, clean.durationSeconds, 0.000001)
        assertEquals(ir.sina.tgsstudio.document.LayerType.PRECOMP, wrapper.type)
        assertEquals(182.0, source.raw.double("op")!!, 0.000001)
        assertEquals(1080, source.raw.int("w"))
        assertEquals(1080, source.raw.int("h"))
        assertEquals(3.033333, doc.durationSeconds, 0.00001)
    }

    @Test fun telegramExportKeepsArtworkThatAlreadyTouchesTheCanvasInsideItsOriginalCoordinates() {
        val doc = Creator.blankDocument("edge-safe source")
        EditorSession(doc).addRect(50.0, 50.0, 100.0, 100.0)
        val before = SceneBoundsScanner.scan(doc)
        assertNotNull(before)
        assertTrue(before!!.inside(512.0, 512.0))
        assertEquals(0.0, before.left, 0.000001)
        assertEquals(0.0, before.top, 0.000001)

        val (clean, _) = TgsPrepare.telegramExport(doc)
        val after = SceneBoundsScanner.scan(clean)

        assertTrue(clean.precomps.isEmpty(), "Already-valid 512×512 artwork must not be wrapped or translated")
        assertEquals(ir.sina.tgsstudio.document.LayerType.SHAPE, clean.layers.single().type)
        assertNotNull(after)
        assertEquals(before.left, after!!.left, 0.000001)
        assertEquals(before.top, after.top, 0.000001)
        assertEquals(before.right, after.right, 0.000001)
        assertEquals(before.bottom, after.bottom, 0.000001)
    }

    @Test fun telegramExportBoundsTrackMattedArtworkByItsVisibleMatte() {
        val matte = layerJson(1, "matte", ks(pos = "[256,256,0]"), groupJson(rectJson(100, 100), fillJson, trJson), ""","td":1""")
        val target = layerJson(2, "target", ks(pos = "[256,256,0]"), groupJson(rectJson(700, 700), fillJson, trJson), ""","tt":1""")
        val doc = docOf("[$matte,$target]")

        val bounds = assertNotNull(SceneBoundsScanner.scan(doc))
        assertEquals(206.0, bounds.left, 0.000001)
        assertEquals(206.0, bounds.top, 0.000001)
        assertEquals(306.0, bounds.right, 0.000001)
        assertEquals(306.0, bounds.bottom, 0.000001)

        val (clean, _) = TgsPrepare.telegramExport(doc)
        assertTrue(clean.precomps.isEmpty(), "Geometry hidden by its matte must not trigger an unnecessary export wrapper")
        assertEquals(256.0, SceneBuilder(clean).build(0.0).layers.single().matrix.e, 0.000001)
        assertEquals(256.0, SceneBuilder(clean).build(0.0).layers.single().matrix.f, 0.000001)
    }

    @Test fun telegramExportClipsLayerRangesToEachParentCompositionAndKeepsBoundaryKeyframes() {
        val doc = Creator.blankDocument("nested timing")
        doc.root.putDouble("ip", 10.0)
        doc.root.putDouble("op", 100.0)

        fun layer(index: Int, from: Double, to: Double) = JsonObj().also {
            it.putInt("ind", index)
            it.putInt("ty", 3)
            it.putString("nm", "Layer $index")
            it.putDouble("ip", from)
            it.putDouble("op", to)
        }

        val rootLayer = layer(1, -20.0, 140.0)
        val opacity = JsonObj().also {
            it.putInt("a", 1)
            it["k"] = JsonArr(mutableListOf<JsonValue>(
                JsonObj().also { frame ->
                    frame.putDouble("t", 0.0)
                    frame["s"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.0)))
                    frame["i"] = JsonObj().also { curve ->
                        curve["x"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.833)))
                        curve["y"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.833)))
                    }
                    frame["o"] = JsonObj().also { curve ->
                        curve["x"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.167)))
                        curve["y"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.167)))
                    }
                },
                JsonObj().also { frame ->
                    frame.putDouble("t", 100.0)
                    frame["s"] = JsonArr(mutableListOf<JsonValue>(JsonNum(100.0)))
                },
            ))
        }
        rootLayer["ks"] = JsonObj().also { it["o"] = opacity }
        val beforeKeyframes = opacity["k"]!!.deepCopy()
        doc.root["layers"] = JsonArr(mutableListOf<JsonValue>(
            rootLayer,
            layer(2, -40.0, 0.0),
            layer(3, 120.0, 150.0),
        ))

        val asset = JsonObj().also {
            it.putString("id", "nested")
            it.putDouble("ip", 20.0)
            it.putDouble("op", 80.0)
            it["layers"] = JsonArr(mutableListOf<JsonValue>(
                layer(1, -10.0, 120.0),
                layer(2, -30.0, 0.0),
                layer(3, 90.0, 110.0),
            ))
        }
        doc.root["assets"] = JsonArr(mutableListOf<JsonValue>(asset))

        val (clean, _) = TgsPrepare.telegramExport(doc)
        val rootLayers = clean.root.arr("layers")!!.items.map { it as JsonObj }
        val nestedLayers = clean.precomps.single().raw.arr("layers")!!.items.map { it as JsonObj }

        assertEquals(10.0, rootLayers[0].double("ip"))
        assertEquals(100.0, rootLayers[0].double("op"))
        assertEquals(10.0, rootLayers[1].double("ip"))
        assertEquals(10.0, rootLayers[1].double("op"))
        assertEquals(100.0, rootLayers[2].double("ip"))
        assertEquals(100.0, rootLayers[2].double("op"))

        assertEquals(20.0, nestedLayers[0].double("ip"))
        assertEquals(80.0, nestedLayers[0].double("op"))
        assertEquals(20.0, nestedLayers[1].double("ip"))
        assertEquals(20.0, nestedLayers[1].double("op"))
        assertEquals(80.0, nestedLayers[2].double("ip"))
        assertEquals(80.0, nestedLayers[2].double("op"))

        val retainedOpacity = rootLayers[0].obj("ks")!!.obj("o")!!
        assertEquals(beforeKeyframes, retainedOpacity["k"], "Clipping must not discard the keyframe at the cut boundary")
        assertEquals(listOf(0.0, 100.0), PropWrite.keyframesOf(retainedOpacity)!!.map { it.double("t") })
        val originalLayer = doc.root.arr("layers")!!.items.first() as JsonObj
        assertEquals(-20.0, originalLayer.double("ip"))
        assertEquals(140.0, originalLayer.double("op"))
    }

    @Test fun telegramExportFitsAnimatedGeometryAndStrokeExtentsInsideTheCanvas() {
        val doc = Creator.blankDocument("animated off-canvas source")
        EditorSession(doc).addRect(256.0, 256.0, 100.0, 100.0)
        val layer = doc.layers.single()
        layer.raw.obj("ks")!!["p"] = JsonObj(linkedMapOf(
            "a" to JsonNum(1),
            "k" to JsonArr(mutableListOf<JsonValue>(
                JsonObj(linkedMapOf(
                    "t" to JsonNum(0),
                    "s" to JsonArr(mutableListOf<JsonValue>(JsonNum(256), JsonNum(256), JsonNum(0))),
                    "e" to JsonArr(mutableListOf<JsonValue>(JsonNum(560), JsonNum(256), JsonNum(0))),
                )),
                JsonObj(linkedMapOf(
                    "t" to JsonNum(179),
                    "s" to JsonArr(mutableListOf<JsonValue>(JsonNum(560), JsonNum(256), JsonNum(0))),
                )),
            )),
        ))
        val original = doc.root.deepCopy()

        val (clean, _) = TgsPrepare.telegramExport(doc)
        val wrapper = clean.layers.single()
        assertEquals(ir.sina.tgsstudio.document.LayerType.PRECOMP, wrapper.type)
        assertEquals("tgs_export_source", wrapper.refId)
        val bounds = SceneBoundsScanner.scan(clean)
        assertNotNull(bounds, "The normalized source must still contain drawable geometry")
        assertTrue(
            bounds!!.inside(512.0, 512.0, 7.9),
            "The whole animated geometry and stroke envelope must fit inside Telegram's 512×512 canvas",
        )
        assertEquals(original, doc.root, "Export must not mutate the open source project")
    }

    @Test fun telegramExportPreservesVisualPrecisionWhileCompactingMetadata() {
        val doc = Creator.blankDocument("precision")
        doc.root.putDouble("precisionProbe", 1.234567)
        doc.root.putDouble("fr", 60.123456)
        val visualValues = JsonObj()
        visualValues["p"] = JsonObj().also { it["k"] = JsonArr(mutableListOf<JsonValue>(JsonNum(123.456789))) }
        visualValues["c"] = JsonObj().also { it["k"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.123456))) }
        visualValues["g"] = JsonObj().also { it["k"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.654321))) }
        visualValues["o"] = JsonObj().also { it["k"] = JsonNum(98.765432) }
        doc.root["visualValues"] = visualValues
        val (clean, _) = TgsPrepare.telegramExport(doc)
        val visual = clean.root.obj("visualValues")!!

        assertEquals(1.235, clean.root.double("precisionProbe")!!, 0.000001)
        assertEquals(1.234567, doc.root.double("precisionProbe")!!, 0.000001)
        assertEquals(60.123456, clean.root.double("fr")!!, 0.000001, "Frame rate must remain exact")
        assertEquals(123.456789, (visual.obj("p")!!.arr("k")!!.items.single() as JsonNum).value.toDouble(), 0.000001)
        assertEquals(0.123456, (visual.obj("c")!!.arr("k")!!.items.single() as JsonNum).value.toDouble(), 0.000001)
        assertEquals(0.654321, (visual.obj("g")!!.arr("k")!!.items.single() as JsonNum).value.toDouble(), 0.000001)
        assertEquals(98.765432, visual.obj("o")!!.double("k")!!, 0.000001)
    }

    @Test fun telegramExportDropsPrivateXmlSnapshotsWithoutMutatingTheProject() {
        val doc = Creator.blankDocument("metadata")
        EditorSession(doc).addRect(256.0, 256.0, 80.0, 80.0)
        val layer = doc.root.arr("layers")!!.items.first() as JsonObj
        layer.putString("_amXml", "<shape>".repeat(1000))
        layer.putString("_amSnapshot", "{\"cached\":true}")
        doc.root.putString("_amXmlRootAttrs", "cached root metadata")
        val original = doc.root.deepCopy()

        val (clean, _) = TgsPrepare.telegramExport(doc)
        val cleanLayer = clean.root.arr("layers")!!.items.first() as JsonObj

        assertEquals(original, doc.root, "TGS preparation must not mutate the editable project")
        assertNull(cleanLayer["_amXml"])
        assertNull(cleanLayer["_amSnapshot"])
        assertNull(clean.root["_amXmlRootAttrs"])
    }

    @Test fun telegramExportRemovesRedundantLinearPathMorphSamples() {
        val path = """{"ty":"sh","nm":"Path","ks":{"a":1,"k":[
            {"t":0,"s":[{"c":false,"v":[[0,0],[10,0]],"i":[[0,0],[0,0]],"o":[[0,0],[0,0]]}]},
            {"t":30,"s":[{"c":false,"v":[[5,0],[15,0]],"i":[[0,0],[0,0]],"o":[[0,0],[0,0]]}]},
            {"t":60,"s":[{"c":false,"v":[[10,0],[20,0]],"i":[[0,0],[0,0]],"o":[[0,0],[0,0]]}]}
        ]}}"""
        val doc = docOf("[${layerJson(1, "L", ks(), groupJson(path, fillJson, trJson))}]")
        val (clean, _) = TgsPrepare.telegramExport(doc)

        fun findPath(value: JsonValue): JsonObj? = when (value) {
            is JsonObj -> if (value.string("ty") == "sh") value else value.fields.values.firstNotNullOfOrNull(::findPath)
            is JsonArr -> value.items.firstNotNullOfOrNull(::findPath)
            else -> null
        }
        val property = findPath(clean.root)?.obj("ks") ?: error("Path shape missing")
        assertEquals(2, PropWrite.keyframesOf(property)?.size)
        assertEquals(3, findPath(doc.root)?.obj("ks")?.let { PropWrite.keyframesOf(it)?.size }, "the open project must keep every original keyframe")
    }
}
}bm_rt = transform.scale;"}"""
        val transform = """{"o":${p("100")},"r":${p("0")},"p":${p("[256,256,0]")},"a":${p("[0,0,0]")},"s":$identity}"""
        val source = docOf("[${layerJson(1, "Expression", transform, groupJson(rectJson(), fillJson, trJson))}]")
        val (clean, _) = TgsPrepare.telegramExport(source)
        assertEquals(null, clean.layers.single().raw.obj("ks")?.obj("s")?.string("x"))

        val otherExpression = identity.replace("transform.scale", "transform.scale * 2")
        val otherTransform = transform.replace(identity, otherExpression)
        val otherSource = docOf("[${layerJson(1, "Other expression", otherTransform, groupJson(rectJson(), fillJson, trJson))}]")
        val (otherClean, _) = TgsPrepare.telegramExport(otherSource)
        assertEquals(otherExpression.substringAfter("\\"x\\":\\"").substringBefore("\\"}"), otherClean.layers.single().raw.obj("ks")?.obj("s")?.string("x"))
    }

    @Test fun keyframeRepairIsReportedAndLeavesValidFilesUntouched() {
        val bad = docOf("""[{"ind":1,"ty":3,"nm":"n","ks":{"o":${p("100")},"r":${p("0")},"p":{"a":1,"k":[{"t":0,"s":[0,0,0]},{"t":60,"s":[100,0,0]}]},"a":${p("[0,0,0]")},"s":${p("[100,100,100]")}},"ip":0,"op":180}]""")
        assertEquals(1, TgsPrepare.repaired(bad).second.keyframeListsRepaired)
        val s = EditorSession(Creator.blankDocument("t")); s.addRect(256.0, 256.0, 50.0, 50.0)
        assertFalse(TgsPrepare.repaired(s.doc).second.any)
    }

    @Test fun telegramExportWrapsOversizedAndLongRootScenesInACompliantPrecomp() {
        val doc = Creator.blankDocument("oversized source")
        EditorSession(doc).addRect(540.0, 540.0, 120.0, 120.0)
        doc.root.putDouble("w", 1080.0)
        doc.root.putDouble("h", 1080.0)
        doc.root.putDouble("ip", 60.0)
        doc.root.putDouble("op", 243.0)
        val originalLayerCount = doc.layers.size

        val (clean, _) = TgsPrepare.telegramExport(doc)
        val rootLayer = clean.layers.single()
        val source = clean.precomps.single()

        assertEquals(512, clean.width)
        assertEquals(512, clean.height)
        assertEquals(60.0, clean.inPoint, 0.000001)
        assertEquals(240.0, clean.outPoint, 0.000001)
        assertEquals(3.0, clean.durationSeconds, 0.000001)
        assertEquals(60.0, rootLayer.inPoint, 0.000001)
        assertEquals(240.0, rootLayer.outPoint, 0.000001)
        assertEquals(0.0, rootLayer.startTime, 0.000001)
        assertEquals(ir.sina.tgsstudio.document.LayerType.PRECOMP, rootLayer.type)
        assertEquals("tgs_export_source", rootLayer.refId)
        assertEquals(1080, source.raw.int("w"))
        assertEquals(1080, source.raw.int("h"))
        assertEquals(60.0, source.raw.double("ip")!!, 0.000001)
        assertEquals(243.0, source.raw.double("op")!!, 0.000001)
        assertEquals(originalLayerCount, source.layers.size)
        assertEquals(1080.0, doc.width.toDouble(), 0.000001, "export must not mutate the editable source project")
        assertEquals(3.05, doc.durationSeconds, 0.000001)
    }

    @Test fun telegramExportWrapsTheUploaded1080By1080OverThreeSecondSample() {
        val doc = Creator.blankDocument("uploaded output.tgs")
        EditorSession(doc).addRect(540.0, 540.0, 120.0, 120.0)
        doc.root.putDouble("w", 1080.0)
        doc.root.putDouble("h", 1080.0)
        doc.root.putDouble("op", 182.0)

        val (clean, _) = TgsPrepare.telegramExport(doc)
        val wrapper = clean.layers.single()
        val source = clean.precomps.single()

        assertEquals(512, clean.width)
        assertEquals(512, clean.height)
        assertEquals(0.0, clean.inPoint, 0.000001)
        assertEquals(180.0, clean.outPoint, 0.000001)
        assertEquals(3.0, clean.durationSeconds, 0.000001)
        assertEquals(ir.sina.tgsstudio.document.LayerType.PRECOMP, wrapper.type)
        assertEquals(182.0, source.raw.double("op")!!, 0.000001)
        assertEquals(1080, source.raw.int("w"))
        assertEquals(1080, source.raw.int("h"))
        assertEquals(3.033333, doc.durationSeconds, 0.00001)
    }

    @Test fun telegramExportKeepsArtworkThatAlreadyTouchesTheCanvasInsideItsOriginalCoordinates() {
        val doc = Creator.blankDocument("edge-safe source")
        EditorSession(doc).addRect(50.0, 50.0, 100.0, 100.0)
        val before = SceneBoundsScanner.scan(doc)
        assertNotNull(before)
        assertTrue(before!!.inside(512.0, 512.0))
        assertEquals(0.0, before.left, 0.000001)
        assertEquals(0.0, before.top, 0.000001)

        val (clean, _) = TgsPrepare.telegramExport(doc)
        val after = SceneBoundsScanner.scan(clean)

        assertTrue(clean.precomps.isEmpty(), "Already-valid 512×512 artwork must not be wrapped or translated")
        assertEquals(ir.sina.tgsstudio.document.LayerType.SHAPE, clean.layers.single().type)
        assertNotNull(after)
        assertEquals(before.left, after!!.left, 0.000001)
        assertEquals(before.top, after.top, 0.000001)
        assertEquals(before.right, after.right, 0.000001)
        assertEquals(before.bottom, after.bottom, 0.000001)
    }

    @Test fun telegramExportBoundsTrackMattedArtworkByItsVisibleMatte() {
        val matte = layerJson(1, "matte", ks(pos = "[256,256,0]"), groupJson(rectJson(100, 100), fillJson, trJson), ""","td":1""")
        val target = layerJson(2, "target", ks(pos = "[256,256,0]"), groupJson(rectJson(700, 700), fillJson, trJson), ""","tt":1""")
        val doc = docOf("[$matte,$target]")

        val bounds = assertNotNull(SceneBoundsScanner.scan(doc))
        assertEquals(206.0, bounds.left, 0.000001)
        assertEquals(206.0, bounds.top, 0.000001)
        assertEquals(306.0, bounds.right, 0.000001)
        assertEquals(306.0, bounds.bottom, 0.000001)

        val (clean, _) = TgsPrepare.telegramExport(doc)
        assertTrue(clean.precomps.isEmpty(), "Geometry hidden by its matte must not trigger an unnecessary export wrapper")
        assertEquals(256.0, SceneBuilder(clean).build(0.0).layers.single().matrix.e, 0.000001)
        assertEquals(256.0, SceneBuilder(clean).build(0.0).layers.single().matrix.f, 0.000001)
    }

    @Test fun telegramExportClipsLayerRangesToEachParentCompositionAndKeepsBoundaryKeyframes() {
        val doc = Creator.blankDocument("nested timing")
        doc.root.putDouble("ip", 10.0)
        doc.root.putDouble("op", 100.0)

        fun layer(index: Int, from: Double, to: Double) = JsonObj().also {
            it.putInt("ind", index)
            it.putInt("ty", 3)
            it.putString("nm", "Layer $index")
            it.putDouble("ip", from)
            it.putDouble("op", to)
        }

        val rootLayer = layer(1, -20.0, 140.0)
        val opacity = JsonObj().also {
            it.putInt("a", 1)
            it["k"] = JsonArr(mutableListOf<JsonValue>(
                JsonObj().also { frame ->
                    frame.putDouble("t", 0.0)
                    frame["s"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.0)))
                    frame["i"] = JsonObj().also { curve ->
                        curve["x"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.833)))
                        curve["y"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.833)))
                    }
                    frame["o"] = JsonObj().also { curve ->
                        curve["x"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.167)))
                        curve["y"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.167)))
                    }
                },
                JsonObj().also { frame ->
                    frame.putDouble("t", 100.0)
                    frame["s"] = JsonArr(mutableListOf<JsonValue>(JsonNum(100.0)))
                },
            ))
        }
        rootLayer["ks"] = JsonObj().also { it["o"] = opacity }
        val beforeKeyframes = opacity["k"]!!.deepCopy()
        doc.root["layers"] = JsonArr(mutableListOf<JsonValue>(
            rootLayer,
            layer(2, -40.0, 0.0),
            layer(3, 120.0, 150.0),
        ))

        val asset = JsonObj().also {
            it.putString("id", "nested")
            it.putDouble("ip", 20.0)
            it.putDouble("op", 80.0)
            it["layers"] = JsonArr(mutableListOf<JsonValue>(
                layer(1, -10.0, 120.0),
                layer(2, -30.0, 0.0),
                layer(3, 90.0, 110.0),
            ))
        }
        doc.root["assets"] = JsonArr(mutableListOf<JsonValue>(asset))

        val (clean, _) = TgsPrepare.telegramExport(doc)
        val rootLayers = clean.root.arr("layers")!!.items.map { it as JsonObj }
        val nestedLayers = clean.precomps.single().raw.arr("layers")!!.items.map { it as JsonObj }

        assertEquals(10.0, rootLayers[0].double("ip"))
        assertEquals(100.0, rootLayers[0].double("op"))
        assertEquals(10.0, rootLayers[1].double("ip"))
        assertEquals(10.0, rootLayers[1].double("op"))
        assertEquals(100.0, rootLayers[2].double("ip"))
        assertEquals(100.0, rootLayers[2].double("op"))

        assertEquals(20.0, nestedLayers[0].double("ip"))
        assertEquals(80.0, nestedLayers[0].double("op"))
        assertEquals(20.0, nestedLayers[1].double("ip"))
        assertEquals(20.0, nestedLayers[1].double("op"))
        assertEquals(80.0, nestedLayers[2].double("ip"))
        assertEquals(80.0, nestedLayers[2].double("op"))

        val retainedOpacity = rootLayers[0].obj("ks")!!.obj("o")!!
        assertEquals(beforeKeyframes, retainedOpacity["k"], "Clipping must not discard the keyframe at the cut boundary")
        assertEquals(listOf(0.0, 100.0), PropWrite.keyframesOf(retainedOpacity)!!.map { it.double("t") })
        val originalLayer = doc.root.arr("layers")!!.items.first() as JsonObj
        assertEquals(-20.0, originalLayer.double("ip"))
        assertEquals(140.0, originalLayer.double("op"))
    }

    @Test fun telegramExportFitsAnimatedGeometryAndStrokeExtentsInsideTheCanvas() {
        val doc = Creator.blankDocument("animated off-canvas source")
        EditorSession(doc).addRect(256.0, 256.0, 100.0, 100.0)
        val layer = doc.layers.single()
        layer.raw.obj("ks")!!["p"] = JsonObj(linkedMapOf(
            "a" to JsonNum(1),
            "k" to JsonArr(mutableListOf<JsonValue>(
                JsonObj(linkedMapOf(
                    "t" to JsonNum(0),
                    "s" to JsonArr(mutableListOf<JsonValue>(JsonNum(256), JsonNum(256), JsonNum(0))),
                    "e" to JsonArr(mutableListOf<JsonValue>(JsonNum(560), JsonNum(256), JsonNum(0))),
                )),
                JsonObj(linkedMapOf(
                    "t" to JsonNum(179),
                    "s" to JsonArr(mutableListOf<JsonValue>(JsonNum(560), JsonNum(256), JsonNum(0))),
                )),
            )),
        ))
        val original = doc.root.deepCopy()

        val (clean, _) = TgsPrepare.telegramExport(doc)
        val wrapper = clean.layers.single()
        assertEquals(ir.sina.tgsstudio.document.LayerType.PRECOMP, wrapper.type)
        assertEquals("tgs_export_source", wrapper.refId)
        val bounds = SceneBoundsScanner.scan(clean)
        assertNotNull(bounds, "The normalized source must still contain drawable geometry")
        assertTrue(
            bounds!!.inside(512.0, 512.0, 7.9),
            "The whole animated geometry and stroke envelope must fit inside Telegram's 512×512 canvas",
        )
        assertEquals(original, doc.root, "Export must not mutate the open source project")
    }

    @Test fun telegramExportPreservesVisualPrecisionWhileCompactingMetadata() {
        val doc = Creator.blankDocument("precision")
        doc.root.putDouble("precisionProbe", 1.234567)
        doc.root.putDouble("fr", 60.123456)
        val visualValues = JsonObj()
        visualValues["p"] = JsonObj().also { it["k"] = JsonArr(mutableListOf<JsonValue>(JsonNum(123.456789))) }
        visualValues["c"] = JsonObj().also { it["k"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.123456))) }
        visualValues["g"] = JsonObj().also { it["k"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0.654321))) }
        visualValues["o"] = JsonObj().also { it["k"] = JsonNum(98.765432) }
        doc.root["visualValues"] = visualValues
        val (clean, _) = TgsPrepare.telegramExport(doc)
        val visual = clean.root.obj("visualValues")!!

        assertEquals(1.235, clean.root.double("precisionProbe")!!, 0.000001)
        assertEquals(1.234567, doc.root.double("precisionProbe")!!, 0.000001)
        assertEquals(60.123456, clean.root.double("fr")!!, 0.000001, "Frame rate must remain exact")
        assertEquals(123.456789, (visual.obj("p")!!.arr("k")!!.items.single() as JsonNum).value.toDouble(), 0.000001)
        assertEquals(0.123456, (visual.obj("c")!!.arr("k")!!.items.single() as JsonNum).value.toDouble(), 0.000001)
        assertEquals(0.654321, (visual.obj("g")!!.arr("k")!!.items.single() as JsonNum).value.toDouble(), 0.000001)
        assertEquals(98.765432, visual.obj("o")!!.double("k")!!, 0.000001)
    }

    @Test fun telegramExportDropsPrivateXmlSnapshotsWithoutMutatingTheProject() {
        val doc = Creator.blankDocument("metadata")
        EditorSession(doc).addRect(256.0, 256.0, 80.0, 80.0)
        val layer = doc.root.arr("layers")!!.items.first() as JsonObj
        layer.putString("_amXml", "<shape>".repeat(1000))
        layer.putString("_amSnapshot", "{\"cached\":true}")
        doc.root.putString("_amXmlRootAttrs", "cached root metadata")
        val original = doc.root.deepCopy()

        val (clean, _) = TgsPrepare.telegramExport(doc)
        val cleanLayer = clean.root.arr("layers")!!.items.first() as JsonObj

        assertEquals(original, doc.root, "TGS preparation must not mutate the editable project")
        assertNull(cleanLayer["_amXml"])
        assertNull(cleanLayer["_amSnapshot"])
        assertNull(clean.root["_amXmlRootAttrs"])
    }

    @Test fun telegramExportRemovesRedundantLinearPathMorphSamples() {
        val path = """{"ty":"sh","nm":"Path","ks":{"a":1,"k":[
            {"t":0,"s":[{"c":false,"v":[[0,0],[10,0]],"i":[[0,0],[0,0]],"o":[[0,0],[0,0]]}]},
            {"t":30,"s":[{"c":false,"v":[[5,0],[15,0]],"i":[[0,0],[0,0]],"o":[[0,0],[0,0]]}]},
            {"t":60,"s":[{"c":false,"v":[[10,0],[20,0]],"i":[[0,0],[0,0]],"o":[[0,0],[0,0]]}]}
        ]}}"""
        val doc = docOf("[${layerJson(1, "L", ks(), groupJson(path, fillJson, trJson))}]")
        val (clean, _) = TgsPrepare.telegramExport(doc)

        fun findPath(value: JsonValue): JsonObj? = when (value) {
            is JsonObj -> if (value.string("ty") == "sh") value else value.fields.values.firstNotNullOfOrNull(::findPath)
            is JsonArr -> value.items.firstNotNullOfOrNull(::findPath)
            else -> null
        }
        val property = findPath(clean.root)?.obj("ks") ?: error("Path shape missing")
        assertEquals(2, PropWrite.keyframesOf(property)?.size)
        assertEquals(3, findPath(doc.root)?.obj("ks")?.let { PropWrite.keyframesOf(it)?.size }, "the open project must keep every original keyframe")
    }
}

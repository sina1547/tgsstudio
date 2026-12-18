package ir.sina.tgsstudio.export

import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonParser
import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.editor.Creator
import ir.sina.tgsstudio.editor.EditorSession
import ir.sina.tgsstudio.parser.TgsCodec
import kotlin.test.*

class ExportTest {
    private fun codes(d: LottieDocument, sev: Severity? = null, asExported: Boolean = true) = Validator.validate(d, asExported = asExported).filter { sev == null || it.severity == sev }.map { it.code }

    @Test fun aFreshProjectIsValid() {
        val s = EditorSession(Creator.blankDocument("x")); s.addRect(256.0, 256.0, 200.0, 200.0); s.addStar(256.0, 256.0, 80.0)
        assertEquals(emptyList(), Validator.validate(s.doc))
    }

    @Test fun newlyCreatedShapesExportAsValidTelegramTgs() {
        val session = EditorSession(Creator.blankDocument("created shapes"))
        session.addRect(180.0, 180.0, 120.0, 90.0)
        session.addEllipse(330.0, 330.0, 80.0, 80.0)

        val bytes = Exporter.tgs(session.doc)
        assertTrue(TgsCodec.isGzip(bytes), "TGS must be a gzip stream")
        val decoded = TgsCodec.read(bytes)
        assertNotNull(decoded.root.arr("comps"), "TGS must carry the standard comps collection")
        assertEquals(emptyList(), Validator.validate(decoded, asExported = false))
    }

    @Test fun oversizedAndLongSourceCompositionExportsThroughTelegramPrecompWrapper() {
        val doc = Creator.blankDocument("large source", width = 800, height = 800)
        doc.root.putInt("op", 240) // four seconds at 60 fps
        val decoded = TgsCodec.read(Exporter.tgs(doc))

        // Telegram-facing root must satisfy sticker limits.
        assertEquals(512, decoded.width)
        assertEquals(512, decoded.height)
        assertEquals(180.0, decoded.outPoint - decoded.inPoint)
        assertEquals(emptyList(), Validator.validate(decoded, asExported = false))

        // The original composition is retained as a nested precomp, not destructively resized or clipped.
        val source = assertNotNull(decoded.precomps.singleOrNull())
        assertEquals(800, source.raw.int("w"))
        assertEquals(800, source.raw.int("h"))
        assertEquals(240.0, (source.raw.double("op") ?: 0.0) - (source.raw.double("ip") ?: 0.0))
        assertEquals("tgs_export_source", decoded.layers.single().refId)
    }

    @Test
    fun rasterImagesRemainInLottieJsonButAreRejectedByTelegramTgsRules() {
        val doc = LottieDocument(JsonParser.parse(
            """{"v":"5.5.2","fr":60,"ip":0,"op":180,"w":512,"h":512,
              "assets":[{"id":"image_1","w":1,"h":1,"u":"","p":"data:image/png;base64,aGVsbG8=","e":1}],
              "layers":[{"ind":1,"ty":2,"nm":"Raster","refId":"image_1",
                "ks":{"o":{"a":0,"k":100},"r":{"a":0,"k":0},"p":{"a":0,"k":[256,256,0]},
                  "a":{"a":0,"k":[0,0,0]},"s":{"a":0,"k":[100,100,100]}},
                "ip":0,"op":180,"st":0,"sw":1,"sh":1}]}"""
        ) as JsonObj)

        val error = assertFailsWith<IllegalArgumentException> { Exporter.tgs(doc) }
        assertTrue(error.message.orEmpty().contains("prohibited"))

        val json = Exporter.lottieJson(doc)
        val roundTrip = TgsCodec.fromJson(json)
        assertEquals(
            "data:image/png;base64,aGVsbG8=",
            roundTrip.root.arr("assets")!!.items.filterIsInstance<JsonObj>().single().string("p"),
        )
    }

    @Test fun reportsTelegramLimits() {
        val d = Creator.blankDocument("x")
        d.root.putInt("w", 800); d.root.putInt("op", 400); d.root.putInt("fr", 24)
        val c = codes(d, Severity.ERROR, asExported = false)
        assertTrue("canvas_size" in c && "duration" in c && "frame_rate" in c, c.toString())
        d.root.putInt("fr", 60); d.root.putInt("op", 180); d.root.putInt("w", 512)
        assertEquals(emptyList(), codes(d, asExported = false))
    }

    @Test fun reportsOversizedFiles() {
        val d = Creator.blankDocument("x")
        val rnd = java.util.Random(7)
        repeat(2500) {
            val c = ir.sina.tgsstudio.renderer.Rgba(rnd.nextDouble(), rnd.nextDouble(), rnd.nextDouble(), 1.0)
            val g = Creator.group("g", Creator.rectItem(5 + rnd.nextDouble() * 40, 5 + rnd.nextDouble() * 40, rnd.nextDouble() * 5), Creator.fill(c))
            Creator.insertLayer(d, null, Creator.shapeLayer(d, d.root.arr("layers"), "r$it", rnd.nextDouble() * 512, rnd.nextDouble() * 512, g))
        }
        val issue = assertNotNull(Validator.validate(d).firstOrNull { it.code == "file_size" })
        assertEquals(Severity.ERROR, issue.severity)
        assertTrue(Exporter.tgsSize(d) > Validator.MAX_BYTES)
    }

    @Test fun structuralProblemsAndProhibitedFeatures() {
        val d = LottieDocument(JsonParser.parse("""{"fr":60,"ip":0,"op":60,"w":512,"h":512,"layers":[
            {"ind":1,"ty":3,"nm":"a","parent":2,"ks":{"o":{"a":0,"k":100},"p":{"a":1,"k":[{"t":10,"s":[0,0]},{"t":5,"s":[1,1]}]}},"ip":0,"op":60},
            {"ind":2,"ty":3,"nm":"b","parent":1,"ks":{},"ip":0,"op":60},
            {"ind":2,"ty":5,"nm":"t","ks":{"o":{"a":0,"k":50,"x":"wiggle(1,2)"}},"ip":0,"op":60}]}""") as JsonObj)
        val c = Validator.validate(d, asExported = false).map { it.code }
        for (code in listOf("parent_cycle", "duplicate_layer_index", "keyframes_unsorted", "prohibited")) assertTrue(code in c, "$code in $c")
        val feats = Validator.validate(d, asExported = false).filter { it.code == "prohibited" }.map { it.detail }
        assertTrue("expressions" in feats && "texts" in feats, feats.toString())
    }

    @Test fun exportsOnlyTheSelectedLayerInAllThreeFormats() {
        val session = EditorSession(Creator.blankDocument("layers"))
        session.addRect(120.0, 120.0, 80.0, 80.0)
        session.addEllipse(340.0, 340.0, 90.0, 90.0, ir.sina.tgsstudio.renderer.Rgba(0.0, 0.0, 1.0, 1.0))
        val selected = ir.sina.tgsstudio.document.LayerRef(null, 1)

        val json = Exporter.lottieJsonLayer(session.doc, selected)
        val jsonDoc = TgsCodec.fromJson(json)
        assertEquals(1, jsonDoc.layers.size)

        val tgsDoc = TgsCodec.read(Exporter.tgsLayer(session.doc, selected))
        assertEquals(1, tgsDoc.layers.size)
        assertEquals(emptyList(), Validator.validate(tgsDoc, asExported = false))

        val svg = Exporter.svgLayerFrame(session.doc, 0.0, selected)
        assertTrue(svg.startsWith("<svg"))
        assertEquals(1, Regex("<path ").findAll(svg).count())
        javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(org.xml.sax.InputSource(java.io.StringReader(svg)))
    }

    @Test fun selectedLayerExportKeepsParentTransformWithoutParentArtwork() {
        val session = EditorSession(Creator.blankDocument("parent"))
        session.addRect(240.0, 240.0, 120.0, 120.0)
        session.addEllipse(120.0, 120.0, 60.0, 60.0)
        val parentRef = ir.sina.tgsstudio.document.LayerRef(null, 1)
        val childRef = ir.sina.tgsstudio.document.LayerRef(null, 0)
        val parentIndex = session.index.layerRaw(parentRef)?.int("ind") ?: error("parent layer missing")
        session.edit("Link child to parent") {
            session.index.layerRaw(childRef)?.putInt("parent", parentIndex)
        }

        val exported = TgsCodec.fromJson(Exporter.lottieJsonLayer(session.doc, childRef))
        assertEquals(2, exported.layers.size)
        assertEquals(3, exported.layers[1].typeCode)
        assertTrue(exported.layers[1].shapes.isEmpty())
        assertEquals(4, exported.layers[0].typeCode)
    }

    @Test fun contentOutsideCanvasIsNotReportedAsTelegramRejection() {
        val s = EditorSession(Creator.blankDocument("x")); s.addRect(600.0, 256.0, 100.0, 100.0)
        assertFalse("outside_canvas" in codes(s.doc, Severity.WARNING))
    }

    @Test fun exportsOpenInTheParserAndAsSvg() {
        val s = EditorSession(Creator.blankDocument("x")); s.addEllipse(256.0, 256.0, 200.0, 100.0, ir.sina.tgsstudio.renderer.Rgba(1.0, 0.0, 0.0, 1.0))
        val tgs = Exporter.tgs(s.doc)
        assertTrue(TgsCodec.isGzip(tgs)); assertEquals(s.doc.root, TgsCodec.read(tgs).root)
        assertEquals(s.doc.root, TgsCodec.fromJson(Exporter.lottieJson(s.doc)).root)
        val svg = Exporter.svgFrame(s.doc, 0.0)
        assertTrue(svg.startsWith("<svg") && svg.contains("fill=\"#ff0000\"") && svg.contains("viewBox=\"0 0 512 512\""))
        javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(org.xml.sax.InputSource(java.io.StringReader(svg)))  // well-formed XML
    }
}

package ir.sina.tgsstudio

import ir.sina.tgsstudio.parser.TgsCodec
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.renderer.SceneBuilder
import ir.sina.tgsstudio.renderer.SceneBoundsScanner
import ir.sina.tgsstudio.renderer.PropEval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlightMotionXmlExporterTest {

    @Test
    fun preservesExcludeMergePathsAsCompoundEvenOddContours() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,
              "layers":[{
                "ty":4,"ind":1,"nm":"Compound glyph","ip":0,"op":60,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},
                  "s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[{"ty":"gr","it":[
                  {"ty":"sh","nm":"Outer","ks":{"a":0,"k":{"i":[[0,0],[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0],[0,0]],"v":[[-80,-80],[80,-80],[80,80],[-80,80]],"c":true}}},
                  {"ty":"sh","nm":"Counter","ks":{"a":0,"k":{"i":[[0,0],[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0],[0,0]],"v":[[-30,-30],[30,-30],[30,30],[-30,30]],"c":true}}},
                  {"ty":"mm","mm":5,"nm":"Exclude intersections"},
                  {"ty":"fl","c":{"a":0,"k":[1,0,0,1]}},
                  {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                ]}]
              }]
            }
        """.trimIndent()
        val xml = AlightMotionXmlExporter.export(TgsCodec.fromJson(json)).toString(Charsets.UTF_8)

        assertTrue("The secondary contour must be explicitly excluded in native XML",
            xml.contains("<contour d=") && xml.contains("exclude=\"true\""))

        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "compound glyph").document
        fun findEvenOdd(value: ir.sina.tgsstudio.document.json.JsonValue): JsonObj? = when (value) {
            is JsonObj -> if (value.string("ty") in setOf("fl", "gf") && value.int("r") == 2) value
                else value.fields.values.firstNotNullOfOrNull(::findEvenOdd)
            is ir.sina.tgsstudio.document.json.JsonArr -> value.items.firstNotNullOfOrNull(::findEvenOdd)
            else -> null
        }
        val fill = findEvenOdd(imported.root)
        assertTrue("Even-odd fill must survive XML re-import", fill != null)
        assertEquals(2, fill!!.int("r"))
        assertTrue("Exclude merge paths must render natively instead of forcing an unsupported fallback",
            SceneBuilder(imported).build(0.0).unsupported.none { it.contains("merge paths mode 5") })

        imported.layers.single().raw.putString("nm", "Edited compound glyph")
        val reexported = AlightMotionXmlExporter.export(imported).toString(Charsets.UTF_8)
        assertTrue("Even-odd contour semantics must survive a second XML export",
            reexported.contains("exclude=\"true\""))
    }

    @Test
    fun preservesTransformKeyframeEasingAndHoldSegmentsAcrossXmlRoundTrip() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,
              "layers":[{
                "ty":3,"ind":1,"nm":"Temporal fidelity","ip":0,"op":60,
                "ks":{
                  "a":{"a":0,"k":[0,0]},
                  "p":{"a":1,"k":[
                    {"t":0,"s":[10,20,0],"e":[110,120,0],"to":[40,0,0],"ti":[-20,0,0],"o":{"x":[0.25],"y":[0.1]},"i":{"x":[0.75],"y":[0.9]}},
                    {"t":60,"s":[110,120,0]}
                  ]},
                  "s":{"a":0,"k":[100,100]},
                  "r":{"a":0,"k":0},
                  "o":{"a":1,"k":[
                    {"t":0,"s":[0],"h":1},
                    {"t":30,"s":[100]},
                    {"t":60,"s":[100]}
                  ]}
                }
              }]
            }
        """.trimIndent()
        val xml = AlightMotionXmlExporter.export(TgsCodec.fromJson(json)).toString(Charsets.UTF_8)
        assertTrue(xml.contains("e=\"cubicBezier 0.250000 0.100000 0.750000 0.900000\""))
        assertTrue(xml.contains("e=\"hold\""))

        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "temporal").document
        val ks = imported.layers.single().raw.obj("ks")!!
        val positionFrames = ks.obj("p")!!.arr("k")!!.items.filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>()
        assertEquals(2, positionFrames.size)
        assertEquals(40.0, positionFrames.first().arr("to")!!.items.first().let { (it as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble() }, 0.000001)
        assertEquals(-20.0, positionFrames.first().arr("ti")!!.items.first().let { (it as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble() }, 0.000001)
        assertEquals(0.25, positionFrames.first().obj("o")!!.arr("x")!!.items.first().let { (it as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble() }, 0.000001)
        val opacityFrames = ks.obj("o")!!.arr("k")!!.items.filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>()
        assertEquals(1, opacityFrames.first().int("h"))
    }

    @Test
    fun exportsNestedPrecompositionsWithTheirActualDuration() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":180,"w":512,"h":512,
              "assets":[{
                "id":"long_comp","nm":"Long source","w":1080,"h":1080,"_amDurationMs":8000,
                "layers":[{
                  "ty":3,"ind":1,"nm":"Nested layer","ip":0,"op":480,
                  "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[540,540]},
                    "s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                }]
              }],
              "layers":[{
                "ty":0,"ind":1,"nm":"Long precomp","refId":"long_comp","ip":0,"op":180,
                "ks":{"a":{"a":0,"k":[540,540]},"p":{"a":0,"k":[256,256]},
                  "s":{"a":0,"k":[47.4074,47.4074]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
              }]
            }
        """.trimIndent()
        val xml = AlightMotionXmlExporter.export(TgsCodec.fromJson(json)).toString(Charsets.UTF_8)
        assertTrue("Nested composition dimensions must remain independent of Telegram's root canvas",
            xml.contains("width=\"1080\" height=\"1080\""))
        assertTrue("Nested composition duration must not be forced to three seconds",
            xml.contains("totalTime=\"8000\""))
        assertTrue("Nested layer out-point must use the original composition timeline",
            xml.contains("endTime=\"8000\""))
    }

    @Test
    fun preservesPrecompStartFrameOffsetAcrossNativeXmlRoundTrip() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,
              "assets":[{
                "id":"offset_comp","w":512,"h":512,
                "layers":[{
                  "ty":3,"ind":1,"nm":"Moving null","ip":0,"op":180,"st":0,
                  "ks":{
                    "a":{"a":0,"k":[0,0]},
                    "p":{"a":1,"k":[
                      {"t":0,"s":[0,0,0]},
                      {"t":180,"s":[180,0,0]}
                    ]},
                    "s":{"a":0,"k":[100,100,100]},
                    "r":{"a":0,"k":0},
                    "o":{"a":0,"k":100}
                  }
                }]
              }],
              "layers":[{
                "ty":0,"ind":1,"nm":"Offset precomp","refId":"offset_comp",
                "ip":0,"op":60,"st":-96,"sr":1,
                "ks":{
                  "a":{"a":0,"k":[0,0]},
                  "p":{"a":0,"k":[0,0]},
                  "s":{"a":0,"k":[100,100]},
                  "r":{"a":0,"k":0},
                  "o":{"a":0,"k":100}
                }
              },{
                "ty":0,"ind":2,"nm":"Stretched precomp","refId":"offset_comp",
                "ip":0,"op":60,"st":-96,"sr":2,
                "ks":{
                  "a":{"a":0,"k":[0,0]},
                  "p":{"a":0,"k":[0,0]},
                  "s":{"a":0,"k":[100,100]},
                  "r":{"a":0,"k":0},
                  "o":{"a":0,"k":100}
                }
              }]
            }
        """.trimIndent()
        val source = TgsCodec.fromJson(json)
        val sourceScene = SceneBuilder(source).build(0.0)
        val expectedX = sourceScene.layers.single { it.name == "Offset precomp" }.children.single().matrix.mapX(0.0, 0.0)
        val expectedStretchedX = sourceScene.layers.single { it.name == "Stretched precomp" }.children.single().matrix.mapX(0.0, 0.0)
        assertEquals(96.0, expectedX, 0.001)
        assertEquals(48.0, expectedStretchedX, 0.001)

        val xml = AlightMotionXmlExporter.export(source).toString(Charsets.UTF_8)
        assertTrue("Embedded timelines must start at their visible source-frame sample and remain inside each parent scene",
            xml.contains("startTime=\"0\"") && xml.contains("endTime=\"1400\"") &&
                xml.contains("endTime=\"4400\""))

        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "precomp offset").document
        val importedScene = SceneBuilder(imported).build(0.0)
        val actualX = importedScene.layers.single { it.name == "Offset precomp" }.children.single().matrix.mapX(0.0, 0.0)
        val actualStretchedX = importedScene.layers.single { it.name == "Stretched precomp" }.children.single().matrix.mapX(0.0, 0.0)
        assertEquals("Precomp start offset must not reset its child animation to frame zero", expectedX, actualX, 0.001)
        assertEquals("Precomp time stretch must remain stable through XML import", expectedStretchedX, actualStretchedX, 0.001)
    }

    @Test
    fun clipsOverlongLayerWindowsToTheVisibleThreeSecondComposition() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":60,"op":240,"w":512,"h":512,
              "layers":[
                {"ty":3,"ind":1,"nm":"Spans source","ip":0,"op":300,"st":0,
                 "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":1,"k":[
                   {"t":0,"s":[0,0,0],"e":[300,0,0]},
                   {"t":300,"s":[300,0,0]}
                 ]},"s":{"a":0,"k":[100,100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}},
                {"ty":3,"ind":2,"nm":"Starts inside","ip":153,"op":300,"st":0,
                 "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[100,100,0]},"s":{"a":0,"k":[100,100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}},
                {"ty":3,"ind":3,"nm":"Outside visible range","ip":300,"op":360,"st":0,
                 "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[200,200,0]},"s":{"a":0,"k":[100,100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}}
              ]
            }
        """.trimIndent()
        val xml = AlightMotionXmlExporter.export(TgsCodec.fromJson(json)).toString(Charsets.UTF_8)

        assertTrue("A layer spanning beyond the root must end at 3000 ms",
            xml.contains("label=\"Spans source\" startTime=\"0\" endTime=\"3000\""))
        assertTrue("A delayed layer must keep its real start while ending at 3000 ms",
            xml.contains("label=\"Starts inside\" startTime=\"1550\" endTime=\"3000\""))
        assertTrue("A layer with no visible frames must be retained but hidden inside the timeline",
            xml.contains("label=\"Outside visible range\" startTime=\"2983\" endTime=\"3000\" hidden=\"true\""))
        val layerEndTimes = Regex("endTime=\"([0-9]+)\"").findAll(xml)
            .mapNotNull { it.groupValues.getOrNull(1)?.toIntOrNull() }.toList()
        assertTrue("No layer may extend past the three-second composition: $layerEndTimes",
            layerEndTimes.isNotEmpty() && layerEndTimes.all { it <= 3000 })
    }

    @Test
    fun clipsAnimatedPathMorphsAtTheVisibleCompositionInPoint() {
        val path0 = """{"c":true,"v":[[0,0],[10,0],[10,10]],"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]]}"""
        val path300 = """{"c":true,"v":[[300,0],[310,0],[310,10]],"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]]}"""
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":60,"op":240,"w":512,"h":512,
              "layers":[{
                "ty":4,"ind":1,"nm":"Moving path","ip":0,"op":300,"st":0,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[{"ty":"gr","it":[
                  {"ty":"sh","nm":"Morph","ks":{"a":1,"k":[
                    {"t":0,"s":[$path0],"e":[$path300],"o":{"x":[0.333],"y":[0.333]},"i":{"x":[0.667],"y":[0.667]}},
                    {"t":300,"s":[$path300]}
                  ]}},
                  {"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100}},
                  {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                ]}]
              }]
            }
        """.trimIndent()
        val source = TgsCodec.fromJson(json)
        fun firstWorldX(frame: Double, document: ir.sina.tgsstudio.document.LottieDocument): Double {
            val layer = SceneBuilder(document).build(frame).layers.single()
            val item = layer.items.single()
            val point = item.contours.single().segments.first()
            val localX = item.matrix.mapX(point.x0, point.y0)
            val localY = item.matrix.mapY(point.x0, point.y0)
            return layer.matrix.mapX(localX, localY)
        }
        val expectedX = firstWorldX(60.0, source)
        assertEquals(316.0, expectedX, 0.001)

        val xml = AlightMotionXmlExporter.export(source).toString(Charsets.UTF_8)
        assertTrue("The path must be sampled at the first visible frame, not its earlier source keyframe",
            xml.contains("<p><kf t=\"0.000000\" v=\"60.000000,0.000000\""))
        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "path clip").document
        val actualX = firstWorldX(0.0, imported)
        assertEquals("Path morph geometry must match the source composition at its non-zero in-point",
            expectedX, actualX, 0.001)
    }

    @Test
    fun reanchorsOpacityAtTheVisibleLayerInPoint() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":90,"w":512,"h":512,
              "layers":[{
                "ty":3,"ind":1,"nm":"Delayed fade","ip":30,"op":60,"st":0,"sr":1,
                "ks":{
                  "a":{"a":0,"k":[0,0]},
                  "p":{"a":0,"k":[256,256]},
                  "s":{"a":0,"k":[100,100]},
                  "r":{"a":0,"k":0},
                  "o":{"a":1,"k":[
                    {"t":0,"s":[0]},
                    {"t":60,"s":[100]}
                  ]}
                }
              }]
            }
        """.trimIndent()
        val xml = AlightMotionXmlExporter.export(TgsCodec.fromJson(json)).toString(Charsets.UTF_8)
        assertTrue("opacity must be sampled at the layer in-point, not clamped from the earlier key",
            xml.contains("<opacity><kf t=\"0.000000\" v=\"0.500000\" endValue=\"1.000000\"/><kf t=\"1.000000\" v=\"1.000000\"/></opacity>"))
        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "delayed").document
        val frames = imported.layers.single().raw.obj("ks")!!.obj("o")!!.arr("k")!!.items
            .filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>()
        assertEquals(2, frames.size)
        assertEquals(50.0, (frames.first().arr("s")!!.items.first() as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble(), 0.000001)
        assertEquals(30.0, imported.layers.single().inPoint, 0.000001)
    }

    @Test
    fun clipsSpatialPositionAtLayerInPointWithoutChangingItsTrajectory() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":131,"w":512,"h":512,
              "layers":[{
                "ty":3,"ind":1,"nm":"Spatially clipped","ip":0,"op":12,
                "ks":{
                  "a":{"a":0,"k":[0,0]},
                  "p":{"a":1,"k":[
                    {"t":-10,"s":[188,68.8,0],"to":[6.1,-156.6,0],"ti":[84.3,24.3,0],
                     "o":{"x":[0.333],"y":[0]},"i":{"x":[0],"y":[1]}},
                    {"t":8,"s":[54.3,-194.1,0],"to":[-66,-13.9,0],"ti":[0,0,0],
                     "o":{"x":[0.855],"y":[0]},"i":{"x":[0.667],"y":[1]}},
                    {"t":19,"s":[3.1,-36.3,0]}
                  ]},
                  "s":{"a":0,"k":[100,100]},
                  "r":{"a":0,"k":0},
                  "o":{"a":0,"k":100}
                }
              }]
            }
        """.trimIndent()
        val source = TgsCodec.fromJson(json)
        val sourcePosition = source.layers.single().raw.obj("ks")!!.obj("p")!!
        val expected = listOf(0.0, 4.0, 8.0, 12.0).map { PropEval.values(sourcePosition, it)!! }

        val xml = AlightMotionXmlExporter.export(source).toString(Charsets.UTF_8)
        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "spatial").document
        val importedPosition = imported.layers.single().raw.obj("ks")!!.obj("p")!!

        listOf(0.0, 4.0, 8.0, 12.0).forEachIndexed { index, frame ->
            val actual = PropEval.values(importedPosition, frame)!!
            assertEquals(expected[index][0], actual[0], 0.02)
            assertEquals(expected[index][1], actual[1], 0.02)
        }
    }

    @Test
    fun marksParentedLottieLayersForAnchorAwareNativeParentTransforms() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,
              "layers":[
                {
                  "ty":3,"ind":1,"nm":"Parent","ip":0,"op":60,
                  "ks":{"a":{"a":0,"k":[50,60,0]},"p":{"a":0,"k":[200,200,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                },
                {
                  "ty":4,"ind":2,"parent":1,"nm":"Child","ip":0,"op":60,
                  "ks":{"a":{"a":0,"k":[5,7,0]},"p":{"a":0,"k":[80,90,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                  "shapes":[{"ty":"gr","it":[
                    {"ty":"sh","ks":{"a":0,"k":{"i":[],"o":[],"v":[[-10,-10],[10,-10],[10,10],[-10,10]],"c":true}}},
                    {"ty":"fl","c":{"a":0,"k":[1,0,0,1]}},
                    {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                  ]}]
                }
              ]
            }
        """.trimIndent()
        val source = TgsCodec.fromJson(json)
        val xml = AlightMotionXmlExporter.export(source).toString(Charsets.UTF_8)
        assertTrue("Parented TGS layers must opt into Lottie anchor semantics", xml.contains("parent=\"1\" lottieParentTransform=\"true\""))

        val expected = SceneBuilder(source).build(0.0).layers.single { it.name == "Child" }.matrix
        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "parent transform").document
        val actual = SceneBuilder(imported).build(0.0).layers.single { it.name == "Child" }.matrix
        assertEquals("Parent anchor and transform must not move child layers on XML round-trip",
            expected.mapX(0.0, 0.0), actual.mapX(0.0, 0.0), 0.001)
        assertEquals("Parent rotation and scale must remain applied to child layers",
            expected.mapY(0.0, 0.0), actual.mapY(0.0, 0.0), 0.001)
    }

    @Test
    fun exportsLottieRectangleEllipseAndRoundedRectangleAsRenderableNativeShapes() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":180,"w":512,"h":512,"nm":"Primitive import regression",
              "layers":[
                {
                  "ty":4,"ind":1,"nm":"Rectangle","ip":0,"op":180,
                  "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[100,120]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                  "shapes":[{"ty":"gr","it":[
                    {"ty":"rc","s":{"a":0,"k":[120,80]},"p":{"a":0,"k":[0,0]},"r":{"a":0,"k":0}},
                    {"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100},"r":1},
                    {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                  ]}]
                },
                {
                  "ty":4,"ind":2,"nm":"Ellipse","ip":0,"op":180,
                  "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                  "shapes":[{"ty":"gr","it":[
                    {"ty":"el","s":{"a":0,"k":[90,90]},"p":{"a":0,"k":[0,0]}},
                    {"ty":"fl","c":{"a":0,"k":[0,0,1,1]},"o":{"a":0,"k":100},"r":1},
                    {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                  ]}]
                },
                {
                  "ty":4,"ind":3,"nm":"Rounded Rectangle","ip":0,"op":180,
                  "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[390,390]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                  "shapes":[{"ty":"gr","it":[
                    {"ty":"rc","s":{"a":0,"k":[100,70]},"p":{"a":0,"k":[0,0]},"r":{"a":0,"k":18}},
                    {"ty":"fl","c":{"a":0,"k":[0,1,0,1]},"o":{"a":0,"k":100},"r":1},
                    {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                  ]}]
                }
              ]
            }
        """.trimIndent()
        val document = TgsCodec.fromJson(json)
        val xml = AlightMotionXmlExporter.export(document).toString(Charsets.UTF_8)

        assertTrue("Rectangle style must be preserved", xml.contains("s=\".rect\""))
        assertTrue("Ellipse style must be preserved", xml.contains("s=\".circle\""))
        assertTrue("Rounded rectangle style must be preserved", xml.contains("s=\".roundrect\""))

        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "fallback")
        val rendered = SceneBuilder(imported.document).build(0.0)
        for (name in listOf("Rectangle", "Ellipse", "Rounded Rectangle")) {
            val layer = rendered.layers.single { it.name == name }
            assertTrue("$name must have renderable contour geometry", layer.items.any { item -> item.contours.isNotEmpty() })
        }
    }

    @Test
    fun keepsIndependentGradientFillsInsideNestedShapeGroups() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,"nm":"Nested gradient groups",
              "layers":[{
                "ty":4,"ind":1,"nm":"Multi gradient layer","ip":0,"op":60,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[
                  {"ty":"gr","nm":"Warm group","it":[
                    {"ty":"sh","ks":{"a":0,"k":{"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]],"v":[[-20,-20],[20,-20],[0,20]],"c":true}}},
                    {"ty":"gf","g":{"p":3,"k":{"a":0,"k":[0,1,0,0,0.5,0,1,0,1,0,0,1]}},"s":{"a":1,"k":[{"t":0,"s":[-20,-20]},{"t":60,"s":[20,-20]}]},"e":{"a":0,"k":[20,20]},"t":1},
                    {"ty":"gs","g":{"p":2,"k":{"a":0,"k":[0,1,1,1,1,0,0,0]}},"s":{"a":0,"k":[-20,0]},"e":{"a":0,"k":[20,0]},"t":1,"w":{"a":0,"k":4}},
                    {"ty":"tm","m":1,"s":{"a":1,"k":[{"t":0,"s":[0]},{"t":60,"s":[35]}]},"e":{"a":1,"k":[{"t":0,"s":[0]},{"t":60,"s":[100]}]},"o":{"a":0,"k":0}},
                    {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                  ]},
                  {"ty":"gr","nm":"Cool group","it":[
                    {"ty":"sh","ks":{"a":0,"k":{"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]],"v":[[-10,-10],[10,-10],[0,10]],"c":true}}},
                    {"ty":"gf","g":{"p":2,"k":{"a":0,"k":[0,0,0,1,1,1,0,1]}},"s":{"a":0,"k":[-10,0]},"e":{"a":0,"k":[10,0]},"t":1},
                    {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                  ]}
                ]
              }]
            }
        """.trimIndent()
        val xml = AlightMotionXmlExporter.export(TgsCodec.fromJson(json)).toString(Charsets.UTF_8)

        assertTrue("A multi-group Lottie shape layer must become a nested native scene", xml.contains("<embedScene"))
        assertTrue("Nested group origins must be centered before applying local Lottie transforms", xml.contains("location value=\"256.000000,256.000000,0\""))
        assertEquals("Each Lottie fill and stroke gradient must be retained", 3, Regex("<gradient ").findAll(xml).count())
        assertEquals("Each independent style must become its own editable shape", 3, Regex("<shape ").findAll(xml).count())
        assertTrue("The first three-stop gradient must remain intact", xml.contains("0.500000:#FF00FF00"))
        assertTrue("Animated gradient endpoints must retain their keyframes", xml.contains("<start><kf") && xml.contains("</start>"))
        assertTrue("Gradient strokes must retain their gradient paint", xml.contains("<path-stroke") && xml.contains("<gradient"))
        assertTrue("Animated trim paths must be exported", xml.contains("<trimPath mode=\"1\">"))
    }

    @Test
    fun roundsLottieColorChannelsToNearestEightBitValueWithoutShiftingAlpha() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,
              "layers":[{
                "ty":4,"ind":1,"nm":"Color precision","ip":0,"op":60,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[{"ty":"gr","it":[
                  {"ty":"rc","s":{"a":0,"k":[80,80]},"p":{"a":0,"k":[0,0]},"r":{"a":0,"k":0}},
                  {"ty":"fl","c":{"a":0,"k":[0.5,0.25,1.0,0.5]}},
                  {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                ]}]
              }]
            }
        """.trimIndent()
        val xml = AlightMotionXmlExporter.export(TgsCodec.fromJson(json)).toString(Charsets.UTF_8)
        assertTrue("RGBA channels must be rounded, not truncated, and serialized as ARGB", xml.contains("#808040FF"))
    }

    @Test
    fun roundsGradientRgbAndAlphaStopsConsistently() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,
              "layers":[{
                "ty":4,"ind":1,"nm":"Gradient precision","ip":0,"op":60,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[{"ty":"gr","it":[
                  {"ty":"rc","s":{"a":0,"k":[80,80]},"p":{"a":0,"k":[0,0]},"r":{"a":0,"k":0}},
                  {"ty":"gf","g":{"p":2,"k":{"a":0,"k":[0,0.5,0.25,1,1,0,1,0,0,0.5,1,0.5]}},"s":{"a":0,"k":[0,0]},"e":{"a":0,"k":[80,0]},"t":1},
                  {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                ]}]
              }]
            }
        """.trimIndent()
        val xml = AlightMotionXmlExporter.export(TgsCodec.fromJson(json)).toString(Charsets.UTF_8)
        assertTrue("Gradient RGB and opacity channels must use the same 8-bit rounding", xml.contains("0.000000:#808040FF;1.000000:#8000FF00"))
    }


    @Test
    fun preservesEveryGradientStopBeyondNineStops() {
        val values = (0..9).flatMap { index ->
            listOf(index / 9.0, index / 9.0, 0.0, 1.0)
        }.joinToString(",")
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,
              "layers":[{
                "ty":4,"ind":1,"nm":"Ten stop gradient","ip":0,"op":60,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[{"ty":"gr","it":[
                  {"ty":"rc","s":{"a":0,"k":[80,80]},"p":{"a":0,"k":[0,0]},"r":{"a":0,"k":0}},
                  {"ty":"gf","g":{"p":10,"k":{"a":0,"k":[$values]}},"s":{"a":0,"k":[0,0]},"e":{"a":0,"k":[80,0]},"t":1},
                  {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                ]}]
              }]
            }
        """.trimIndent()
        val xml = AlightMotionXmlExporter.export(TgsCodec.fromJson(json)).toString(Charsets.UTF_8)
        val stops = Regex("stops=\"([^\"]+)\"").find(xml)?.groupValues?.get(1)
        assertEquals("All ten Lottie stops must survive XML conversion", 10, stops?.split(";")?.size)
        assertTrue("The intermediate stop at 4/9 must not be discarded", stops.orEmpty().contains("0.444444:"))
    }


    @Test
    fun exportsIndependentFillStrokeAndGradientOpacityAsEditableLayerProperties() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,"nm":"Paint opacity regression",
              "layers":[
                {
                  "ty":4,"ind":1,"nm":"Fill opacity","ip":0,"op":60,
                  "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[100,100]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                  "shapes":[{"ty":"gr","it":[
                    {"ty":"sh","ks":{"a":0,"k":{"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]],"v":[[-20,-20],[20,-20],[0,20]],"c":true}}},
                    {"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":50}},
                    {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                  ]}]
                },
                {
                  "ty":4,"ind":2,"nm":"Stroke opacity","ip":0,"op":60,
                  "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                  "shapes":[{"ty":"gr","it":[
                    {"ty":"sh","ks":{"a":0,"k":{"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]],"v":[[-20,-20],[20,-20],[0,20]],"c":true}}},
                    {"ty":"st","c":{"a":0,"k":[0,1,0,1]},"o":{"a":0,"k":25},"w":{"a":0,"k":8},"lc":2,"lj":2},
                    {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                  ]}]
                },
                {
                  "ty":4,"ind":3,"nm":"Gradient opacity","ip":0,"op":60,
                  "ks":{"a":0,"k":{"a":[0,0],"p":[400,256],"s":[100,100],"r":0,"o":100}},
                  "shapes":[{"ty":"gr","it":[
                    {"ty":"sh","ks":{"a":0,"k":{"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]],"v":[[-20,-20],[20,-20],[0,20]],"c":true}}},
                    {"ty":"gf","g":{"p":2,"k":{"a":0,"k":[0,1,0,0,1,0,0,1]}},"s":{"a":0,"k":[-20,0]},"e":{"a":0,"k":[20,0]},"t":1,"o":{"a":0,"k":40}},
                    {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                  ]}]
                }
              ]
            }
        """.trimIndent()
        val xml = AlightMotionXmlExporter.export(TgsCodec.fromJson(json)).toString(Charsets.UTF_8)

        assertTrue("Fill opacity must be represented by an editable native opacity property", xml.contains("<opacity value=\"0.500000\"/>"))
        assertTrue("Stroke opacity must be represented by an editable native opacity property", xml.contains("<opacity value=\"0.250000\"/>"))
        assertTrue("Gradient opacity must be represented by an editable native opacity property", xml.contains("<opacity value=\"0.400000\"/>"))
        assertTrue("The fill style must remain identifiable as a color fill", xml.contains("fillType=\"color\""))
        assertTrue("The gradient style must remain identifiable as a gradient fill", xml.contains("fillType=\"gradient\""))
        assertTrue("Fill RGB channels must be exported as ARGB", xml.contains("<fillColor value=\"#FFFF0000\"/>"))
        assertTrue("Stroke RGB channels must be exported as ARGB", xml.contains("<color value=\"#FF00FF00\"/>"))
        assertTrue("Stroke style must remain identifiable in its own editable layer", xml.contains("<path-stroke"))
    }



    @Test
    fun preservesExcludeMergePathsAcrossNestedGroupsWithTheirTransforms() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,
              "layers":[{
                "ty":4,"ind":1,"nm":"Nested exclude","ip":0,"op":60,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[{"ty":"gr","nm":"Outer group","it":[
                  {"ty":"gr","nm":"Boolean parent","it":[
                    {"ty":"gr","nm":"Left contour","it":[
                      {"ty":"sh","ks":{"a":1,"k":[
                        {"t":0,"s":[{"i":[[0,0],[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0],[0,0]],"v":[[-20,-20],[20,-20],[20,20],[-20,20]],"c":true}]},
                        {"t":60,"s":[{"i":[[0,0],[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0],[0,0]],"v":[[-18,-20],[22,-20],[22,20],[-18,20]],"c":true}]}
                      ]}},
                      {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[-10,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                    ]},
                    {"ty":"gr","nm":"Right contour","it":[
                      {"ty":"sh","ks":{"a":1,"k":[
                        {"t":0,"s":[{"i":[[0,0],[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0],[0,0]],"v":[[-20,-20],[20,-20],[20,20],[-20,20]],"c":true}]},
                        {"t":60,"s":[{"i":[[0,0],[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0],[0,0]],"v":[[-18,-20],[22,-20],[22,20],[-18,20]],"c":true}]}
                      ]}},
                      {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[10,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                    ]},
                    {"ty":"mm","mm":5,"nm":"Exclude intersections"},
                    {"ty":"gf","g":{"p":2,"k":{"a":0,"k":[0,1,0,0,1,0,0,1]}},"s":{"a":0,"k":[-30,0]},"e":{"a":0,"k":[30,0]},"t":1},
                    {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                  ]},
                  {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                ]}]
              }]
            }
        """.trimIndent()
        val xml = AlightMotionXmlExporter.export(TgsCodec.fromJson(json)).toString(Charsets.UTF_8)

        assertTrue("Nested source paths must be combined into an editable compound contour",
            xml.contains("<contour") && xml.contains("<kf") && xml.contains("exclude=\"true\""))
        assertTrue("The parent gradient style must be applied to the merged nested geometry",
            xml.contains("fillType=\"gradient\"") && xml.contains("<gradient "))
        assertTrue("The transformed nested paths must contribute to gradient bounds",
            xml.contains("start=\"0.000000,") && xml.contains("end=\"1.000000,"))

        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "nested exclude").document
        fun findEvenOdd(value: ir.sina.tgsstudio.document.json.JsonValue): JsonObj? = when (value) {
            is JsonObj -> if (value.string("ty") in setOf("fl", "gf") && value.int("r") == 2) value
                else value.fields.values.firstNotNullOfOrNull(::findEvenOdd)
            is ir.sina.tgsstudio.document.json.JsonArr -> value.items.firstNotNullOfOrNull(::findEvenOdd)
            else -> null
        }
        assertEquals("Nested Exclude must return as a native even-odd fill", 2, findEvenOdd(imported.root)?.int("r"))
        assertTrue("Nested Exclude must not be reported as an unsupported merge operator",
            SceneBuilder(imported).build(0.0).unsupported.none { it.contains("merge paths mode 5") })
    }

    @Test
    fun preservesAllFourTrackMatteModesAndMatteSourceBlendMetadata() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,
              "layers":[
                {"ty":3,"ind":1,"td":1,"bm":11,"nm":"Alpha source","ip":0,"op":60,"ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[100,100]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}},
                {"ty":3,"ind":2,"tt":1,"nm":"Alpha target","ip":0,"op":60,"ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[100,100]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}},
                {"ty":3,"ind":3,"td":1,"nm":"Inverted alpha source","ip":0,"op":60,"ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[100,100]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}},
                {"ty":3,"ind":4,"tt":2,"nm":"Inverted alpha target","ip":0,"op":60,"ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[100,100]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}},
                {"ty":3,"ind":5,"td":1,"nm":"Luma source","ip":0,"op":60,"ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[100,100]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}},
                {"ty":3,"ind":6,"tt":3,"nm":"Luma target","ip":0,"op":60,"ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[100,100]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}},
                {"ty":3,"ind":7,"td":1,"nm":"Inverted luma source","ip":0,"op":60,"ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[100,100]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}},
                {"ty":3,"ind":8,"tt":4,"nm":"Inverted luma target","ip":0,"op":60,"ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[100,100]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}}
              ]
            }
        """.trimIndent()
        val xml = AlightMotionXmlExporter.export(TgsCodec.fromJson(json)).toString(Charsets.UTF_8)

        assertTrue(xml.contains("blending=\"mask\""))
        assertTrue(xml.contains("blending=\"inverted mask\""))
        assertTrue(xml.contains("blending=\"luma mask\""))
        assertTrue(xml.contains("blending=\"inverted luma mask\""))
        assertTrue("A matte source's independent blend mode must be retained", xml.contains("sinaBlend=\"11\""))

        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "matte modes").document
        val layers = imported.root.arr("layers")!!.items.filterIsInstance<JsonObj>()
        assertEquals(4, layers.count { it.int("td") == 1 })
        assertEquals(4, layers.count { (it.int("tt") ?: 0) in 1..4 })
        assertEquals(11, layers.single { it.string("nm") == "Alpha source" }.int("sinaBlend"))
        assertEquals(1, layers.single { it.string("nm") == "Alpha target" }.int("tt"))
        assertEquals(2, layers.single { it.string("nm") == "Inverted alpha target" }.int("tt"))
        assertEquals(3, layers.single { it.string("nm") == "Luma target" }.int("tt"))
        assertEquals(4, layers.single { it.string("nm") == "Inverted luma target" }.int("tt"))
    }



    @Test
    fun alignsNonZeroCompositionInPointWithTheImportedXmlTimeline() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":60,"op":240,"w":512,"h":512,"nm":"Offset root timeline",
              "assets":[{
                "id":"offset_comp","w":512,"h":512,
                "layers":[{
                  "ty":3,"ind":1,"nm":"Moving child","ip":0,"op":300,
                  "ks":{
                    "a":{"a":0,"k":[0,0]},
                    "p":{"a":1,"k":[
                      {"t":0,"s":[0,0,0]},
                      {"t":300,"s":[300,0,0]}
                    ]},
                    "s":{"a":0,"k":[100,100]},
                    "r":{"a":0,"k":0},
                    "o":{"a":0,"k":100}
                  }
                }]
              }],
              "layers":[{
                "ty":0,"ind":1,"nm":"Offset precomp","refId":"offset_comp","ip":0,"op":300,"st":0,"sr":1,
                "ks":{
                  "a":{"a":0,"k":[0,0]},
                  "p":{"a":0,"k":[0,0]},
                  "s":{"a":0,"k":[100,100]},
                  "r":{"a":0,"k":0},
                  "o":{"a":0,"k":100}
                }
              }]
            }
        """.trimIndent()
        val source = TgsCodec.fromJson(json)
        val expected = SceneBuilder(source).build(60.0).layers.single { it.name == "Offset precomp" }
            .children.single().matrix.mapX(0.0, 0.0)
        assertEquals(60.0, expected, 0.001)

        val xml = AlightMotionXmlExporter.export(source).toString(Charsets.UTF_8)
        assertTrue("The XML root must contain only the visible three-second composition window",
            xml.contains("totalTime=\"3000\""))
        assertTrue("Child layers must be re-anchored at the first visible frame inside the nested scene",
            xml.contains("startTime=\"0\"") && xml.contains("endTime=\"4000\""))
        assertTrue("A precomp must begin at source frame 60, not source frame zero",
            xml.contains("totalTime=\"4000\""))

        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "offset root timeline").document
        val actual = SceneBuilder(imported).build(0.0).layers.single { it.name == "Offset precomp" }
            .children.single().matrix.mapX(0.0, 0.0)
        assertEquals("Visible frame zero must correspond to original Lottie frame 60", expected, actual, 0.001)
    }



    @Test
    fun preservesVisibleFrameOffsetForComplexShapeLayerPrecompositions() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":60,"op":240,"w":512,"h":512,
              "layers":[{
                "ty":4,"ind":1,"nm":"Complex shape","ip":0,"op":300,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[{"ty":"gr","nm":"Animated gradient group","it":[
                  {"ty":"sh","nm":"Contour","ks":{"a":0,"k":{"i":[[0,0],[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0],[0,0]],"v":[[-20,-20],[20,-20],[20,20],[-20,20]],"c":true}}},
                  {"ty":"gf","g":{"p":2,"k":{"a":0,"k":[0,1,0,0,1,0,0,1]}},"s":{"a":0,"k":[-20,0]},"e":{"a":0,"k":[20,0]},"t":1},
                  {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":1,"k":[
                    {"t":0,"s":[0,0,0]},
                    {"t":300,"s":[300,0,0]}
                  ]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                ]}]
              }]
            }
        """.trimIndent()
        val source = TgsCodec.fromJson(json)
        val xml = AlightMotionXmlExporter.export(source).toString(Charsets.UTF_8)

        assertTrue("A complex shape scene must be re-anchored at its clipped visible in-point",
            xml.contains("lottieSt=\"0.000000\""))
        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "complex shape offset").document
        val expected = SceneBoundsScanner.scan(source, 60.0, 61.0)
        val actual = SceneBoundsScanner.scan(imported, 0.0, 1.0)
        assertNotNull(expected)
        assertNotNull(actual)
        assertEquals("Visible root frame zero must preserve the source frame-60 geometry",
            expected!!.left, actual!!.left, 0.001)
        assertEquals(expected.right, actual.right, 0.001)
        assertEquals(expected.top, actual.top, 0.001)
        assertEquals(expected.bottom, actual.bottom, 0.001)
    }

    @Test
    fun preservesAnimatedGradientColorStopsAcrossXmlRoundTrip() {
        val first = "[0,1,0,0,1,0,0,1,0,1,1,1]"
        val second = "[0,0,1,0,1,1,1,0,0,1,1,1]"
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,
              "layers":[{
                "ty":4,"ind":1,"nm":"Animated gradient","ip":0,"op":60,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},
                  "s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[{"ty":"gr","it":[
                  {"ty":"rc","p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[180,120]},"r":{"a":0,"k":0}},
                  {"ty":"gf","t":1,"g":{"p":2,"k":{"a":1,"k":[
                    {"t":0,"s":$first,"e":$second,"o":{"x":[0.333],"y":[0.333]},"i":{"x":[0.667],"y":[0.667]}},
                    {"t":60,"s":$second}
                  ]}},"s":{"a":0,"k":[-90,0]},"e":{"a":0,"k":[90,0]},"o":{"a":0,"k":100}},
                  {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},
                    "s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                ]}]
              }]
            }
        """.trimIndent()
        val source = TgsCodec.fromJson(json)
        val xml = AlightMotionXmlExporter.export(source).toString(Charsets.UTF_8)
        assertTrue("Animated gradient stops must be serialized as timed XML keyframes",
            xml.contains("<animatedStops>") && xml.contains("<kf t=\"0.000000\""))

        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "animated gradient").document
        fun findGradient(value: ir.sina.tgsstudio.document.json.JsonValue): JsonObj? = when (value) {
            is JsonObj -> if (value.string("ty") == "gf") value
                else value.fields.values.firstNotNullOfOrNull(::findGradient)
            is ir.sina.tgsstudio.document.json.JsonArr -> value.items.firstNotNullOfOrNull(::findGradient)
            else -> null
        }
        val gradient = findGradient(imported.root) ?: error("Gradient fill was lost")
        val property = gradient.obj("g")!!.obj("k")!!
        assertEquals(1, property.int("a"))
        val frames = property.arr("k")!!.items.filterIsInstance<JsonObj>()
        assertEquals("Both animated gradient stop states must survive", 2, frames.size)
        assertEquals(0.0, frames.first().double("t")!!, 0.0001)
        assertEquals(60.0, frames.last().double("t")!!, 0.0001)
        assertEquals(1.0, (frames.first().arr("s")!!.items[1] as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble(), 0.0001)
        assertEquals(0.0, (frames.first().arr("e")!!.items[1] as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble(), 0.0001)
        assertEquals("Gradient stop outgoing easing must survive", true, frames.first().obj("o") != null && frames.first().obj("i") != null)
        assertEquals(0.0, (frames.last().arr("s")!!.items[1] as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble(), 0.0001)
    }

    @Test
    fun preservesAnimatedSolidFillStrokeColorAndStrokeWidth() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,
              "layers":[{
                "ty":4,"ind":1,"nm":"Animated paint","ip":0,"op":60,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},
                  "s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[{"ty":"gr","it":[
                  {"ty":"rc","p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[160,100]},"r":{"a":0,"k":0}},
                  {"ty":"fl","c":{"a":1,"k":[
                    {"t":0,"s":[1,0,0,1],"e":[0,0,1,1],"o":{"x":[0.333],"y":[0.333]},"i":{"x":[0.667],"y":[0.667]}},
                    {"t":60,"s":[0,0,1,1]}
                  ]},"o":{"a":0,"k":100}},
                  {"ty":"st","c":{"a":1,"k":[
                    {"t":0,"s":[0,1,0,1],"e":[1,1,0,1],"o":{"x":[0.25],"y":[0.4]},"i":{"x":[0.75],"y":[0.6]}},
                    {"t":60,"s":[1,1,0,1]}
                  ]},"w":{"a":1,"k":[
                    {"t":0,"s":[2],"e":[8],"o":{"x":[0.2],"y":[0.3]},"i":{"x":[0.8],"y":[0.7]}},
                    {"t":60,"s":[8]}
                  ]},"o":{"a":0,"k":100}},
                  {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},
                    "s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                ]}]
              }]
            }
        """.trimIndent()
        val xml = AlightMotionXmlExporter.export(TgsCodec.fromJson(json)).toString(Charsets.UTF_8)
        assertTrue("Animated solid fill and stroke must use the keyframed style-layer path",
            xml.contains("<fillColor><kf") && xml.contains("<color><kf") && xml.contains("<size><kf"))

        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "animated paint").document
        fun findStyles(value: ir.sina.tgsstudio.document.json.JsonValue, type: String): List<JsonObj> = when (value) {
            is JsonObj -> (if (value.string("ty") == type) listOf(value) else emptyList()) +
                value.fields.values.flatMap { findStyles(it, type) }
            is ir.sina.tgsstudio.document.json.JsonArr -> value.items.flatMap { findStyles(it, type) }
            else -> emptyList()
        }
        val fill = findStyles(imported.root, "fl").firstOrNull() ?: error("Animated fill was lost")
        val stroke = findStyles(imported.root, "st").firstOrNull() ?: error("Animated stroke was lost")
        assertEquals(1, fill.obj("c")!!.int("a"))
        assertEquals(2, fill.obj("c")!!.arr("k")!!.items.size)
        val fillFirst = fill.obj("c")!!.arr("k")!!.items.first() as JsonObj
        assertEquals(1.0, (fillFirst.arr("e")!!.items[2] as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble(), 0.0001)
        assertTrue("Solid fill easing must survive", fillFirst.obj("o") != null && fillFirst.obj("i") != null)
        assertEquals(1, stroke.obj("c")!!.int("a"))
        assertEquals(2, stroke.obj("c")!!.arr("k")!!.items.size)
        val strokeFirst = stroke.obj("c")!!.arr("k")!!.items.first() as JsonObj
        assertEquals(1.0, (strokeFirst.arr("e")!!.items[0] as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble(), 0.0001)
        assertEquals(1, stroke.obj("w")!!.int("a"))
        assertEquals(2, stroke.obj("w")!!.arr("k")!!.items.size)
        val widthFirst = stroke.obj("w")!!.arr("k")!!.items.first() as JsonObj
        assertEquals(8.0, (widthFirst.arr("e")!!.items[0] as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble(), 0.0001)
    }

    @Test
    fun preservesNonCenteredPivotForLottiePrecompositionLayers() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,
              "assets":[{
                "id":"precomp1","w":512,"h":512,"layers":[{
                  "ty":4,"ind":1,"nm":"Precomp content","ip":0,"op":60,
                  "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},
                    "s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                  "shapes":[{"ty":"gr","it":[
                    {"ty":"rc","p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[120,80]},"r":{"a":0,"k":0}},
                    {"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100}},
                    {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},
                      "s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                  ]}]
                }]
              }],
              "layers":[{
                "ty":0,"ind":1,"nm":"Off-center precomp anchor","refId":"precomp1","ip":0,"op":60,
                "ks":{"a":{"a":0,"k":[30,40,0]},"p":{"a":0,"k":[210,190,0]},
                  "s":{"a":0,"k":[125,80,100]},"r":{"a":0,"k":17},"o":{"a":0,"k":100}}
              }]
            }
        """.trimIndent()
        val source = TgsCodec.fromJson(json)
        val xml = AlightMotionXmlExporter.export(source).toString(Charsets.UTF_8)
        assertTrue("Exporter must identify Lottie-origin precomp pivot semantics",
            xml.contains("lottieTransform=\"true\""))

        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "pivot").document
        val sourceMatrix = SceneBuilder(source).build(0.0).layers.single().matrix
        val importedMatrix = SceneBuilder(imported).build(0.0).layers.single().matrix
        assertEquals(sourceMatrix.mapX(0.0, 0.0), importedMatrix.mapX(0.0, 0.0), 0.001)
        assertEquals(sourceMatrix.mapY(0.0, 0.0), importedMatrix.mapY(0.0, 0.0), 0.001)
        val anchor = imported.layers.single().raw.obj("ks")!!.obj("a")!!
        assertEquals(30.0, anchor.arr("k")!!.items[0].let { (it as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble() }, 0.001)
    }

    @Test
    fun preservesNonCenteredPivotForComplexShapeSceneLayers() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,
              "layers":[{
                "ty":4,"ind":1,"nm":"Off-center complex shape","ip":0,"op":60,
                "ks":{"a":{"a":0,"k":[30,40,0]},"p":{"a":0,"k":[210,190,0]},
                  "s":{"a":0,"k":[125,80,100]},"r":{"a":0,"k":17},"o":{"a":0,"k":100}},
                "shapes":[{"ty":"gr","it":[
                  {"ty":"rc","p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[120,80]},"r":{"a":0,"k":0}},
                  {"ty":"gf","t":1,"g":{"p":2,"k":{"a":0,"k":[0,1,0,0,1,1,0,0,1,0,1,1]}},
                    "s":{"a":0,"k":[-60,0]},"e":{"a":0,"k":[60,0]},"o":{"a":0,"k":100}},
                  {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},
                    "s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                ]}]
              }]
            }
        """.trimIndent()
        val source = TgsCodec.fromJson(json)
        val xml = AlightMotionXmlExporter.export(source).toString(Charsets.UTF_8)
        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "complex pivot").document
        val expected = SceneBoundsScanner.scan(source, 0.0, 1.0) ?: error("Source bounds missing")
        val actual = SceneBoundsScanner.scan(imported, 0.0, 1.0) ?: error("Imported bounds missing")
        assertEquals(expected.left, actual.left, 0.001)
        assertEquals(expected.right, actual.right, 0.001)
        assertEquals(expected.top, actual.top, 0.001)
        assertEquals(expected.bottom, actual.bottom, 0.001)
    }

    @Test
    fun preservesParentedComplexShapeWorldTransformAcrossXmlRoundTrip() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,
              "layers":[
                {
                  "ty":4,"ind":2,"parent":1,"nm":"Parented complex child","ip":0,"op":60,
                  "ks":{"a":{"a":0,"k":[30,40,0]},"p":{"a":0,"k":[210,190,0]},
                    "s":{"a":0,"k":[125,80,100]},"r":{"a":0,"k":17},"o":{"a":0,"k":100}},
                  "shapes":[{"ty":"gr","it":[
                    {"ty":"rc","p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[120,80]},"r":{"a":0,"k":0}},
                    {"ty":"gf","t":1,"g":{"p":2,"k":{"a":0,"k":[0,1,0,0,1,0,0,1,1,1,1,1]}},
                      "s":{"a":0,"k":[-60,0]},"e":{"a":0,"k":[60,0]},"o":{"a":0,"k":100}},
                    {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},
                      "s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                  ]}]
                },
                {
                  "ty":3,"ind":1,"nm":"Animated parent transform","ip":0,"op":60,
                  "ks":{"a":{"a":0,"k":[12,-8,0]},"p":{"a":0,"k":[220,180,0]},
                    "s":{"a":0,"k":[110,90,100]},"r":{"a":0,"k":23},"o":{"a":0,"k":100}}
                }
              ]
            }
        """.trimIndent()
        val source = TgsCodec.fromJson(json)
        val xml = AlightMotionXmlExporter.export(source).toString(Charsets.UTF_8)
        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "parented pivot").document
        val expectedScene = SceneBuilder(source).build(0.0)
        val actualScene = SceneBuilder(imported).build(0.0)
        val expectedParent = expectedScene.layers.single { it.name == "Animated parent transform" }.matrix
        val actualParent = actualScene.layers.single { it.name == "Animated parent transform" }.matrix
        listOf(0.0 to 0.0, 1.0 to 0.0, 0.0 to 1.0).forEach { (x, y) ->
            assertEquals("parent X at ($x,$y)", expectedParent.mapX(x, y), actualParent.mapX(x, y), 0.001)
            assertEquals("parent Y at ($x,$y)", expectedParent.mapY(x, y), actualParent.mapY(x, y), 0.001)
        }
        val importedChild = imported.layers.single { it.name == "Parented complex child" }
        val importedParent = imported.layers.single { it.name == "Animated parent transform" }
        assertNotNull("parent layer index: " + importedParent.raw, importedParent.index)
        assertNotNull("child layer index: " + importedChild.raw, importedChild.index)
        assertNotNull("child parent index: " + importedChild.raw, importedChild.parentIndex)
        assertTrue("parent and child indices must differ", importedParent.index != importedChild.index)
        assertEquals("parent link: layers=" + imported.layers.map { it.raw.toString() }, importedParent.index, importedChild.parentIndex)
        val sourceLayer = expectedScene.layers.single { it.name == "Parented complex child" }
        val sourcePaint = sourceLayer.items.firstOrNull() ?: error("Source complex shape has no paint item")
        val expected = sourceLayer.matrix * sourcePaint.matrix
        val importedLayer = actualScene.layers.single { it.name == "Parented complex child" }
        fun firstPaintWorldMatrix(layer: ir.sina.tgsstudio.renderer.SceneLayer, prefix: ir.sina.tgsstudio.renderer.Affine): ir.sina.tgsstudio.renderer.Affine? {
            val world = prefix * layer.matrix
            layer.items.firstOrNull()?.let { return world * it.matrix }
            layer.children.forEach { child -> firstPaintWorldMatrix(child, world)?.let { return it } }
            return null
        }
        val actual = firstPaintWorldMatrix(importedLayer, ir.sina.tgsstudio.renderer.Affine.IDENTITY)
            ?: error("Imported nested complex scene has no paint item")
        listOf(0.0 to 0.0, 1.0 to 0.0, 0.0 to 1.0, 100.0 to 100.0).forEach { (x, y) ->
            assertEquals("world X at ($x,$y)", expected.mapX(x, y), actual.mapX(x, y), 0.001)
            assertEquals("world Y at ($x,$y)", expected.mapY(x, y), actual.mapY(x, y), 0.001)
        }
    }

}

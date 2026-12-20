package ir.sina.tgsstudio

import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonNum
import ir.sina.tgsstudio.parser.TgsCodec
import ir.sina.tgsstudio.renderer.SceneBuilder
import org.junit.Assert.assertTrue
import org.junit.Test

class AlightMotionXmlExporterTest {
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
    fun roundTripsRadialGradientTypeGeometryAndAllColorStops() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":180,"w":512,"h":512,"nm":"Radial gradient regression",
              "layers":[{
                "ty":4,"ind":1,"nm":"Radial","ip":0,"op":180,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[{"ty":"gr","it":[
                  {"ty":"sh","ks":{"a":0,"k":{"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]],"v":[[-40,-40],[40,-40],[0,40]],"c":true}}},
                  {"ty":"gf","t":2,"r":1,"o":{"a":0,"k":100},"g":{"p":3,"k":{"a":0,"k":[0,1,0,0,0.5,0,1,0,1,0,0,1]}},"s":{"a":0,"k":[12,24]},"e":{"a":0,"k":[90,24]},"h":{"a":0,"k":0},"a":{"a":0,"k":0}},
                  {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                ]}]
              }]
            }
        """.trimIndent()
        val document = TgsCodec.fromJson(json)
        val xml = AlightMotionXmlExporter.export(document).toString(Charsets.UTF_8)
        assertTrue("Radial gradient type must survive XML export", xml.contains("type=\"radial\""))
        assertTrue("All three color stops must be serialized", xml.contains("stopCount=\"3\""))
        assertTrue("Gradient start and end geometry must be serialized", xml.contains("start=\"12.000000,24.000000\"") && xml.contains("end=\"90.000000,24.000000\""))

        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "fallback")
        val rendered = SceneBuilder(imported.document).build(0.0)
        val gradient = rendered.layers.single { it.name == "Radial" }.items
            .first { it.paint.gradient != null }.paint.gradient!!
        assertTrue("Imported gradient must remain radial", gradient.radial)
        assertTrue("All three gradient stops must remain editable/renderable", gradient.stops.size == 3)
        assertTrue("Radial gradient start point must be retained", kotlin.math.abs(gradient.x0 - 12.0) < 0.001 && kotlin.math.abs(gradient.y0 - 24.0) < 0.001)
        assertTrue("Radial gradient end point must be retained", kotlin.math.abs(gradient.x1 - 90.0) < 0.001 && kotlin.math.abs(gradient.y1 - 24.0) < 0.001)
    }

    @Test
    fun exportsPrimitiveGeometryWithItsGroupPivotTransformApplied() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":180,"w":512,"h":512,"nm":"Primitive pivot regression",
              "layers":[{
                "ty":4,"ind":1,"nm":"Pivoted rectangle","ip":0,"op":180,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[{"ty":"gr","it":[
                  {"ty":"rc","s":{"a":0,"k":[40,20]},"p":{"a":0,"k":[0,0]},"r":{"a":0,"k":0}},
                  {"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100},"r":1},
                  {"ty":"tr","a":{"a":0,"k":[10,20]},"p":{"a":0,"k":[100,80]},"s":{"a":0,"k":[200,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                ]}]
              }]
            }
        """.trimIndent()
        val document = TgsCodec.fromJson(json)
        val xml = AlightMotionXmlExporter.export(document).toString(Charsets.UTF_8)
        assertTrue("Primitive must be exported as transformed contour geometry", xml.contains("d=\"M 40.000000 50.000000 L 120.000000 50.000000 L 120.000000 70.000000 L 40.000000 70.000000 Z\""))
        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "fallback")
        val rendered = SceneBuilder(imported.document).build(0.0)
        assertTrue("Pivot-transformed primitive must remain renderable",
            rendered.layers.single { it.name == "Pivoted rectangle" }.items.any { it.contours.isNotEmpty() })
    }
    @Test
    fun preservesAnimatedThreeStopGradientColorsInNativeXmlEffect() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":180,"w":512,"h":512,"nm":"Animated gradient regression",
              "layers":[{
                "ty":4,"ind":1,"nm":"Three stop gradient","ip":0,"op":180,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[{"ty":"gr","it":[
                  {"ty":"sh","ks":{"a":0,"k":{"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]],"v":[[-40,-40],[40,-40],[0,40]],"c":true}}},
                  {"ty":"gf","t":1,"r":1,"o":{"a":0,"k":100},
                   "g":{"p":3,"k":{"a":1,"k":[{"t":0,"s":[0,1,0,0,0.5,0,1,0,1,0,0,1],"e":[0,1,0,0,0.5,0,1,0,1,0,0,1]}]}},
                   "s":{"a":0,"k":[0,0]},"e":{"a":0,"k":[100,0]}},
                  {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                ]}]
              }]
            }
        """.trimIndent()
        val document = TgsCodec.fromJson(json)
        val xml = AlightMotionXmlExporter.export(document).toString(Charsets.UTF_8)
        assertTrue("All three stops must remain in the XML payload", xml.contains("stopCount=\"3\"") &&
            xml.contains("0.000000,1.000000,0.000000,0.000000,0.500000,0.000000,1.000000,0.000000,1.000000,0.000000,0.000000,1.000000"))
        assertTrue("Three-stop gradients must also use the native Alight Motion effect instead of collapsing to endpoints",
            xml.contains("com.alightcreative.3colorgrad"))
        assertTrue("The middle stop position must be retained", xml.contains("name=\"progressa\" type=\"float\" value=\"0.500000\""))
        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "fallback")
        val gradient = SceneBuilder(imported.document).build(0.0).layers.single { it.name == "Three stop gradient" }.items
            .first { it.paint.gradient != null }.paint.gradient!!
        assertTrue("TGS Studio round-trip must retain all three editable stops", gradient.stops.size == 3)
    }

    @Test
    fun exportedPrecompUsesCompensatedCentrePivotCoordinates() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":180,"w":512,"h":512,"nm":"Precomp pivot regression",
              "assets":[{"id":"precomp_1","nm":"Nested","w":512,"h":512,"layers":[
                {"ty":3,"ind":1,"nm":"Nested null","ip":0,"op":180,
                 "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}}
              ]}],
              "layers":[{"ty":0,"ind":1,"nm":"Precomp","refId":"precomp_1","ip":0,"op":180,
                "ks":{"a":{"a":0,"k":[40,60]},"p":{"a":0,"k":[210,180]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}}]
            }
        """.trimIndent()
        val document = TgsCodec.fromJson(json)
        val xml = AlightMotionXmlExporter.export(document).toString(Charsets.UTF_8)
        assertTrue("Exported precomp must identify its centred embedScene convention", xml.contains("tgsPivotMode=\"amCentered\""))
        assertTrue("A 512x512 precomp must use its canvas centre as pivot", xml.contains("<pivot value=\"256.000000,256.000000\"/>"))
        assertTrue("The location must compensate for the source non-centre anchor", xml.contains("<location value=\"426.000000,376.000000,0.000000\"/>"))
        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "fallback").document
        val transform = imported.layers.single().raw.obj("ks")
        val anchor = transform?.obj("a")?.get("k") as? ir.sina.tgsstudio.document.json.JsonArr
        val position = transform?.obj("p")?.get("k") as? ir.sina.tgsstudio.document.json.JsonArr
        assertTrue("The imported anchor must remain at the nested canvas centre",
            anchor?.items?.take(2)?.mapNotNull { (it as? ir.sina.tgsstudio.document.json.JsonNum)?.value?.toDouble() } == listOf(256.0, 256.0))
        assertTrue("The compensated location must be preserved through import",
            position?.items?.take(2)?.mapNotNull { (it as? ir.sina.tgsstudio.document.json.JsonNum)?.value?.toDouble() } == listOf(426.0, 376.0))
    }


    @Test
    fun roundTripsGradientStrokeStopsAndNestedGroupOpacity() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":180,"w":512,"h":512,"nm":"Gradient stroke opacity regression",
              "layers":[{
                "ty":4,"ind":1,"nm":"Gradient stroke","ip":0,"op":180,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[{"ty":"gr","nm":"Opacity group","it":[
                  {"ty":"sh","ks":{"a":0,"k":{"i":[[0,0],[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0],[0,0]],"v":[[-50,-50],[50,-50],[50,50],[-50,50]],"c":true}}},
                  {"ty":"gs","o":{"a":0,"k":52},"w":{"a":0,"k":8},"lc":2,"lj":2,"bm":0,"t":1,
                   "g":{"p":3,"k":{"a":0,"k":[0,1,0,0,0.5,0,1,0,1,0,0,1]}},
                   "s":{"a":0,"k":[-50,-50]},"e":{"a":0,"k":[50,50]},"h":{"a":0,"k":0},"a":{"a":0,"k":0}},
                  {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},
                   "o":{"a":1,"k":[{"t":0,"s":[0],"e":[100]},{"t":90,"s":[100]}]}}
                ]}]
              }]
            }
        """.trimIndent()
        val document = TgsCodec.fromJson(json)
        val xml = AlightMotionXmlExporter.export(document).toString(Charsets.UTF_8)
        assertTrue("Gradient stroke must be emitted as an editable path-stroke", xml.contains("<path-stroke"))
        assertTrue("Gradient stroke must keep all three stops", xml.contains("stopCount=\"3\""))
        assertTrue("Nested group opacity must be serialized as keyframes", xml.contains("<opacity><kf"))

        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "fallback")
        val layer = imported.document.root.arr("layers")!!.items.single() as JsonObj
        val group = layer.arr("shapes")!!.items.single() as JsonObj
        val stroke = group.arr("it")!!.items.filterIsInstance<JsonObj>().single { it.string("ty") == "gs" }
        assertTrue("Gradient stroke must remain three-stop", stroke.obj("g")?.int("p") == 3)
        val frames = stroke.obj("o")?.arr("k")?.items.orEmpty()
        assertTrue("Combined group and stroke opacity keyframes must survive import", frames.size >= 2)
        val firstOpacity = ((frames.first() as JsonObj).arr("s")!!.items.first() as JsonNum).value.toDouble()
        assertTrue("The group starts transparent", firstOpacity == 0.0)
    }

}

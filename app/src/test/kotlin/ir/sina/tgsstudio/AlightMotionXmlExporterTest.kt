package ir.sina.tgsstudio

import ir.sina.tgsstudio.parser.TgsCodec
import ir.sina.tgsstudio.renderer.SceneBuilder
import org.junit.Assert.assertEquals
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
    fun roundTripsRadialGradientWithEveryColorAndOpacityStop() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":180,"w":512,"h":512,"nm":"Gradient round trip",
              "layers":[{"ty":4,"ind":1,"nm":"Gradient shape","ip":0,"op":180,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[{"ty":"gr","it":[
                  {"ty":"rc","s":{"a":0,"k":[200,160]},"p":{"a":0,"k":[0,0]},"r":{"a":0,"k":0}},
                  {"ty":"gf","t":2,"h":{"a":0,"k":25},"a":{"a":0,"k":45},
                    "s":{"a":0,"k":[-80,10]},"e":{"a":0,"k":[90,120]},"o":{"a":0,"k":65},
                    "g":{"p":3,"k":{"a":0,"k":[0,1,0,0,0.5,0,1,0,1,0,0,1,0,1,0.4,0.3,1,0.9]}}},
                  {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                ]}]}]
            }
        """.trimIndent()
        val document = TgsCodec.fromJson(json)
        val xml = AlightMotionXmlExporter.export(document).toString(Charsets.UTF_8)
        assertTrue("Radial gradient type must be preserved", xml.contains("type=\"radial\""))
        assertTrue("All three color stops must be exported", Regex("<stop ").findAll(xml).count() == 3)
        assertTrue("Opacity stops must be exported independently", Regex("<opacityStop ").findAll(xml).count() == 3)

        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "fallback")
        val layer = imported.document.root.arr("layers")!!.items.filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>().single()
        val group = layer.arr("shapes")!!.items.filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>().single()
        val gradient = group.arr("it")!!.items.filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>().single { it.string("ty") == "gf" }
        assertEquals(2, gradient.int("t"))
        assertEquals(65.0, gradient.obj("o")!!.double("k")!!, 0.0001)
        val gradientData = gradient.obj("g")!!
        assertEquals(3, gradientData.int("p"))
        val packed = gradientData.obj("k")!!.arr("k")!!.items.map { (it as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble() }
        assertEquals(18, packed.size)
        assertEquals(listOf(0.0, 0.5, 1.0), listOf(packed[0], packed[4], packed[8]))
        assertEquals(0.4, packed[14], 0.0001)
        assertEquals(0.3, packed[15], 0.0001)
        assertEquals(listOf(-80.0, 10.0), gradient.obj("s")!!.arr("k")!!.items.map { (it as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble() })
        assertEquals(listOf(90.0, 120.0), gradient.obj("e")!!.arr("k")!!.items.map { (it as ir.sina.tgsstudio.document.json.JsonNum).value.toDouble() })
    }
    
    @Test
    fun exportsAllFirstFrameStopsFromAnimatedGradients() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":180,"w":512,"h":512,"nm":"Animated gradient",
              "layers":[{"ty":4,"ind":1,"nm":"Animated gradient","ip":0,"op":180,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[{"ty":"gf","t":1,"s":{"a":0,"k":[0,0]},"e":{"a":0,"k":[100,0]},
                  "g":{"p":3,"k":{"a":1,"k":[
                    {"t":0,"s":[0,1,0,0,0.5,0,1,0,1,0,0,1],"e":[0,0,1,0,0.5,1,0,0,1,0,0,1]},
                    {"t":90,"s":[0,0,1,0,0.5,1,0,0,1,0,1,0]}
                  ]}}}]}
              ]
            }
        """.trimIndent()
        val document = TgsCodec.fromJson(json)
        val xml = AlightMotionXmlExporter.export(document).toString(Charsets.UTF_8)
        assertTrue("Animated gradients must retain all first-frame colour stops", Regex("<stop ").findAll(xml).count() == 3)
        assertTrue("The first stop colour must come from the source keyframe", xml.contains("#FFFF0000"))
        assertTrue("The middle stop colour must come from the source keyframe", xml.contains("#FF00FF00"))
        assertTrue("The final stop colour must come from the source keyframe", xml.contains("#FF0000FF"))
    }

    @Test
    fun appliesNestedGroupPivotAndTransformToRectangleAndEllipseGeometry() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":180,"w":512,"h":512,"nm":"Primitive group transform",
              "layers":[{"ty":4,"ind":1,"nm":"Transformed primitives","ip":0,"op":180,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[
                  {"ty":"gr","it":[
                    {"ty":"rc","s":{"a":0,"k":[100,50]},"p":{"a":0,"k":[0,0]},"r":{"a":0,"k":0}},
                    {"ty":"tr","a":{"a":0,"k":[10,5]},"p":{"a":0,"k":[100,50]},"s":{"a":0,"k":[200,200]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                  ]},
                  {"ty":"gr","it":[
                    {"ty":"el","s":{"a":0,"k":[40,20]},"p":{"a":0,"k":[0,0]}},
                    {"ty":"tr","a":{"a":0,"k":[10,5]},"p":{"a":0,"k":[100,50]},"s":{"a":0,"k":[200,200]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                  ]}
                ]}]}
        """.trimIndent()
        val document = TgsCodec.fromJson(json)
        val xml = AlightMotionXmlExporter.export(document).toString(Charsets.UTF_8)
        assertTrue("Rectangle geometry must include the transformed top-left pivot coordinate", xml.contains("M -20.000000,-10.000000"))
        assertTrue("Ellipse geometry must include the transformed top-center coordinate", xml.contains("M 80.000000,20.000000"))
        assertEquals("Both primitives must be exported as transformed paths", 2, Regex("<path d=").findAll(xml).count())
    }


    @Test
    fun preservesNestedGroupOpacityForSolidGradientAndStrokePaints() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":180,"w":512,"h":512,"nm":"Group opacity regression",
              "layers":[{"ty":4,"ind":1,"nm":"Group opacity","ip":0,"op":180,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[
                  {"ty":"gr","it":[
                    {"ty":"rc","s":{"a":0,"k":[40,40]},"p":{"a":0,"k":[0,0]},"r":{"a":0,"k":0}},
                    {"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100}},
                    {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":50}}
                  ]},
                  {"ty":"gr","it":[
                    {"ty":"rc","s":{"a":0,"k":[40,40]},"p":{"a":0,"k":[50,0]},"r":{"a":0,"k":0}},
                    {"ty":"gf","t":2,"s":{"a":0,"k":[0,0]},"e":{"a":0,"k":[40,0]},"o":{"a":0,"k":80},
                      "g":{"p":2,"k":{"a":0,"k":[0,0,1,0,1,0,0,1]} }},
                    {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":50}}
                  ]},
                  {"ty":"gr","it":[
                    {"ty":"rc","s":{"a":0,"k":[40,40]},"p":{"a":0,"k":[100,0]},"r":{"a":0,"k":0}},
                    {"ty":"st","c":{"a":0,"k":[0,1,0,1]},"o":{"a":0,"k":60},"w":{"a":0,"k":5},"lc":2,"lj":2},
                    {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":50}}
                  ]}
                ]}]}
        """.trimIndent()
        val document = TgsCodec.fromJson(json)
        val xml = AlightMotionXmlExporter.export(document).toString(Charsets.UTF_8)
        assertTrue("Solid fill alpha must include parent group opacity", xml.contains("<fillColor value=\"#7FFF0000\"/>"))
        assertTrue("Gradient opacity must include parent group opacity", xml.contains("opacity=\"40.000000\""))
        assertTrue("Stroke alpha must include parent group opacity", xml.contains("<color value=\"#4C00FF00\"/>"))
    }

}

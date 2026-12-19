package ir.sina.tgsstudio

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
                  {"ty":"gf","t":2,"r":1,"o":{"a":0,"k":100},"g":{"p":3,"k":{"a":0,"k":[0,1,0,0,1,0.5,0,1,0,1,0,0,1]}},"s":{"a":0,"k":[12,24]},"e":{"a":0,"k":[90,24]},"h":{"a":0,"k":0},"a":{"a":0,"k":0}},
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
}

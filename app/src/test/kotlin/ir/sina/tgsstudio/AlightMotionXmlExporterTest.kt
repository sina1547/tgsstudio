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
    fun preservesIndependentFillStrokeAndGradientOpacity() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,"nm":"Paint opacity regression",
              "layers":[
                {
                  "ty":4,"ind":1,"nm":"Fill","ip":0,"op":60,
                  "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[100,100]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                  "shapes":[{"ty":"gr","it":[
                    {"ty":"rc","s":{"a":0,"k":[80,80]},"p":{"a":0,"k":[0,0]},"r":{"a":0,"k":0}},
                    {"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":50},"r":1},
                    {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                  ]}]
                },
                {
                  "ty":4,"ind":2,"nm":"Stroke","ip":0,"op":60,
                  "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[200,100]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                  "shapes":[{"ty":"gr","it":[
                    {"ty":"sh","ks":{"a":0,"k":{"i":[[0,0],[0,0]],"o":[[0,0],[0,0]],"v":[[-30,-30],[30,30]],"c":false}}},
                    {"ty":"st","c":{"a":0,"k":[0,1,0,1]},"o":{"a":0,"k":25},"w":{"a":0,"k":8},"lc":2,"lj":2},
                    {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                  ]}]
                },
                {
                  "ty":4,"ind":3,"nm":"Gradient","ip":0,"op":60,
                  "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[300,100]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                  "shapes":[{"ty":"gr","it":[
                    {"ty":"sh","ks":{"a":0,"k":{"i":[[0,0],[0,0]],"o":[[0,0],[0,0]],"v":[[-30,-30],[30,30]],"c":false}}},
                    {"ty":"gf","t":1,"o":{"a":0,"k":50},"s":{"a":0,"k":[0,0]},"e":{"a":0,"k":[60,0]},"g":{"p":2,"k":{"a":0,"k":[0,1,0,0,1,0,0,1,0,0.5,1,0.25]}}},
                    {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                  ]}]
                }
              ]
            }
        """.trimIndent()
        val document = TgsCodec.fromJson(json)
        val xml = AlightMotionXmlExporter.export(document).toString(Charsets.UTF_8)

        assertTrue("Fill opacity must be multiplied into the fill alpha", xml.contains("<fillColor value=\"#80ff0000\"/>"))
        assertTrue("Stroke opacity must be multiplied into the stroke alpha", xml.contains("<color value=\"#4000ff00\"/>"))
        assertTrue("Gradient alpha stops and fill opacity must both be retained",
            xml.contains("stops=\"0.000000:#40ff0000;1.000000:#200000ff\""))
    }

}

package ir.sina.tgsstudio

import ir.sina.tgsstudio.parser.TgsCodec
import ir.sina.tgsstudio.renderer.SceneBuilder
import org.junit.Assert.assertTrue
import org.junit.Test

class AlightMotionXmlExporterTest {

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
        val xml = AlightMotionXmlExporter.export(TgsCodec.fromJson(json)).toString(Charsets.UTF_8)
        assertTrue("Parented TGS layers must opt into Lottie anchor semantics", xml.contains("parent=\"1\" lottieParentTransform=\"true\""))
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
}

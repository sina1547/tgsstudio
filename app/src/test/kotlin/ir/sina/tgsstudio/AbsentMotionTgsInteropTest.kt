package ir.sina.tgsstudio

import ir.sina.tgsstudio.parser.TgsCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AbsentMotionTgsInteropTest {
    @Test
    fun roundTripsNativeProjectXmlThroughTelegramTgsWithoutLaunchingAnEditor() {
        val projectXml = """
            <scene title="Native TGS round trip" width="512" height="512" fps="30" totalTime="1200">
              <shape id="1" label="Editable vector" s=".rect" fillType="color">
                <transform>
                  <location value="256,256,0"/>
                  <rotation value="12"/>
                </transform>
                <fillColor value="#FFFF4400"/>
                <property name="size" type="vec2" value="120,80"/>
              </shape>
            </scene>
        """.trimIndent().toByteArray()

        val exported = AbsentMotionTgsInterop.fromAbsentMotionProject(projectXml, "Round trip")
        assertTrue(exported.tgsBytes.isNotEmpty())
        assertEquals(1, exported.importedLayers)

        val imported = AbsentMotionTgsInterop.toAbsentMotionProject(exported.tgsBytes, "Round trip")
        val convertedXml = imported.projectXml.toString(Charsets.UTF_8)
        assertTrue(convertedXml.contains("<shape"))
        assertTrue(convertedXml.contains("Editable vector"))
        assertEquals(1, imported.importedLayers)
    }

    @Test
    fun rejectsEmptyOrOversizedPayloadsBeforeConversion() {
        val emptyError = runCatching { AbsentMotionTgsInterop.toAbsentMotionProject(byteArrayOf()) }.exceptionOrNull()
        assertTrue(emptyError is IllegalArgumentException)

        val xmlError = runCatching { AbsentMotionTgsInterop.fromAbsentMotionProject(byteArrayOf()) }.exceptionOrNull()
        assertTrue(xmlError is IllegalArgumentException)
    }

    @Test
    fun exportsNestedLottiePathCoordinatesAndAnimatedBezierContours() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,
              "layers":[{
                "ty":4,"ind":1,"nm":"Vector paths","ip":0,"op":60,
                "ks":{"a":0,"k":{"a":[0,0],"p":[256,256],"s":[100,100],"r":0,"o":100}},
                "shapes":[{
                  "ty":"gr","nm":"Nested group","it":[
                    {"ty":"sh","nm":"Animated path","ks":{"a":1,"k":[
                      {"t":0,"s":[{"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]],"v":[[0,0],[10,0],[10,10]],"c":true}],"o":{"x":0.333,"y":0},"i":{"x":0.667,"y":1}},
                      {"t":60,"s":[{"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]],"v":[[0,0],[20,0],[20,20]],"c":true}],"i":{"x":0.667,"y":1}}
                    ]}},
                    {"ty":"sh","nm":"Static path","ks":{"a":0,"k":{"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]],"v":[[30,30],[40,30],[40,40]],"c":true}}},
                    {"ty":"fl","c":{"a":0,"k":[1,0,0,1]}},
                    {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[100,50]},"s":{"a":0,"k":[200,100]},"r":{"a":0,"k":90},"o":{"a":0,"k":100}}
                  ]
                }]
              }]
            }
        """.trimIndent()

        val document = TgsCodec.fromJson(json)
        val xml = AlightMotionXmlExporter.export(document).toString(Charsets.UTF_8)
        assertTrue("Animated path must be serialized as an editable contour", xml.contains("<contour"))
        assertTrue("Static nested x/y arrays must become SVG path data", xml.contains("<path d=") && xml.contains("M 70.000000 110.000000"))
        assertTrue("Bezier easing must survive path conversion", xml.contains("cubicBezier 0.333 0.0 0.667 1.0"))

        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "Path regression")
        assertEquals(1, imported.document.layers.size)
        assertTrue("Both static and animated paths must remain in the imported scene", imported.document.stats().shapeItems >= 4)
        assertTrue("Animated path keyframes must survive XML re-import", imported.document.stats().keyframes >= 2)
    }

    @Test
    fun exportsAndReimportsParentLinksVisibilityAndLayerStackOrder() {
        val json = """
            {
              "v":"5.7.0","fr":30,"ip":0,"op":30,"w":512,"h":512,
              "layers":[
                {"ty":3,"ind":20,"nm":"Child","parent":10,"hd":true,"ip":0,"op":30,
                 "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}},
                {"ty":3,"ind":10,"nm":"Parent","ip":0,"op":30,
                 "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}}
              ]
            }
        """.trimIndent()
        val xml = AlightMotionXmlExporter.export(TgsCodec.fromJson(json)).toString(Charsets.UTF_8)
        assertTrue("Parent index must be written to the source XML", xml.contains("parent=\"10\""))
        assertTrue("Hidden state must be written to the source XML", xml.contains("hidden=\"true\""))
        assertTrue("XML siblings must be serialized bottom-to-top", xml.indexOf("id=\"10\"") < xml.indexOf("id=\"20\""))

        val imported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "Hierarchy regression").document
        assertEquals(2, imported.layers.size)
        assertEquals(2, imported.layers.first().parentIndex)
        assertTrue(imported.layers.first().hidden)
        assertEquals("Parent", imported.layers.last().name)
    }
}

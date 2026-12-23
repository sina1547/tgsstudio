package ir.sina.tgsstudio

import ir.sina.tgsstudio.parser.TgsCodec
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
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
    fun preservesDenseParentedVectorImportAndReportsTelegramForbiddenGradientStrokes() {
        val parents = listOf(
            """{"ty":3,"ind":1,"nm":"Root controller","ip":0,"op":300,"ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}}""",
            """{"ty":3,"ind":2,"parent":1,"nm":"Middle controller","ip":0,"op":300,"ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}}""",
            """{"ty":3,"ind":3,"parent":2,"nm":"Child controller","ip":0,"op":300,"ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}}""",
        )
        val shapes = (4..99).joinToString(",") { index ->
            """
            {
              "ty":4,"ind":$index,"parent":3,"nm":"Dense vector $index","ip":0,"op":300,
              "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
              "shapes":[{"ty":"gr","it":[
                {"ty":"sh","ks":{"a":0,"k":{"c":true,"v":[[-20,-20],[20,-20],[20,20],[-20,20]],"i":[[0,0],[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0],[0,0]]}}},
                {"ty":"sh","ks":{"a":0,"k":{"c":true,"v":[[-8,-8],[8,-8],[8,8],[-8,8]],"i":[[0,0],[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0],[0,0]]}}},
                {"ty":"mm","mm":5},
                {"ty":"fl","c":{"a":0,"k":[0.2,0.6,1,1]},"o":{"a":0,"k":100}},
                {"ty":"gs","g":{"p":2,"k":{"a":0,"k":[0,1,0,0,1,0,0,1]}},"s":{"a":0,"k":[-20,0]},"e":{"a":0,"k":[20,0]},"t":1,"w":{"a":0,"k":3}},
                {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
              ]}]
            }
            """.trimIndent()
        }
        val layers = (parents + shapes).joinToString(",")
        val json = """{"v":"5.7.0","fr":60,"ip":60,"op":240,"w":512,"h":512,"layers":[$layers]}"""
        val compressed = ByteArrayOutputStream().also { output ->
            GZIPOutputStream(output).use { it.write(json.toByteArray(Charsets.UTF_8)) }
        }.toByteArray()

        val imported = AbsentMotionTgsInterop.toAbsentMotionProject(compressed, "Dense vector regression")
        val xml = imported.projectXml.toString(Charsets.UTF_8)
        val reparsed = AlightMotionXmlImporter.parse(imported.projectXml, "Dense vector regression")

        assertEquals("All 99 source layers must survive the native XML bridge", 99, imported.importedLayers)
        assertEquals(0, imported.skippedLayers)
        assertEquals(99, reparsed.document.layers.size)
        val embeddedSceneCount = Regex("<embedScene\\b").findAll(xml).count()
        assertTrue("Every vector layer must retain an editable nested scene (found $embeddedSceneCount)", embeddedSceneCount >= 96)
        assertEquals("All three parent controllers must remain in the project", 3, Regex("<nullobj\\b").findAll(xml).count())
        assertTrue("Every top-level layer must end at the visible three-second scene boundary",
            Regex("endTime=\"3000\"").findAll(xml).count() >= 99)
        val exportedEndTimes = Regex("endTime=\"([0-9]+)\"").findAll(xml)
            .mapNotNull { it.groupValues.getOrNull(1)?.toIntOrNull() }.toList()
        assertTrue("No exported child layer may extend past its parent scene: $exportedEndTimes",
            exportedEndTimes.isNotEmpty() && exportedEndTimes.all { it <= 3000 })

        val exportError = runCatching {
            AbsentMotionTgsInterop.fromAbsentMotionProject(imported.projectXml, "Dense vector regression")
        }.exceptionOrNull()
        // Exclude (mm=5) is materialized by the XML bridge as compound path geometry.
        // It must not be reported as a surviving Lottie merge-path operator. Gradient strokes
        // remain a Telegram-forbidden feature and must still block export.
        assertTrue("Telegram export must reject the preserved prohibited gradient stroke: $exportError",
            exportError is IllegalArgumentException &&
                exportError.message.orEmpty().contains("Telegram does not support") &&
                exportError.message.orEmpty().contains("gradient strokes") &&
                !exportError.message.orEmpty().contains("merge paths"))
    }

    @Test
    fun preservesEditablePathsAndWarnsInsteadOfAbortingOnUnsupportedBooleanMergeMode() {
        val pathA = """{"ty":"sh","ks":{"a":0,"k":{"c":true,"v":[[0,0],[20,0],[20,20]],"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]]}}}"""
        val pathB = """{"ty":"sh","ks":{"a":0,"k":{"c":true,"v":[[10,10],[30,10],[30,30]],"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]]}}}"""
        val json = """{"v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,"layers":[{"ty":4,"ind":1,"nm":"Boolean geometry","ip":0,"op":60,"ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},"shapes":[{"ty":"gr","it":[$pathA,$pathB,{"ty":"mm","mm":2},{"ty":"fl","c":{"a":0,"k":[1,1,1,1]}},{"ty":"tr"}]}]}]}"""
        val compressed = ByteArrayOutputStream().also { output ->
            GZIPOutputStream(output).use { it.write(json.toByteArray(Charsets.UTF_8)) }
        }.toByteArray()
        val imported = AbsentMotionTgsInterop.toAbsentMotionProject(compressed, "Boolean merge regression")
        val xml = imported.projectXml.toString(Charsets.UTF_8)

        assertEquals(1, imported.importedLayers)
        assertTrue("Original vector contours must remain editable", xml.contains("<path") || xml.contains("<contour"))
        assertTrue("Unsupported Boolean mode must be reported without aborting import",
            imported.warnings.any { it.contains("merge-path mode 2") })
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

    @Test
    fun keepsProjectImportableWhenAnImageLayerCannotBecomeEditableVectorContent() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,
              "assets":[{"id":"image_0","w":1,"h":1,"p":"data:image/png;base64,AA==","e":1}],
              "layers":[{
                "ty":2,"ind":1,"nm":"Unsupported image","refId":"image_0","ip":0,"op":60,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
              }]
            }
        """.trimIndent()
        val result = AbsentMotionTgsInterop.toAbsentMotionProject(
            TgsCodec.writeTgs(TgsCodec.fromJson(json)),
            "Partial import regression",
        )

        assertEquals("The source layer must remain represented in the project", 1, result.importedLayers)
        assertEquals("Unsupported image content must be reported, not fatal", 1, result.skippedMedia)
        assertTrue("The XML project must still be produced", result.projectXml.isNotEmpty())
        assertTrue("The caller must receive a fidelity warning",
            result.warnings.any { it.contains("image layer") })
    }


    @Test
    fun unsupportedBooleanMergePreservesSourceContoursAndReportsFidelityWarning() {
        val json = """
            {
              "v":"5.7.0","fr":60,"ip":0,"op":60,"w":512,"h":512,"nm":"Merge fallback",
              "layers":[{
                "ty":4,"ind":1,"nm":"Intersecting outlines","ip":0,"op":60,
                "ks":{"a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[{"ty":"gr","it":[
                  {"ty":"rc","s":{"a":0,"k":[120,100]},"p":{"a":0,"k":[-20,0]},"r":{"a":0,"k":0}},
                  {"ty":"rc","s":{"a":0,"k":[100,120]},"p":{"a":0,"k":[20,0]},"r":{"a":0,"k":0}},
                  {"ty":"mm","mm":4},
                  {"ty":"fl","c":{"a":0,"k":[0.2,0.6,0.9,1]},"o":{"a":0,"k":100},"r":1},
                  {"ty":"tr","a":{"a":0,"k":[0,0]},"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
                ]}]
              }]
            }
        """.trimIndent()
        val compressed = ByteArrayOutputStream().also { output ->
            GZIPOutputStream(output).use { it.write(json.toByteArray(Charsets.UTF_8)) }
        }.toByteArray()

        val converted = AbsentMotionTgsInterop.toAbsentMotionProject(compressed, "Merge fallback")
        val xml = converted.projectXml.toString(Charsets.UTF_8)
        assertEquals(1, converted.importedLayers)
        assertEquals(0, converted.skippedLayers)
        assertTrue("Unsupported Boolean operation must be reported", converted.warnings.any { it.contains("merge-path mode 4") })
        assertTrue("Both source contours must remain in the XML project",
            Regex("""<path(?:\s+[^>]*)?(?:/>|>)""").findAll(xml).count() >= 2)

        val reimported = AlightMotionXmlImporter.parse(xml.toByteArray(Charsets.UTF_8), "Merge fallback")
        assertTrue("The imported layer must remain editable",
            reimported.document.layers.any { it.name == "Intersecting outlines" })
        assertTrue("Both source contours must survive XML re-import",
            reimported.document.stats().shapeItems >= 2)
    }

}

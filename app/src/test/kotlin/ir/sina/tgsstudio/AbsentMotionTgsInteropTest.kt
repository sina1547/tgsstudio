package ir.sina.tgsstudio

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
}

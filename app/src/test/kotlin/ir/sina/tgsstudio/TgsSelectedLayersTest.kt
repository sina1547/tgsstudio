package ir.sina.tgsstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TgsSelectedLayersTest {
    @Test fun onlyTheChosenLayerIsDrawnAndItsParentKeepsMovingIt() {
        fun shape(id: Int, extra: String = "") =
            """<shape id="$id" startTime="0" endTime="2000" fillType="color" s=".rect" $extra><transform><location value="100,100"/></transform><fillColor value="#FFFF0000"/><property name="size" type="vec2" value="50,50"/></shape>"""
        val project = """<scene width="512" height="512" fps="60" totalTime="2000">${shape(1)}${shape(2, "parent=\"1\"")}${shape(3)}</scene>"""

        val chosen = TgsMotionInterop.onlyLayers(project.toByteArray(), setOf("2")).decodeToString()

        assertEquals(1, Regex("<shape ").findAll(chosen).count())
        assertTrue(chosen.contains("<nullobj"))
        assertTrue(TgsMotionInterop.fromTgsMotionProject(chosen.toByteArray()).tgsBytes.isNotEmpty())
    }
}

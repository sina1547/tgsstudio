package ir.sina.tgsstudio

import ir.sina.tgsstudio.parser.TgsCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TgsNestedStyleTest {
    private val path = """{"ty":"sh","ks":{"a":0,"k":{"c":true,"v":[[0,0],[40,0],[40,40]],"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]]}}}"""
    private val radial = """{"ty":"gf","t":2,"s":{"a":0,"k":[0,0]},"e":{"a":0,"k":[40,0]},"o":{"a":0,"k":100},"g":{"p":2,"k":{"a":0,"k":[0,1,0,0,1,0,0,1]}}}"""

    private fun convert(layers: String, assets: String = "") =
        TgsMotionInterop.toTgsMotionProject(
            TgsCodec.writeTgs(TgsCodec.fromJson("""{"v":"5.5.2","tgs":1,"fr":60,"ip":0,"op":180,"w":512,"h":512,"assets":[$assets],"layers":[$layers]}""")),
        )

    @Test fun delayedPrecompKeepsRadialTypeAndEveryPath() {
        val child = """{"ty":4,"ind":1,"ip":0,"op":180,"st":0,"ks":{},"shapes":[{"ty":"gr","it":[$path,$path,$radial]}]}"""
        val xml = convert(
            """{"ty":0,"ind":1,"refId":"c","w":512,"h":512,"ip":0,"op":180,"st":60,"ks":{}}""",
            """{"id":"c","layers":[$child]}""",
        ).projectXml.decodeToString()
        assertTrue(xml.contains("""type="radial""""))
        assertEquals(2, Regex("<contour").findAll(xml).count())
        assertEquals(1, Regex("<path>").findAll(xml).count())
    }

    @Test fun emptyShapeLayerStaysAsAParent() {
        val result = convert("""{"ty":4,"ind":1,"ip":0,"op":180,"st":0,"ks":{},"shapes":[]}""")
        assertTrue(result.warnings.none { "skipped" in it })
    }
}

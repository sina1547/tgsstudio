package ir.sina.tgsstudio

import ir.sina.tgsstudio.parser.TgsCodec
import org.junit.Assert.assertEquals
import org.junit.Test

class TgsShapeGroupFidelityTest {
    private fun path(points: String) =
        """{"ty":"sh","ks":{"a":0,"k":{"c":true,"v":$points,"i":[[0,0],[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0],[0,0]]}}}"""

    private val outer = path("[[0,0],[100,0],[100,100],[0,100]]")
    private val hole = path("[[30,30],[30,70],[70,70],[70,30]]")
    private val fill = """{"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100},"r":1}"""
    private val transform = """{"ty":"tr","p":{"a":0,"k":[0,0]},"a":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}"""

    private fun group(items: String) = """{"ty":"gr","it":[$items,$transform]}"""

    private fun project(shapes: String): String {
        val layer = """{"ty":4,"ind":1,"nm":"L","ip":0,"op":180,"st":0,"ks":{"p":{"a":0,"k":[200,200,0]}},"shapes":[$shapes]}"""
        val source = TgsCodec.writeTgs(TgsCodec.fromJson("""{"v":"5.5.2","tgs":1,"fr":60,"ip":0,"op":180,"w":512,"h":512,"layers":[$layer]}"""))
        return TgsMotionInterop.toTgsMotionProject(source).projectXml.decodeToString()
    }

    private fun holes(xml: String) = Regex("""<contour[^>]*exclude="true"""").findAll(xml).count()

    @Test fun oppositeWindingStaysAHole() {
        assertEquals(1, holes(project(group("$outer,$hole,$fill"))))
    }

    @Test fun parentPaintKeepsGeometryInsideSubgroups() {
        val xml = project(group("${group(outer)},${group(hole)},$fill"))
        assertEquals(2, Regex("<contour").findAll(xml).count())
        assertEquals(1, holes(xml))
    }
}

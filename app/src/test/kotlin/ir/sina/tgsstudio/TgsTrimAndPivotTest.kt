package ir.sina.tgsstudio

import ir.sina.tgsstudio.document.json.JsonArr
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.parser.TgsCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TgsTrimAndPivotTest {
    private val path = """{"ty":"sh","ks":{"a":0,"k":{"c":false,"v":[[0,0],[100,0]],"i":[[0,0],[0,0]],"o":[[0,0],[0,0]]}}}"""
    private val stroke = """{"ty":"st","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100},"w":{"a":0,"k":8}}"""
    private val animated = """{"a":1,"k":[{"t":10,"s":[0],"o":{"x":[0.3],"y":[0]},"i":{"x":[0.7],"y":[1]}},{"t":50,"s":[100]}]}"""

    private fun source(shapes: String): ByteArray {
        val layer = """{"ty":4,"ind":1,"nm":"line","ip":0,"op":60,"st":0,"ks":{"p":{"a":0,"k":[100,100,0]}},"shapes":[$shapes]}"""
        return TgsCodec.writeTgs(TgsCodec.fromJson("""{"v":"5.5.2","tgs":1,"fr":60,"ip":0,"op":60,"w":512,"h":512,"layers":[$layer]}"""))
    }

    private fun collect(value: Any?, type: String, out: MutableList<JsonObj>) {
        if (value is JsonArr) value.items.forEach { collect(it, type, out) }
        if (value !is JsonObj) return
        if (value.string("ty") == type) out += value
        value.fields.values.forEach { collect(it, type, out) }
    }

    private fun roundTrip(bytes: ByteArray): List<JsonObj> {
        val project = TgsMotionInterop.toTgsMotionProject(bytes).projectXml
        val out = ArrayList<JsonObj>()
        collect(TgsCodec.read(TgsMotionInterop.fromTgsMotionProject(project).tgsBytes).root, "tm", out)
        return out
    }

    @Test fun layerLevelTrimWithANoOpCompanionKeepsItsKeyframes() {
        val full = """{"ty":"tm","s":{"a":0,"k":100},"e":{"a":0,"k":0},"o":{"a":0,"k":0},"m":1}"""
        val trim = """{"ty":"tm","s":{"a":0,"k":0},"e":$animated,"o":{"a":0,"k":0},"m":1}"""
        val trims = roundTrip(source("""{"ty":"gr","it":[$path,$stroke]},$trim,$full"""))

        assertEquals(1, trims.size)
        val times = trims.single().obj("e")!!.arr("k")!!.items.filterIsInstance<JsonObj>().map { Math.round(it.double("t")!!) }
        assertTrue(times.containsAll(listOf(10L, 50L)))
    }

    @Test fun staticOuterTrimNarrowsTheInnerOne() {
        fun trim(start: Int, end: Int) = """{"ty":"tm","s":{"a":0,"k":$start},"e":{"a":0,"k":$end},"o":{"a":0,"k":0},"m":1}"""
        val trims = roundTrip(source("""{"ty":"gr","it":[$path,${trim(0, 80)},$stroke]},${trim(50, 100)}"""))

        assertTrue(trims.single().obj("s")!!.fields["k"].toString().contains("40"))
        assertTrue(trims.single().obj("e")!!.fields["k"].toString().contains("80"))
    }

    @Test fun groupAnchorSurvivesTheRoundTrip() {
        val transform = """{"ty":"tr","p":{"a":0,"k":[30,40]},"a":{"a":0,"k":[10,20]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}"""
        val project = TgsMotionInterop.toTgsMotionProject(source("""{"ty":"gr","it":[{"ty":"gr","it":[$path,$stroke]},$transform]}""")).projectXml
        val json = TgsCodec.toJson(TgsCodec.read(TgsMotionInterop.fromTgsMotionProject(project).tgsBytes))

        assertTrue(Regex(""""a":\{"a":0,"k":\[266(\.0)?,276""").containsMatchIn(json))
    }
}

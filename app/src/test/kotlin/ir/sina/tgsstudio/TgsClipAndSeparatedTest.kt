package ir.sina.tgsstudio

import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.parser.TgsCodec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TgsClipAndSeparatedTest {
    private val rectangle = """[{"ty":"gr","it":[{"ty":"rc","p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[50,50]},"r":{"a":0,"k":0}},{"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100}}]}]"""

    private fun export(layers: String, assets: String = ""): Pair<String, String> {
        val source = TgsCodec.writeTgs(TgsCodec.fromJson("""{"v":"5.5.2","tgs":1,"fr":60,"ip":0,"op":60,"w":512,"h":512,"assets":[$assets],"layers":[$layers]}"""))
        val project = TgsMotionInterop.toTgsMotionProject(source).projectXml
        return project.decodeToString() to TgsCodec.toJson(TgsCodec.read(TgsMotionInterop.fromTgsMotionProject(project).tgsBytes))
    }

    @Test fun separatedPositionIsKept() {
        val position = """{"s":true,"x":{"a":0,"k":120},"y":{"a":0,"k":340}}"""
        val (xml, _) = export("""{"ty":4,"ind":1,"ip":0,"op":60,"st":0,"ks":{"p":$position},"shapes":$rectangle}""")

        assertTrue(Regex("""<location value="120(\.0+)?,340""").containsMatchIn(xml))
    }

    @Test fun nestedCompositionsAreNotClippedAtTheCanvasEdge() {
        val child = """{"ty":4,"ind":1,"ip":0,"op":60,"st":0,"ks":{},"shapes":$rectangle}"""
        val (_, json) = export(
            """{"ty":0,"ind":1,"refId":"c","w":512,"h":512,"ip":0,"op":60,"st":5,"ks":{"p":{"a":0,"k":[256,256]},"a":{"a":0,"k":[0,0]}}}""",
            """{"id":"c","layers":[$child]}""",
        )
        val nested = TgsCodec.fromJson(json).root.arr("layers")!!.items.filterIsInstance<JsonObj>().filter { it.int("ty") == 0 }

        assertFalse(nested.isEmpty())
        assertTrue(nested.all { it.int("w")!! > 512 && it.int("h")!! > 512 })
    }
}

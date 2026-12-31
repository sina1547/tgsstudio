package ir.sina.tgsstudio

import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.parser.TgsCodec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TgsTelegramShapeTest {
    @Test fun nestedLayersHaveASizeAndFramesAreWhole() {
        val moving = """{"a":1,"k":[{"t":58,"s":[0,0],"o":{"x":[0.3],"y":[0]},"i":{"x":[0.7],"y":[1]}},{"t":118,"s":[9,9]}]}"""
        val child = """{"ty":4,"ind":1,"ip":0,"op":119,"st":0,"ks":{"p":$moving},"shapes":[{"ty":"gr","it":[{"ty":"rc","p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[50,50]},"r":{"a":0,"k":0}},{"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100}}]}]}"""
        val parent = """{"ty":0,"ind":1,"refId":"c","w":512,"h":512,"ip":0,"op":119,"st":10,"ks":{}}"""
        val source = TgsCodec.writeTgs(TgsCodec.fromJson("""{"v":"5.5.2","tgs":1,"fr":60,"ip":0,"op":119,"w":512,"h":512,"assets":[{"id":"c","layers":[$child]}],"layers":[$parent]}"""))

        val project = TgsMotionInterop.toTgsMotionProject(source).projectXml
        val json = TgsCodec.toJson(TgsCodec.read(TgsMotionInterop.fromTgsMotionProject(project).tgsBytes))

        val exported = TgsCodec.fromJson(json).root
        val nested = (listOfNotNull(exported.arr("layers")) + exported.arr("assets")!!.items.filterIsInstance<JsonObj>().mapNotNull { it.arr("layers") })
            .flatMap { it.items.filterIsInstance<JsonObj>() }
            .filter { it.int("ty") == 0 }
        assertTrue(nested.all { it.int("w")!! >= 512 && it.int("h")!! >= 512 })
        assertFalse(Regex("\"(t|ip|op|st)\":\\d+\\.\\d").containsMatchIn(json))
        assertFalse(json.contains("sinaMatteSourceInd"))
    }
}

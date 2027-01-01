package ir.sina.tgsstudio

import ir.sina.tgsstudio.parser.TgsCodec
import org.junit.Assert.assertTrue
import org.junit.Test

class TgsParentAnimationTest {
    @Test fun parentKeyframesAfterTheParentIsHiddenStillDriveTheChild() {
        val shape = """[{"ty":"gr","it":[{"ty":"rc","p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[50,50]},"r":{"a":0,"k":0}},{"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100}}]}]"""
        val moving = """{"a":1,"k":[{"t":0,"s":[0,0],"o":{"x":[0.5],"y":[0.5]},"i":{"x":[0.5],"y":[0.5]}},{"t":80,"s":[400,0]}]}"""
        val parent = """{"ty":3,"ind":1,"ip":0,"op":20,"st":0,"ks":{"p":$moving}}"""
        val child = """{"ty":4,"ind":2,"parent":1,"ip":0,"op":100,"st":0,"ks":{},"shapes":$shape}"""
        val source = TgsCodec.writeTgs(TgsCodec.fromJson("""{"v":"5.5.2","tgs":1,"fr":60,"ip":0,"op":100,"w":512,"h":512,"layers":[$parent,$child]}"""))

        val project = TgsMotionInterop.toTgsMotionProject(source).projectXml
        val json = TgsCodec.toJson(TgsCodec.read(TgsMotionInterop.fromTgsMotionProject(project).tgsBytes))

        assertTrue(Regex(""""t":(79|80)\D""").containsMatchIn(json))
        assertTrue(json.contains("400"))
    }
}

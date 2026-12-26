package ir.sina.tgsstudio

import ir.sina.tgsstudio.parser.TgsCodec
import org.junit.Assert.assertTrue
import org.junit.Test

class TgsPrecompPivotTest {
    @Test fun precompAnchorIsWrittenRelativeToTheSceneCentreAndRestored() {
        val transform = """{"p":{"a":0,"k":[256,256,0]},"a":{"a":0,"k":[256,256,0]},"s":{"a":0,"k":[100,100,100]}}"""
        val child = """{"ty":4,"ind":1,"ip":0,"op":60,"st":0,"ks":{"p":{"a":0,"k":[0,0,0]}},"shapes":[{"ty":"gr","it":[{"ty":"rc","p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[50,50]},"r":{"a":0,"k":0}},{"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100}}]}]}"""
        val parent = """{"ty":0,"ind":1,"refId":"c","w":512,"h":512,"ip":0,"op":60,"st":0,"ks":$transform}"""
        val source = TgsCodec.writeTgs(TgsCodec.fromJson("""{"v":"5.5.2","tgs":1,"fr":60,"ip":0,"op":60,"w":512,"h":512,"assets":[{"id":"c","layers":[$child]}],"layers":[$parent]}"""))

        val project = TgsMotionInterop.toTgsMotionProject(source).projectXml
        assertTrue(Regex("""<pivot value="0(\.0+)?,0(\.0+)?""").containsMatchIn(project.decodeToString()))

        val exported = TgsCodec.toJson(TgsCodec.read(TgsMotionInterop.fromTgsMotionProject(project).tgsBytes))
        assertTrue(Regex(""""a":\{"a":0,"k":\[256(\.0)?,256""").containsMatchIn(exported))
    }
}

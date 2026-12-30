package ir.sina.tgsstudio

import ir.sina.tgsstudio.parser.TgsCodec
import org.junit.Assert.assertTrue
import org.junit.Test

class TgsMissingPositionTest {
    @Test fun layerWithoutAPositionIsWrittenAtZeroNotAtTheCanvasCentre() {
        val layer = """{"ty":4,"ind":1,"ip":0,"op":60,"st":0,"ks":{"o":{"a":0,"k":66}},"shapes":[{"ty":"gr","it":[{"ty":"rc","p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[50,50]},"r":{"a":0,"k":0}},{"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100}}]}]}"""
        val source = TgsCodec.writeTgs(TgsCodec.fromJson("""{"v":"5.5.2","tgs":1,"fr":60,"ip":0,"op":60,"w":512,"h":512,"layers":[$layer]}"""))

        val xml = TgsMotionInterop.toTgsMotionProject(source).projectXml.decodeToString()

        assertTrue(Regex("""<location value="0(\.0+)?,0(\.0+)?""").containsMatchIn(xml))
    }
}

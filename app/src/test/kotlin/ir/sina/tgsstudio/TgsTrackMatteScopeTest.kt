package ir.sina.tgsstudio

import ir.sina.tgsstudio.parser.TgsCodec
import org.junit.Assert.assertEquals
import org.junit.Test

class TgsTrackMatteScopeTest {
    @Test fun onlyTheMatteSourceIsMarkedAsScopedToItsTarget() {
        fun layer(index: Int, extra: String) =
            """{"ty":4,"ind":$index,"ip":0,"op":60,"st":0,$extra"ks":{},"shapes":[{"ty":"gr","it":[{"ty":"rc","p":{"a":0,"k":[256,256]},"s":{"a":0,"k":[50,50]},"r":{"a":0,"k":0}},{"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100}}]}]}"""
        val layers = listOf(layer(1, "\"td\":1,"), layer(2, "\"tt\":1,"), layer(3, "")).joinToString(",")
        val source = TgsCodec.writeTgs(TgsCodec.fromJson("""{"v":"5.5.2","tgs":1,"fr":60,"ip":0,"op":60,"w":512,"h":512,"layers":[$layers]}"""))

        val xml = TgsMotionInterop.toTgsMotionProject(source).projectXml.decodeToString()

        assertEquals(1, Regex("trackMatte=\"true\"").findAll(xml).count())
    }
}

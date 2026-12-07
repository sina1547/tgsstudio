package ir.sina.tgsstudio.ui

import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test

class LottieExportSanitizerTest {
    @Test
    fun removesPrivateAudioLayersFromRootAndNestedPrecompositionsWithoutMutatingSource() {
        val source = JsonParser.parse(
            """{"v":"5.7.4","fr":60,"ip":0,"op":60,"w":512,"h":512,
                "layers":[{"ty":6,"ind":1,"nm":"Audio"},{"ty":4,"ind":2,"nm":"Shape"}],
                "assets":[{"id":"precomp_1","w":512,"h":512,
                    "layers":[{"ty":6,"ind":1,"nm":"Nested audio"},{"ty":4,"ind":2,"nm":"Nested shape"}]}]}"""
        ) as JsonObj

        val renderRoot = sanitizeLottieExportRoot(source)
        val rootLayers = renderRoot.arr("layers")!!
        val nestedLayers = renderRoot.arr("assets")!!.items
            .filterIsInstance<JsonObj>().single().arr("layers")!!

        assertEquals(1, rootLayers.items.size)
        assertEquals(4, (rootLayers.items.single() as JsonObj).int("ty"))
        assertEquals(1, nestedLayers.items.size)
        assertEquals(4, (nestedLayers.items.single() as JsonObj).int("ty"))
        assertEquals(2, source.arr("layers")!!.items.size)
        assertEquals(2, (source.arr("assets")!!.items.single() as JsonObj).arr("layers")!!.items.size)
        assertNotSame(source, renderRoot)
    }
}

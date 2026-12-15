package ir.sina.tgsstudio.ui

import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Test

class LottieFrameRendererTest {
    @Test fun normalizesStableMatteSourceToImmediatelyPrecedeTarget() {
        val root = JsonParser.parse(
            """{"layers":[
                {"ind":1,"td":1,"nm":"matte"},
                {"ind":2,"nm":"unrelated"},
                {"ind":3,"tt":1,"sinaMatteSourceInd":1,"nm":"target"}
            ]}"""
        ) as JsonObj

        val normalized = normalizeTrackMatteOrder(root)
        val layers = normalized.arr("layers")!!.items.filterIsInstance<JsonObj>()
        assertEquals(listOf(2, 1, 3), layers.map { it.int("ind") })
        assertEquals(1, layers[2].int("tt"))
        assertEquals(1, layers[1].int("td"))
    }

    @Test fun normalizesTrackMattesInsideNestedCompositions() {
        val root = JsonParser.parse(
            """{"assets":[{"id":"precomp","layers":[
                {"ind":11,"td":1},
                {"ind":10},
                {"ind":12,"tt":3,"sinaMatteSourceInd":11}
            ]}]}"""
        ) as JsonObj

        val normalized = normalizeTrackMatteOrder(root)
        val layers = normalized.arr("assets")!!.items.filterIsInstance<JsonObj>()
            .single().arr("layers")!!.items.filterIsInstance<JsonObj>()
        assertEquals(listOf(10, 11, 12), layers.map { it.int("ind") })
    }
}

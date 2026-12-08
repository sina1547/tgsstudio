package ir.sina.tgsstudio.renderer

import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ImageLayerSceneTest {
    @Test
    fun embeddedJpegAssetIsPreservedAsAnImageLayerPayload() {
        val root = JsonParser.parse(
            """{"v":"5.5.2","fr":30,"ip":0,"op":30,"w":320,"h":240,
                "assets":[{"id":"jpeg_1","w":160,"h":90,"u":"","p":"data:image/jpeg;base64,aGVsbG8=","e":1}],
                "layers":[{"ind":1,"ty":2,"nm":"JPEG","refId":"jpeg_1",
                    "ks":{"o":{"a":0,"k":100},"r":{"a":0,"k":0},"p":{"a":0,"k":[160,120,0]},
                         "a":{"a":0,"k":[80,45,0]},"s":{"a":0,"k":[100,100,100]}},
                    "ip":0,"op":30,"st":0,"sw":160,"sh":90}] }"""
        ) as JsonObj
        val scene = SceneBuilder(LottieDocument(root)).build(0.0)
        val image = scene.layers.single()
        assertEquals("data:image/jpeg;base64,aGVsbG8=", image.imageData)
        assertEquals(160, image.imageWidth)
        assertEquals(90, image.imageHeight)
        assertTrue(scene.hasDrawableContent())
    }

    @Test
    fun embeddedRasterAssetIsAvailableToTheNativeSceneDrawer() {
        val root = JsonParser.parse(
            """{"v":"5.5.2","fr":30,"ip":0,"op":30,"w":320,"h":240,
                "assets":[{"id":"image_1","w":80,"h":40,"u":"","p":"data:image/png;base64,aGVsbG8=","e":1}],
                "layers":[{"ind":1,"ty":2,"nm":"Raster","refId":"image_1",
                    "ks":{"o":{"a":0,"k":100},"r":{"a":0,"k":0},"p":{"a":0,"k":[160,120,0]},
                         "a":{"a":0,"k":[40,20,0]},"s":{"a":0,"k":[100,100,100]}},
                    "ip":0,"op":30,"st":0,"sw":80,"sh":40}] }"""
        ) as JsonObj
        val scene = SceneBuilder(LottieDocument(root)).build(0.0)
        assertTrue(scene.unsupported.isEmpty())
        val image = scene.layers.single()
        assertEquals("data:image/png;base64,aGVsbG8=", image.imageData)
        assertEquals(80, image.imageWidth)
        assertEquals(40, image.imageHeight)
    }
}

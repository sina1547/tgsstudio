package ir.sina.tgsstudio.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonParser
import org.junit.Test

class FrameContentTest {
    @Test
    fun transparentExportTreatsOnlyNonZeroAlphaAsVisible() {
        assertFalse(hasVisiblePixels(intArrayOf(0x00000000, 0x00ffffff), 2, null))
        assertTrue(hasVisiblePixels(intArrayOf(0x00000000, 0x01000000), 2, null))
    }

    @Test
    fun opaqueExportIgnoresBackgroundAndFindsDifferentPixels() {
        val background = 0xff000000.toInt()
        assertFalse(hasVisiblePixels(intArrayOf(background, background), 2, background))
        assertTrue(hasVisiblePixels(intArrayOf(background, 0xffffffff.toInt()), 2, background))
    }

    @Test
    fun emptyPixelBuffersAreNotVisible() {
        assertFalse(hasVisiblePixels(intArrayOf(), 0, null))
        assertFalse(hasVisiblePixels(intArrayOf(0xffffffff.toInt()), 0, null))
    }

    @Test
    fun rawTelegramTgsMetadataAloneKeepsNativeCanvasPreview() {
        val imported = LottieDocument(
            JsonParser.parse(
                """{"tgs":1,"v":"5.5.2","fr":60,"ip":60,"op":240,"w":512,"h":512,
                   "layers":[{"ty":4,"ind":1,"nm":"Shape","ip":0,"op":300,"shapes":[]}]}"""
            ) as JsonObj
        )
        assertFalse(requiresLottieRendererForImportedTgs(imported))
        assertFalse(requiresLottieRendererForCanvasPreview(imported, false))
    }

    @Test
    fun ordinaryLottieDocumentsKeepNativePreviewUnlessContentIsUnsupported() {
        val nativeProject = LottieDocument(
            JsonParser.parse(
                """{"v":"5.7.4","fr":60,"ip":0,"op":60,"w":512,"h":512,
                   "layers":[{"ty":4,"ind":1,"nm":"Native shape","ip":0,"op":60}]}"""
            ) as JsonObj
        )
        assertFalse(requiresLottieRendererForCanvasPreview(nativeProject, false))
        assertTrue(requiresLottieRendererForCanvasPreview(nativeProject, true))
    }

    @Test
    fun rawTelegramTgsMetadataDoesNotForceLottieWithoutImportedPrecomps() {
        val imported = LottieDocument(
            JsonParser.parse(
                """{"tgs":1,"v":"5.5.2","fr":60,"ip":60,"op":240,"w":512,"h":512,
                   "layers":[{"ty":4,"ind":1,"nm":"Shape","ip":0,"op":300,"shapes":[]}]}"""
            ) as JsonObj
        )
        assertFalse(requiresLottieRendererForImportedTgs(imported))
        assertFalse(requiresLottieRendererForCanvasPreview(imported, false))
    }

    @Test
    fun parentedLayersRemainAvailableAsACompleteTree() {
        val layers = (1..99).joinToString(",") { index ->
            val parent = when (index) {
                1, 2, 4, 6, 63, 99 -> null
                else -> if (index % 2 == 0) 63 else 99
            }
            val parentField = if (parent == null) "" else ",\"parent\":" + parent
            "{\"ind\":" + index + ",\"ty\":4,\"nm\":\"Layer " + index + "\"" + parentField + "}"
        }
        val document = LottieDocument(
            JsonParser.parse(
                """{"fr":60,"ip":0,"op":240,"w":512,"h":512,"layers":[$layers]}"""
            ) as JsonObj
        )
        fun count(nodes: List<ir.sina.tgsstudio.document.LayerNode>): Int =
            nodes.sumOf { 1 + count(it.children) }

        assertTrue(document.layers.size == 99)
        assertTrue(document.layerTree().size == 6)
        assertTrue(count(document.layerTree()) == 99)
    }

    @Test
    fun importedTgsPrecompositionsUseTheLottieRenderer() {
        val imported = LottieDocument(
            JsonParser.parse(
                """{"v":"5.7.4","fr":60,"ip":0,"op":60,"w":512,"h":512,
                   "layers":[{"ty":0,"ind":1,"nm":"Imported TGS","refId":"import_abcd_composition",
                     "ip":0,"op":60,"st":0}]}"""
            ) as JsonObj
        )
        val nativeProject = LottieDocument(
            JsonParser.parse(
                """{"v":"5.7.4","fr":60,"ip":0,"op":60,"w":512,"h":512,
                   "layers":[{"ty":4,"ind":1,"nm":"Native shape","ip":0,"op":60}]}"""
            ) as JsonObj
        )

        assertTrue(requiresLottieRendererForImportedTgs(imported))

        val compNamedImport = LottieDocument(
            JsonParser.parse(
                """{"v":"5.7.4","fr":60,"ip":0,"op":60,"w":512,"h":512,
                   "layers":[{"ty":0,"ind":1,"nm":"Calendar precomp","refId":"comp_0",
                     "ip":0,"op":60,"st":0}]}"""
            ) as JsonObj
        )
        assertFalse(requiresLottieRendererForImportedTgs(compNamedImport))
        assertTrue(requiresLottieRendererForCanvasPreview(compNamedImport, true))
        assertFalse(requiresLottieRendererForImportedTgs(nativeProject))
    }


    @Test
    fun emptyLayerTransformsAreNormalizedOnlyInTheLottieRenderCopy() {
        val root = JsonParser.parse(
            """{"fr":60,"ip":60,"op":240,"w":512,"h":512,
               "layers":[
                 {"ty":4,"ind":1,"nm":"Empty transform","ks":{}},
                 {"ty":4,"ind":2,"nm":"Missing transform"}
               ],
               "assets":[{"id":"precomp","layers":[{"ty":3,"ind":1,"nm":"Nested null","ks":{}}]}]}"""
        ) as JsonObj

        val sanitized = sanitizeLottieExportRoot(root)
        val rootLayers = sanitized.arr("layers")!!.items.filterIsInstance<JsonObj>()
        val nestedLayers = sanitized.arr("assets")!!.items.filterIsInstance<JsonObj>()
            .single().arr("layers")!!.items.filterIsInstance<JsonObj>()

        assertTrue(rootLayers.all { it.obj("ks")?.fields?.containsKey("p") == true })
        assertTrue(nestedLayers.single().obj("ks")?.fields?.containsKey("s") == true)
        assertTrue(root.arr("layers")!!.items.filterIsInstance<JsonObj>().first().obj("ks")!!.fields.isEmpty())
    }


}

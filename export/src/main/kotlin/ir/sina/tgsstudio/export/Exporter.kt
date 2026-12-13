package ir.sina.tgsstudio.export

import ir.sina.tgsstudio.document.DocIndex
import ir.sina.tgsstudio.document.LayerRef
import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.json.JsonArr
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.deepCopy
import ir.sina.tgsstudio.editor.RepairReport
import ir.sina.tgsstudio.editor.TgsPrepare
import ir.sina.tgsstudio.parser.TgsCodec
import ir.sina.tgsstudio.renderer.Affine
import ir.sina.tgsstudio.renderer.Matte
import ir.sina.tgsstudio.renderer.Scene
import ir.sina.tgsstudio.renderer.SceneBuilder
import ir.sina.tgsstudio.renderer.SceneLayer

/**
 * Output formats. All work offline and in memory. TGS and Lottie JSON are written from a repaired,
 * Telegram-clean copy of the document (see [TgsPrepare]).
 */
object Exporter {
    fun repairReport(doc: LottieDocument): RepairReport = TgsPrepare.repaired(doc).second

    fun tgs(doc: LottieDocument): ByteArray = validatedTgs(TgsPrepare.telegramExport(doc).first)
    fun lottieJson(doc: LottieDocument): String = TgsCodec.toJson(TgsPrepare.telegramExport(doc).first)
    fun svgFrame(doc: LottieDocument, frame: Double): String = SceneSvg.toSvg(SceneBuilder(doc).build(frame))

    /**
     * Exports one selected layer as a self-contained Lottie composition. Parent layers,
     * nested children, track-matte partners and referenced precomp/image assets are retained
     * only when required to render the selected layer correctly.
     */
    fun tgsLayer(doc: LottieDocument, layer: LayerRef): ByteArray =
        validatedTgs(TgsPrepare.telegramExport(selectedDocument(doc, layer)).first)

    /** Never write a TGS that Telegram's published limits or the structural validator reject. */
    private fun validatedTgs(doc: LottieDocument): ByteArray {
        // Encode once; the validator reuses this exact byte count rather than compressing the same JSON again.
        val bytes = TgsCodec.writeTgs(doc)
        val errors = Validator.validate(doc, asExported = false, encodedSize = bytes.size)
            .filter { it.severity == Severity.ERROR }
        require(errors.isEmpty()) {
            "TGS export blocked: " + errors.joinToString("; ") { issue ->
                issue.code + if (issue.detail.isBlank()) "" else " (${issue.detail})"
            }
        }
        require(TgsCodec.isGzip(bytes)) { "TGS export did not produce a gzip stream." }
        require(bytes.size <= Validator.MAX_BYTES) { "TGS file exceeds Telegram's 64 KB limit (${bytes.size} bytes)." }
        return bytes
    }

    fun lottieJsonLayer(doc: LottieDocument, layer: LayerRef): String =
        TgsCodec.toJson(TgsPrepare.telegramExport(selectedDocument(doc, layer)).first)

    /** SVG is a still frame, so the selected layer is rendered at [frame]. */
    fun svgLayerFrame(doc: LottieDocument, frame: Double, layer: LayerRef): String {
        val scene = SceneBuilder(doc).build(frame)
        val selected = findSceneLayer(scene.layers, layer, Affine.IDENTITY)
            ?: error("Selected layer is not present in the current frame")
        return SceneSvg.toSvg(Scene(scene.width, scene.height, listOf(selected), scene.unsupported))
    }

    private fun selectedDocument(doc: LottieDocument, selected: LayerRef): LottieDocument {
        val source = DocIndex(doc)
        require(source.layerRaw(selected) != null) { "Selected layer no longer exists" }
        val keep = linkedMapOf<String?, MutableSet<Int>>()
        val renderContent = linkedMapOf<String?, MutableSet<Int>>()
        val expandedDescendants = linkedSetOf<LayerRef>()

        fun include(ref: LayerRef, descendants: Boolean = false, content: Boolean = false) {
            val indices = keep.getOrPut(ref.scope) { linkedSetOf() }
            val added = indices.add(ref.index)
            if (content) renderContent.getOrPut(ref.scope) { linkedSetOf() }.add(ref.index)
            if (!added && !descendants) return
            if (descendants && !expandedDescendants.add(ref)) return
            val layers = source.layerArray(ref.scope) ?: return
            val raw = layers.items.getOrNull(ref.index) as? JsonObj ?: return
            val parentId = raw.int("parent")
            if (parentId != null) {
                val parentIndex = layers.items.indexOfFirst { (it as? JsonObj)?.int("ind") == parentId }
                if (parentIndex >= 0) include(LayerRef(ref.scope, parentIndex))
            }
            if ((raw.int("tt") ?: 0) != 0 && ref.index > 0) include(LayerRef(ref.scope, ref.index - 1), content = true)
            if (raw.int("td") == 1 && ref.index + 1 < layers.items.size) include(LayerRef(ref.scope, ref.index + 1), content = true)
            if (descendants) {
                val ownId = raw.int("ind")
                if (ownId != null) {
                    layers.items.forEachIndexed { index, value ->
                        if ((value as? JsonObj)?.int("parent") == ownId) include(LayerRef(ref.scope, index), descendants = true, content = content)
                    }
                }
            }
        }

        include(selected, descendants = true, content = true)
        val constrainedScopes = linkedSetOf<String>()
        selected.scope?.let(constrainedScopes::add)
        var current = selected
        while (current.scope != null) {
            val owner = source.allLayerRefs().firstOrNull { ref ->
                val raw = source.layerRaw(ref)
                raw?.int("ty") == 0 && raw.string("refId") == current.scope
            } ?: break
            include(owner)
            owner.scope?.let(constrainedScopes::add)
            current = owner
        }

        val assets = doc.root.arr("assets")?.items?.filterIsInstance<JsonObj>().orEmpty()
        val requiredAssets = linkedSetOf<String>()
        selected.scope?.let(requiredAssets::add)
        fun collectAssetRefs() {
            keep.forEach { (scope, indices) ->
                val layers = source.layerArray(scope) ?: return@forEach
                indices.forEach { index ->
                    (layers.items.getOrNull(index) as? JsonObj)?.string("refId")?.let(requiredAssets::add)
                }
            }
        }
        collectAssetRefs()
        var changed = true
        while (changed) {
            changed = false
            for (id in requiredAssets.toList()) {
                val asset = assets.firstOrNull { it.string("id") == id } ?: continue
                val assetLayers = asset.arr("layers") ?: continue
                val indices = keep.getOrPut(id) { linkedSetOf() }
                if (id !in constrainedScopes && indices.size < assetLayers.items.size) {
                    assetLayers.items.indices.forEach { index ->
                        indices += index
                        renderContent.getOrPut(id) { linkedSetOf() }.add(index)
                    }
                    changed = true
                }
            }
            val before = requiredAssets.size
            collectAssetRefs()
            if (requiredAssets.size != before) changed = true
        }

        val root = doc.root.deepCopy() as JsonObj
        fun filterLayers(scope: String?, indices: Set<Int>) {
            val array = if (scope == null) root.arr("layers") else
                root.arr("assets")?.items?.filterIsInstance<JsonObj>()?.firstOrNull { it.string("id") == scope }?.arr("layers")
            array ?: return
            val retained = array.items.filterIndexed { index, _ -> index in indices }
            array.items.clear()
            array.items.addAll(retained)
        }
        keep.forEach { (scope, indices) -> filterLayers(scope, indices) }
        keep.forEach { (scope, indices) ->
            val contentIndices = renderContent[scope].orEmpty()
            val copiedLayers = if (scope == null) root.arr("layers") else
                root.arr("assets")?.items?.filterIsInstance<JsonObj>()?.firstOrNull { it.string("id") == scope }?.arr("layers")
            indices.sorted().forEachIndexed { filteredIndex, originalIndex ->
                if (originalIndex !in contentIndices) {
                    val layer = copiedLayers?.items?.getOrNull(filteredIndex) as? JsonObj
                    if (layer != null && layer.int("ty") != 0 && layer.int("ty") != 3) {
                        layer.putInt("ty", 3)
                        listOf("shapes", "refId", "sc", "sw", "sh", "ef", "t").forEach { key -> layer.remove(key) }
                    }
                }
            }
        }
        root.arr("assets")?.let { array ->
            val retained = array.items.filter { value ->
                val id = (value as? JsonObj)?.string("id")
                id != null && id in requiredAssets
            }
            array.items.clear()
            array.items.addAll(retained)
        }
        return LottieDocument(root)
    }

    private fun findSceneLayer(
        layers: List<SceneLayer>,
        ref: LayerRef,
        parentMatrix: Affine,
    ): SceneLayer? {
        for (layer in layers) {
            if (layer.ref == ref) return absoluteSceneLayer(layer, parentMatrix)
            val found = findSceneLayer(layer.children, ref, parentMatrix * layer.matrix)
            if (found != null) return found
        }
        return null
    }

    private fun absoluteSceneLayer(layer: SceneLayer, parentMatrix: Affine): SceneLayer {
        // Only the selected layer is detached from its original parent chain. Its children
        // remain in their own composition space because SceneSvg nests them under this matrix.
        val matrix = parentMatrix * layer.matrix
        val matte = layer.matte?.let { Matte(it.inverted, it.layer, it.luma) }
        return SceneLayer(layer.ref, layer.name, matrix, layer.opacity, layer.items, layer.children, layer.masks, matte, layer.blendMode)
    }

    /** Compressed size in bytes, for the size meter. */
    fun tgsSize(doc: LottieDocument): Int = TgsCodec.writeTgs(TgsPrepare.telegramExport(doc).first).size
}

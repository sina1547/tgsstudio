package ir.sina.tgsstudio

import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonNum
import ir.sina.tgsstudio.document.json.JsonArr
import ir.sina.tgsstudio.document.json.JsonValue
import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.parser.TgsCodec
import ir.sina.tgsstudio.export.Severity
import ir.sina.tgsstudio.export.Validator
import ir.sina.tgsstudio.editor.TgsPrepare
import ir.sina.tgsstudio.document.LayerType
import ir.sina.tgsstudio.document.Layer
import ir.sina.tgsstudio.document.ShapeItem
import ir.sina.tgsstudio.document.json.*
import ir.sina.tgsstudio.renderer.SceneBuilder
import ir.sina.tgsstudio.renderer.SceneLayer

/**
 * Narrow, UI-free bridge between Telegram TGS/Lottie documents and TGS Motion's
 * project XML. The host app owns the editing experience; this adapter only converts
 * document data in either direction.
 */
object TgsMotionInterop {
    const val MAX_TGS_BYTES = 64 * 1024 * 1024
    const val MAX_PROJECT_XML_BYTES = 32 * 1024 * 1024

    data class ImportResult(
        val projectXml: ByteArray,
        val importedLayers: Int,
        val skippedLayers: Int,
        val skippedEffects: Int,
        val skippedMedia: Int,
        val unknownLayerTypes: Int,
        /** Non-fatal fidelity losses; callers should surface these without rejecting the project. */
        val warnings: List<String> = emptyList(),
    )

    data class ExportResult(
        val tgsBytes: ByteArray,
        val importedLayers: Int,
        val skippedLayers: Int,
        val skippedEffects: Int,
        val skippedMedia: Int,
        val fontWarnings: List<String>,
    )

    /**
     * Convert a Telegram TGS (gzip Lottie JSON) into the XML project format
     * understood by TGS Motion's normal project importer.
     */
    fun toTgsMotionProject(tgsBytes: ByteArray, fallbackName: String = "Telegram Sticker"): ImportResult {
        require(tgsBytes.isNotEmpty() && tgsBytes.size <= MAX_TGS_BYTES) {
            "TGS file must be between 1 byte and 64 MB."
        }
        val document = TgsCodec.read(tgsBytes)
        SeparatedPosition.apply(document.root)
        val trimWarnings = TrimNormalizer.apply(document.root)
        if (document.name.isNullOrBlank()) document.name = fallbackName.ifBlank { "Telegram Sticker" }
        // Image layers are not editable vector layers in the host XML format. Keep the
        // remaining document importable and report the unsupported media instead of
        // rejecting the entire sticker before conversion.
        val unsupportedImages = document.layers.filter { it.type == LayerType.IMAGE }
        val stats = document.stats()
        val xml = AlightMotionXmlExporter.export(document)
        require(xml.isNotEmpty() && xml.size <= MAX_PROJECT_XML_BYTES) {
            "Converted project XML exceeds the 32 MB import limit."
        }
        // Do not hand the host app an apparently successful project if the XML bridge
        // silently lost layers or converted all visible vector content into empty scenes.
        val roundTrip = AlightMotionXmlImporter.parse(xml, document.name ?: fallbackName)
        require(roundTrip.importedLayers > 0 || document.layers.isEmpty()) {
            "TGS import produced no usable layers (source: ${document.layers.size}, skipped: ${roundTrip.skippedLayers})."
        }
        fun SceneLayer.hasDrawableContent(): Boolean {
            if (opacity <= 1e-8) return false
            val paintedGeometry = items.any { item ->
                item.paint.opacity > 1e-8 && item.contours.any { it.segments.isNotEmpty() }
            }
            return paintedGeometry || imageData != null || imagePath != null || videoPath != null ||
                text != null || children.any { it.hasDrawableContent() } ||
                matte?.layer?.hasDrawableContent() == true
        }
        val sourceScene = SceneBuilder(document).build(document.inPoint)
        val importedScene = SceneBuilder(roundTrip.document).build(roundTrip.document.inPoint)
        val sourceDrawableLayers = sourceScene.layers.count { it.hasDrawableContent() }
        val importedDrawableLayers = importedScene.layers.count { it.hasDrawableContent() }
        val unsupportedMergeWarnings = linkedSetOf<String>()
        fun scanShapes(items: List<ShapeItem>, owner: String) {
            for (item in items) {
                if (item.typeCode == "gr") {
                    val activeModes = item.children.filter { it.typeCode == "mm" }
                        .map { it.raw.int("mm") ?: 1 }.filter { it != 1 }
                    if (activeModes.size > 1) {
                        unsupportedMergeWarnings += "$owner contains multiple active Lottie merge-path operators; source paths were retained separately."
                    }
                }
                if (item.typeCode == "mm") {
                    val mode = item.raw.int("mm") ?: 1
                    if (mode !in setOf(1, 5)) {
                        unsupportedMergeWarnings += "$owner uses Lottie merge-path mode $mode; its source paths were retained separately because this XML bridge cannot reproduce that Boolean operation losslessly."
                    }
                }
                scanShapes(item.children, owner)
            }
        }
        unsupportedMergeWarnings += trimWarnings
        fun scanLayers(layers: List<Layer>) {
            for (layer in layers) if (layer.raw.arr("masksProperties")?.items?.isNotEmpty() == true) {
                unsupportedMergeWarnings += "${layer.name.ifBlank { "Unnamed layer" }} has a layer mask that this editor cannot keep; exporting will remove it."
            }
            for (layer in layers) scanShapes(layer.shapes, layer.name.ifBlank { "Unnamed layer" })
        }
        scanLayers(document.layers)
        document.precomps.forEach { scanLayers(it.layers) }

        val warnings = buildList {
            addAll(unsupportedMergeWarnings)
            if (roundTrip.importedLayers != document.layers.size || roundTrip.skippedLayers > 0) {
                add("Some layers could not be represented in the editable project (source: ${document.layers.size}, imported: ${roundTrip.importedLayers}, skipped: ${roundTrip.skippedLayers}).")
            }
            if (sourceDrawableLayers > importedDrawableLayers) {
                add("Some visible vector content may be missing (source drawable layers: $sourceDrawableLayers, converted: $importedDrawableLayers).")
            }
            if (unsupportedImages.isNotEmpty()) {
                add("${unsupportedImages.size} image layer(s) were retained as placeholders because image layers are not editable vector content.")
            }
            if (stats.unknownLayerTypes > 0) {
                add("${stats.unknownLayerTypes} unrecognized Lottie layer type(s) were preserved as placeholders where possible.")
            }
        }
        return ImportResult(
            projectXml = xml,
            importedLayers = roundTrip.importedLayers,
            skippedLayers = roundTrip.skippedLayers,
            skippedEffects = roundTrip.skippedEffects,
            skippedMedia = roundTrip.skippedMedia + unsupportedImages.size,
            unknownLayerTypes = stats.unknownLayerTypes,
            warnings = warnings,
        )
    }

    /**
     * Convert an TGS Motion scene XML document into a Telegram-compatible TGS file.
     * The same Alight Motion XML adapter used by TGS Studio performs the conversion;
     * no TGS Studio editor UI is created or launched.
     */
    fun fromTgsMotionProject(projectXml: ByteArray, fallbackName: String = "TGS Motion"): ExportResult {
        require(projectXml.isNotEmpty() && projectXml.size <= MAX_PROJECT_XML_BYTES) {
            "Project XML must be between 1 byte and 32 MB."
        }
        val converted = AlightMotionXmlImporter.parse(projectXml, fallbackName)
        require(converted.importedLayers > 0) { "No supported vector or animation layers were found to export." }
        require(converted.skippedLayers == 0 && converted.skippedEffects == 0 && converted.skippedMedia == 0) {
            "TGS export would omit unsupported content (layers: ${converted.skippedLayers}, effects: ${converted.skippedEffects}, media: ${converted.skippedMedia})."
        }
        val (prepared, _) = TgsPrepare.telegramExport(converted.document)
        // Encode once, then validate the exact bytes that will be returned to the host app.
        solidGradientStrokes(prepared.root)
        inlinePrecompositions(prepared.root)
        telegramShape(prepared.root)
        val tgs = compact(prepared)
        val located = unsupportedByLayer(prepared.root)
        require(located.isEmpty()) { "Telegram TGS export blocked: " + located.take(8).joinToString("; ") + "." }
        val issues = Validator.validate(prepared, asExported = false, encodedSize = tgs.size)
        val errors = issues.filter { it.severity == Severity.ERROR && it.code != "canvas_bounds" }
        val reasons = errors.groupBy { it.code }.map { (code, grouped) ->
            val details = grouped.map { it.detail }.filter { it.isNotBlank() }.distinct()
            when (code) {
                "prohibited" -> "Telegram does not support ${details.joinToString(", ")}"
                "canvas_size" -> "Canvas must be 512×512 (found ${details.firstOrNull() ?: "unknown size"})"
                "duration" -> "Animation must be no longer than 3 seconds (found ${details.firstOrNull() ?: "unknown duration"})"
                "frame_rate" -> "Frame rate must be 60 fps (found ${details.firstOrNull() ?: "unknown frame rate"})"
                "canvas_bounds" -> "Visible artwork extends outside the 512×512 canvas (${details.firstOrNull() ?: "unknown bounds"})"
                "file_size" -> "Compressed TGS exceeds Telegram's 64 KB limit (${details.firstOrNull() ?: "unknown size"})"
                else -> code.replace('_', ' ') + details.firstOrNull()?.let { ": $it" }.orEmpty()
            }
        }
        require(errors.isEmpty()) {
            "Telegram TGS export blocked: ${reasons.joinToString("; ")}."
        }
        require(tgs.isNotEmpty() && tgs.size <= MAX_TGS_BYTES) { "Generated TGS exceeds the 64 MB export limit." }
        return ExportResult(
            tgsBytes = tgs,
            importedLayers = converted.importedLayers,
            skippedLayers = converted.skippedLayers,
            skippedEffects = converted.skippedEffects,
            skippedMedia = converted.skippedMedia,
            fontWarnings = converted.fontWarnings,
        )
    }
    internal fun unsupportedByLayer(root: JsonObj): List<String> {
        val compositions = listOfNotNull(root.arr("layers")) +
            root.arr("assets")?.items?.filterIsInstance<JsonObj>().orEmpty().mapNotNull { it.arr("layers") }
        val found = ArrayList<String>()
        for (layer in compositions.flatMap { it.items.filterIsInstance<JsonObj>() }) {
            val reasons = LinkedHashSet<String>()
            when (layer.int("ty")) {
                1 -> reasons += "solid layers are not supported"
                2 -> reasons += "image layers are not supported"
                5 -> reasons += "text layers are not supported"
            }
            if (layer.arr("masksProperties")?.items?.isNotEmpty() == true) reasons += "layer masks are not supported"
            if (((layer.fields["sr"] as? JsonNum)?.value?.toDouble() ?: 1.0) != 1.0) reasons += "time stretching is not supported"
            if (layer.has("tm")) reasons += "time remapping is not supported"
            if ((layer.int("ddd") ?: 0) != 0) reasons += "3D layers are not supported"
            fun shapes(array: JsonArr?) {
                for (item in array?.items?.filterIsInstance<JsonObj>().orEmpty()) {
                    when (item.string("ty")) {
                        "rp" -> reasons += "repeaters are not supported"
                        "sr" -> reasons += "star shapes are not supported"
                        "gr" -> shapes(item.arr("it"))
                    }
                }
            }
            shapes(layer.arr("shapes"))
            val frame = (layer.fields["ip"] as? JsonNum)?.value?.toDouble()?.toInt() ?: 0
            val name = layer.string("nm") ?: "Layer ${layer.int("ind") ?: "?"}"
            reasons.forEach { found += "layer \"$name\", frame $frame: $it" }
        }
        return found
    }

    private fun telegramShape(root: JsonObj) {
        val assets = root.arr("assets")?.items?.filterIsInstance<JsonObj>().orEmpty()
        val byId = assets.mapNotNull { asset -> asset.string("id")?.let { it to asset } }.toMap()
        val compositions = listOfNotNull(root.arr("layers")) + assets.mapNotNull { it.arr("layers") }
        for (layer in compositions.flatMap { it.items.filterIsInstance<JsonObj>() }) {
            layer.fields.remove("sinaMatteSourceInd")
            if (layer.int("ty") != 0) continue
            val asset = byId[layer.string("refId")]
            for (side in listOf("w", "h")) {
                if (!layer.has(side)) layer.putInt(side, asset?.int(side) ?: root.int(side) ?: 512)
            }
        }
        flattenCompositions(root, byId)
        unclip(root, byId)
        wholeFrames(root)
    }

    private fun flattenCompositions(root: JsonObj, byId: Map<String, JsonObj>) {
        fun number(value: JsonValue?, fallback: Double) = (value as? JsonNum)?.value?.toDouble() ?: fallback
        fun copy(value: JsonValue): JsonValue = when (value) {
            is JsonObj -> JsonObj(LinkedHashMap<String, JsonValue>().also { map -> value.fields.forEach { (key, item) -> map[key] = copy(item) } })
            is JsonArr -> JsonArr(value.items.mapTo(mutableListOf()) { copy(it) })
            else -> value
        }
        fun delay(value: JsonValue, offset: Double) {
            if (value is JsonArr) value.items.forEach { delay(it, offset) }
            if (value !is JsonObj) return
            if (!value.has("ty")) (value.fields["t"] as? JsonNum)?.let { value.fields["t"] = JsonNum(it.value.toDouble() + offset) }
            value.fields.values.forEach { delay(it, offset) }
        }
        fun constant(layer: JsonObj): Double? {
            val opacity = layer.obj("ks")?.obj("o") ?: return 100.0
            if (opacity.int("a") == 1) return null
            val value = (opacity.fields["k"] as? JsonArr)?.items?.firstOrNull() ?: opacity.fields["k"]
            return number(value, 100.0)
        }
        fun transparent(layer: JsonObj) = (constant(layer) ?: 0.0) < 99.9
        fun canFade(children: List<JsonObj>, layer: JsonObj): Boolean =
            !transparent(layer) || children.all { it.int("ty") == 4 || it.int("ty") == 3 || !transparent(it) }
        fun fade(child: JsonObj, layer: JsonObj) {
            if (!transparent(layer)) return
            val outer = layer.obj("ks")?.obj("o") ?: return
            if (child.int("ty") == 0) {
                (child.obj("ks") ?: JsonObj().also { child["ks"] = it })["o"] = copy(outer)
                return
            }
            val shapes = child.arr("shapes") ?: return
            fun pair(x: Int, y: Int) = JsonObj(linkedMapOf<String, JsonValue>("a" to JsonNum(0), "k" to JsonArr(mutableListOf<JsonValue>(JsonNum(x), JsonNum(y)))))
            val transform = JsonObj(linkedMapOf<String, JsonValue>(
                "ty" to JsonNum(0), "p" to pair(0, 0), "a" to pair(0, 0), "s" to pair(100, 100),
                "r" to JsonObj(linkedMapOf<String, JsonValue>("a" to JsonNum(0), "k" to JsonNum(0))), "o" to copy(outer),
            ))
            transform.putString("ty", "tr")
            val items = JsonArr((shapes.items + transform).toMutableList())
            val group = JsonObj(linkedMapOf<String, JsonValue>("ty" to JsonNum(0), "it" to items))
            group.putString("ty", "gr")
            child["shapes"] = JsonArr(mutableListOf<JsonValue>(group))
        }
        fun flatten(layers: JsonArr, depth: Int) {
            var index = 0
            while (index < layers.items.size) {
                val layer = layers.items[index] as? JsonObj
                val inner = layer?.takeIf { it.int("ty") == 0 }?.let { byId[it.string("refId")] }?.arr("layers")
                if (layer == null || inner == null || depth > 16 || layer.has("tt") || layer.has("td") || layer.has("tm")) {
                    index++
                    continue
                }
                val offset = number(layer.fields["st"], 0.0)
                val from = number(layer.fields["ip"], 0.0)
                val to = number(layer.fields["op"], 0.0)
                var next = layers.items.filterIsInstance<JsonObj>().maxOf { it.int("ind") ?: 0 } + 1
                val holder = next++
                val children = inner.items.filterIsInstance<JsonObj>().map { copy(it) as JsonObj }
                if (!canFade(children, layer)) {
                    index++
                    continue
                }
                val numbers = children.associate { (it.int("ind") ?: -1) to next++ }
                for (child in children) {
                    child.putInt("ind", numbers.getValue(child.int("ind") ?: -1))
                    child.putInt("parent", child.int("parent")?.let { numbers[it] } ?: holder)
                    delay(child, offset)
                    fade(child, layer)
                    val start = maxOf(from, number(child.fields["ip"], 0.0) + offset)
                    val end = maxOf(start, minOf(to, number(child.fields["op"], 0.0) + offset))
                    child.fields["ip"] = JsonNum(start)
                    child.fields["op"] = JsonNum(end)
                    child.fields["st"] = JsonNum(number(child.fields["st"], 0.0) + offset)
                }
                for (other in layers.items.filterIsInstance<JsonObj>()) {
                    if (other.int("parent") == layer.int("ind")) other.putInt("parent", holder)
                }
                layer.putInt("ty", 3)
                layer.putInt("ind", holder)
                listOf("refId", "w", "h").forEach { layer.fields.remove(it) }
                layers.items.addAll(index + 1, children)
                index++
            }
        }
        val rootLayers = root.arr("layers") ?: return
        flatten(rootLayers, 0)
        val used = rootLayers.items.filterIsInstance<JsonObj>().mapNotNull { it.string("refId") }.toMutableSet()
        repeat(16) {
            used += used.toList().flatMap { id -> byId[id]?.arr("layers")?.items?.filterIsInstance<JsonObj>()?.mapNotNull { it.string("refId") }.orEmpty() }
        }
        root.arr("assets")?.items?.removeAll { it is JsonObj && it.string("id") !in used }
    }

    private fun unclip(root: JsonObj, byId: Map<String, JsonObj>) {
        val margin = 1024.0
        val kept = root.arr("assets")?.items?.filterIsInstance<JsonObj>().orEmpty()
        for (asset in kept) {
            for (layer in asset.arr("layers")?.items?.filterIsInstance<JsonObj>().orEmpty()) {
                if (layer.has("parent")) continue
                val transform = layer.obj("ks") ?: JsonObj().also { layer["ks"] = it }
                shiftPoint(transform, "p", margin)
            }
        }
        val compositions = listOfNotNull(root.arr("layers")) + kept.mapNotNull { it.arr("layers") }
        for (layer in compositions.flatMap { it.items.filterIsInstance<JsonObj>() }) {
            if (layer.int("ty") != 0 || layer.string("refId") !in byId) continue
            val transform = layer.obj("ks") ?: JsonObj().also { layer["ks"] = it }
            shiftPoint(transform, "a", margin)
            for (side in listOf("w", "h")) layer.putInt(side, (layer.int(side) ?: 512) + 2 * margin.toInt())
        }
        for (composition in compositions) {
            val layers = composition.items.filterIsInstance<JsonObj>()
            val nested = layers.filter { it.int("ty") == 0 && it.string("refId") in byId }.mapNotNull { it.int("ind") }.toSet()
            for (child in layers.filter { it.int("parent") in nested }) {
                val transform = child.obj("ks") ?: JsonObj().also { child["ks"] = it }
                shiftPoint(transform, "p", margin)
            }
        }
    }

    private fun shiftPoint(transform: JsonObj, key: String, margin: Double) {
        fun shifted(array: JsonArr): JsonArr = JsonArr(
            array.items.mapIndexedTo(mutableListOf<JsonValue>()) { index, value ->
                if (index < 2 && value is JsonNum) JsonNum(value.value.toDouble() + margin) else value
            },
        )
        val property = transform.obj(key) ?: JsonObj().also {
            it["a"] = JsonNum(0)
            it["k"] = JsonArr(mutableListOf<JsonValue>(JsonNum(0), JsonNum(0), JsonNum(0)))
            transform[key] = it
        }
        val value = property.fields["k"] as? JsonArr ?: return
        if (value.items.firstOrNull() is JsonObj) {
            for (frame in value.items.filterIsInstance<JsonObj>()) {
                for (name in listOf("s", "e")) (frame.fields[name] as? JsonArr)?.let { frame[name] = shifted(it) }
            }
        } else {
            property["k"] = shifted(value)
        }
    }

    private fun wholeFrames(value: JsonValue) {
        if (value is JsonArr) value.items.forEach(::wholeFrames)
        if (value !is JsonObj) return
        for (key in listOf("t", "ip", "op", "st")) {
            val number = (value.fields[key] as? JsonNum)?.value?.toDouble() ?: continue
            val frame = Math.rint(number)
            if (kotlin.math.abs(number - frame) <= 0.05) value.fields[key] = JsonNum(frame.toLong())
        }
        value.fields.values.forEach(::wholeFrames)
    }

    fun onlyLayers(projectXml: ByteArray, ids: Set<String>): ByteArray {
        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance()
        factory.isExpandEntityReferences = false
        val document = factory.newDocumentBuilder().parse(java.io.ByteArrayInputStream(projectXml))
        val root = document.documentElement
        val elements = (0 until root.childNodes.length).mapNotNull { root.childNodes.item(it) as? org.w3c.dom.Element }
        val layers = elements.filter { it.hasAttribute("startTime") && it.hasAttribute("id") }
        val byId = layers.associateBy { it.getAttribute("id") }
        require(ids.any { it in byId }) { "Select at least one top-level layer." }
        val parents = HashSet<String>()
        for (id in ids) {
            var parent = byId[id]?.getAttribute("parent").orEmpty()
            while (parent.isNotEmpty() && parent !in ids && parents.add(parent)) parent = byId[parent]?.getAttribute("parent").orEmpty()
        }
        for (layer in layers) {
            when (layer.getAttribute("id")) {
                in ids -> Unit
                in parents -> {
                    val transform = (0 until layer.childNodes.length).mapNotNull { layer.childNodes.item(it) as? org.w3c.dom.Element }
                        .firstOrNull { it.tagName == "transform" }
                    while (layer.firstChild != null) layer.removeChild(layer.firstChild)
                    transform?.let { layer.appendChild(it) }
                    document.renameNode(layer, null, "nullobj")
                }
                else -> root.removeChild(layer)
            }
        }
        val out = java.io.ByteArrayOutputStream()
        javax.xml.transform.TransformerFactory.newInstance().newTransformer()
            .transform(javax.xml.transform.dom.DOMSource(document), javax.xml.transform.stream.StreamResult(out))
        return out.toByteArray()
    }

    private fun inlinePrecompositions(root: JsonObj) {
        val assets = root.arr("assets")?.items?.filterIsInstance<JsonObj>().orEmpty()
        val byId = assets.mapNotNull { asset -> asset.string("id")?.let { it to asset } }.toMap()
        val visited = HashSet<String>()
        fun flatten(layers: JsonArr) {
            val entries = layers.items.filterIsInstance<JsonObj>()
            val matted = entries.any { it.has("tt") || it.has("td") }
            for (layer in entries) {
                if (layer.int("ty") != 0) continue
                val id = layer.string("refId") ?: continue
                val inner = byId[id]?.arr("layers") ?: continue
                if (visited.add(id)) flatten(inner)
                if (!matted) inline(layer, inner.items.filterIsInstance<JsonObj>())
            }
        }
        root.arr("layers")?.let(::flatten)
        val used = HashSet<String>()
        fun mark(value: JsonValue) {
            if (value is JsonArr) value.items.forEach(::mark)
            if (value !is JsonObj) return
            value.string("refId")?.let { if (used.add(it)) byId[it]?.let(::mark) }
            value.fields.values.forEach(::mark)
        }
        root.arr("layers")?.let(::mark)
        root.arr("assets")?.items?.removeAll { it is JsonObj && it.string("id") !in used }
        root.fields.remove("comps")
    }

    private fun inline(layer: JsonObj, children: List<JsonObj>) {
        fun time(value: JsonObj, key: String) = (value.fields[key] as? JsonNum)?.value?.toDouble() ?: 0.0
        val fits = children.isNotEmpty() && time(layer, "st") == 0.0 && !layer.has("tm") && !layer.has("masksProperties") &&
            children.all { child ->
                child.int("ty") == 4 && !child.has("parent") && !child.has("tt") && !child.has("td") &&
                    !child.has("masksProperties") && (child.int("bm") ?: 0) == 0 && time(child, "st") == 0.0 &&
                    time(child, "ip") <= time(layer, "ip") && time(child, "op") >= time(layer, "op") &&
                    child.obj("ks")?.obj("p")?.has("s") != true
            }
        if (!fits) return
        val groups = children.map { child ->
            val source = child.obj("ks") ?: JsonObj()
            val transform = JsonObj()
            transform.putString("ty", "tr")
            listOf("p", "a", "s", "r", "o").forEach { key -> source.fields[key]?.let { transform[key] = it } }
            val items = JsonArr()
            items.items.addAll(child.arr("shapes")?.items.orEmpty())
            items.items.add(transform)
            val group = JsonObj()
            group.putString("ty", "gr")
            group["it"] = items
            group
        }
        layer.putInt("ty", 4)
        listOf("refId", "w", "h").forEach { layer.fields.remove(it) }
        layer["shapes"] = JsonArr(groups.toMutableList<JsonValue>())
    }

    private fun solidGradientStrokes(value: JsonValue) {
        if (value is JsonArr) value.items.forEach(::solidGradientStrokes)
        if (value !is JsonObj) return
        value.fields.values.forEach(::solidGradientStrokes)
        if (value.string("ty") != "gs") return
        val gradient = value.obj("g") ?: return
        val count = gradient.int("p") ?: return
        var data = gradient.obj("k")?.get("k") as? JsonArr ?: return
        (data.items.firstOrNull() as? JsonObj)?.let { data = it["s"] as? JsonArr ?: return }
        val numbers = data.items.mapNotNull { (it as? JsonNum)?.value?.toDouble() }
        if (count < 1 || numbers.size < count * 4) return
        val color = (1..3).map { channel -> (0 until count).sumOf { numbers[it * 4 + channel] } / count }
        value.putString("ty", "st")
        value["c"] = JsonObj(linkedMapOf<String, JsonValue>(
            "a" to JsonNum(0),
            "k" to JsonArr((color + 1.0).mapTo(mutableListOf<JsonValue>()) { JsonNum(it) }),
        ))
        listOf("g", "s", "e", "t", "h", "a").forEach { value.fields.remove(it) }
    }

    private fun compact(document: LottieDocument): ByteArray {
        var bytes = TgsCodec.writeTgs(document)
        for (decimals in listOf(3, 2, 1, 0)) {
            if (bytes.size <= Validator.MAX_BYTES - 2048) break
            shrink(document.root, Math.pow(10.0, decimals.toDouble()))
            bytes = TgsCodec.writeTgs(document)
        }
        return bytes
    }

    private fun shrink(value: JsonValue, scale: Double) {
        fun rounded(number: JsonValue): JsonValue {
            if (number !is JsonNum) return number.also { shrink(it, scale) }
            val exact = number.value.toDouble()
            val short = Math.round(exact * scale) / scale
            return if (short == Math.rint(short)) JsonNum(short.toLong()) else JsonNum(short)
        }
        when (value) {
            is JsonArr -> value.items.indices.forEach { value.items[it] = rounded(value.items[it]) }
            is JsonObj -> {
                listOf("nm", "mn", "ix", "cl", "ln").forEach { value.fields.remove(it) }
                value.fields.keys.toList().forEach { key -> value.fields[key] = rounded(value.fields.getValue(key)) }
            }
            else -> Unit
        }
    }

}

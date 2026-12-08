package ir.sina.tgsstudio.renderer

import ir.sina.tgsstudio.document.DocIndex
import ir.sina.tgsstudio.document.LayerRef
import ir.sina.tgsstudio.document.LayerType
import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.json.JsonArr
import ir.sina.tgsstudio.document.json.JsonNum
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonValue

/**
 * Projects the evaluated native scene into vector geometry. The editable Lottie
 * document and its original AM XML snapshots remain the source of truth.
 */
object VectorSceneGraphAdapter {
    fun fromDocument(document: LottieDocument, frame: Double = document.inPoint): VectorSceneGraph {
        val scene = SceneBuilder(document).build(frame)
        val index = DocIndex(document)

        fun stableId(ref: LayerRef, raw: JsonObj?): String {
            val sourceId = raw?.string("_amXml")?.let {
                Regex("""\bid=["']([^"']+)["']""").find(it)?.groupValues?.get(1)
            }
            return sourceId?.takeIf(String::isNotBlank) ?: "layer:${ref.scope ?: "main"}:${ref.index}"
        }

        fun blendName(code: Int): String = when (code) {
            1 -> "multiply"; 2 -> "screen"; 3 -> "overlay"; 4 -> "darken"
            5 -> "lighten"; 6 -> "color-dodge"; 7 -> "color-burn"; 8 -> "hard-light"
            9 -> "soft-light"; 10 -> "difference"; 11 -> "exclude"; 12 -> "hue"
            13 -> "saturation"; 14 -> "color"; 15 -> "luminosity"; 16 -> "add"
            else -> "normal"
        }

        fun numericValues(value: JsonValue?): DoubleArray? = when (value) {
            is JsonNum -> doubleArrayOf(value.value.toDouble())
            is JsonArr -> {
                val first = value.items.firstOrNull()
                if (first is JsonArr) numericValues(first)
                else if (value.items.all { it is JsonNum }) DoubleArray(value.items.size) { (value.items[it] as JsonNum).value.toDouble() }
                else null
            }
            else -> null
        }

        fun component(obj: JsonObj?, key: String): Double? = when (val value = obj?.get(key)) {
            is JsonNum -> value.value.toDouble()
            is JsonArr -> (value.items.firstOrNull() as? JsonNum)?.value?.toDouble()
            else -> null
        }

        fun transformTracks(ks: JsonObj?): Map<String, List<VectorKeyframe<Double>>> {
            if (ks == null) return emptyMap()
            val out = linkedMapOf<String, MutableList<VectorKeyframe<Double>>>()
            listOf("a" to "pivot", "p" to "position", "s" to "scale", "r" to "rotation", "o" to "opacity")
                .forEach { (propertyName, trackName) ->
                    val prop = ks.obj(propertyName) ?: return@forEach
                    val key = prop["k"] ?: return@forEach
                    val frames = (key as? JsonArr)?.items?.filterIsInstance<JsonObj>()?.filter { it.has("t") }.orEmpty()
                    val evaluatedFrames: List<Pair<Double, JsonObj?>> = if (frames.isNotEmpty()) {
                        frames.map { (it.double("t") ?: 0.0) to it }
                    } else {
                        // Static values must remain editable tracks, not disappear from the graph.
                        listOf(0.0 to null)
                    }
                    evaluatedFrames.forEach frameLoop@{ (time, frame) ->
                        val values = if (frame == null) numericValues(key) else numericValues(frame["s"])
                        if (values == null) return@frameLoop
                        val outgoing = frame?.obj("o")
                        val incoming = frame?.obj("i")
                        val outX = component(outgoing, "x"); val outY = component(outgoing, "y")
                        val inX = component(incoming, "x"); val inY = component(incoming, "y")
                        val outPair = if (outX != null && outY != null) outX to outY else null
                        val inPair = if (inX != null && inY != null) inX to inY else null
                        val spatialOutValues = frame?.let { numericValues(it["to"]) }
                        val spatialInValues = frame?.let { numericValues(it["ti"]) }
                        val interpolation = when {
                            frame?.bool("h") == true -> "hold"
                            outPair != null && inPair != null -> "bezier"
                            else -> "linear"
                        }
                        values.forEachIndexed { axis, rawValue ->
                            val suffix = when (trackName) {
                                "position", "pivot", "scale" -> if (axis == 0) "X" else if (axis == 1) "Y" else "Z"
                                else -> ""
                            }
                            val multiplier = if (propertyName == "s" || propertyName == "o") 0.01 else 1.0
                            out.getOrPut(trackName + suffix) { mutableListOf() } += VectorKeyframe(
                                frame = time,
                                value = rawValue * multiplier,
                                interpolation = interpolation,
                                outgoing = outPair,
                                incoming = inPair,
                                spatialOut = if (axis < 2) spatialOutValues?.getOrNull(axis)?.let { v -> if (axis == 0) v to 0.0 else 0.0 to v } else null,
                                spatialIn = if (axis < 2) spatialInValues?.getOrNull(axis)?.let { v -> if (axis == 0) v to 0.0 else 0.0 to v } else null,
                            )
                        }
                    }
                }
            return out.mapValues { it.value.toList() }
        }

        fun collectPathTracks(items: JsonArr?, prefix: List<Int> = emptyList()): List<VectorPathTrack> {
            if (items == null) return emptyList()
            val out = ArrayList<VectorPathTrack>()
            items.items.forEachIndexed { indexInGroup, value ->
                val item = value as? JsonObj ?: return@forEachIndexed
                when (item.string("ty")) {
                    "gr" -> out += collectPathTracks(item.arr("it"), prefix + indexInGroup)
                    "sh" -> {
                        val ks = item.obj("ks") ?: return@forEachIndexed
                        val rawFrames = ks.arr("k")?.items?.filterIsInstance<JsonObj>()?.filter { it.has("t") }.orEmpty()
                        if (rawFrames.isNotEmpty()) {
                            val frames = rawFrames.mapNotNull { keyframe ->
                                val time = keyframe.double("t") ?: return@mapNotNull null
                                val path = PropEval.path(ks, time) ?: return@mapNotNull null
                                val interpolation = when {
                                    keyframe.bool("h") == true -> "hold"
                                    keyframe.obj("o") != null && keyframe.obj("i") != null -> "bezier"
                                    else -> "linear"
                                }
                                VectorPathKeyframe(time, listOf(path.toContour()), interpolation)
                            }
                            if (frames.isNotEmpty()) out += VectorPathTrack(prefix + indexInGroup, frames)
                        }
                    }
                }
            }
            return out
        }

        fun node(layer: SceneLayer): VectorSceneNode {
            val raw = index.layerRaw(layer.ref)
            val ks = raw?.obj("ks")
            val position = PropEval.values(ks?.obj("p"), frame)
            val pivot = PropEval.values(ks?.obj("a"), frame)
            val scale = PropEval.values(ks?.obj("s"), frame)
            val rotation = PropEval.number(ks?.obj("r"), frame, 0.0)
            val paths = layer.items.map { item ->
                val stroke = item.stroke
                val color = item.paint.color
                VectorPath(
                    contours = item.contours,
                    matrix = item.matrix,
                    style = VectorStyle(
                        fill = if (stroke == null && item.paint.gradient == null) color else null,
                        stroke = if (stroke != null) color else null,
                        strokeWidth = stroke?.width ?: 0.0,
                        fillRule = if (item.evenOdd) "evenodd" else "nonzero",
                        gradient = item.paint.gradient,
                        opacity = item.paint.opacity,
                        strokeCap = stroke?.cap?.name?.lowercase(),
                        strokeJoin = stroke?.join?.name?.lowercase(),
                        strokeMiterLimit = stroke?.miterLimit,
                        strokeDashArray = stroke?.dashes?.toList(),
                        strokeDashOffset = stroke?.dashPhase,
                    ),
                )
            }
            val kind = when (raw?.int("ty")?.let(LayerType::fromCode)) {
                LayerType.PRECOMP -> VectorNodeKind.GROUP
                LayerType.SHAPE, LayerType.SOLID -> VectorNodeKind.SHAPE
                LayerType.TEXT -> VectorNodeKind.TEXT
                LayerType.IMAGE -> VectorNodeKind.IMAGE
                LayerType.AUDIO -> VectorNodeKind.AUDIO
                LayerType.NULL -> VectorNodeKind.NULL
                else -> VectorNodeKind.UNKNOWN
            }
            val masks = layer.masks.map { VectorMaskGeometry(it.contours, it.inverted, it.mode) }
            val matte = layer.matte
            val matteMode = matte?.let {
                when {
                    it.luma && it.inverted -> "inverted-luma"
                    it.luma -> "luma"
                    it.inverted -> "inverted-alpha"
                    else -> "alpha"
                }
            }
            val warnings = buildList {
                if (layer.imageData != null || layer.imagePath != null || layer.videoPath != null) add("Media is retained in the source document; SVG projection does not embed raster/video payloads.")
                if (raw?.arr("ef")?.items?.isNotEmpty() == true || raw?.string("_amXml")?.contains("<effect") == true) {
                    add("Effect definitions are retained in source data but are not evaluated by the vector SVG projection.")
                }
                if (raw?.has("tm") == true) add("Time-remap data is retained in source attributes; the current-frame projection does not evaluate it.")
                if (raw?.bool("ao") == true) add("Auto-orient is retained in source attributes; the current-frame projection does not evaluate it.")
                if (kind == VectorNodeKind.AUDIO) add("Audio metadata is retained in the source document; audio has no SVG geometry.")
                if (masks.isNotEmpty()) add("Vector mask geometry is projected to SVG; native renderer remains authoritative for final compositing.")
                if (matte != null) add("Track matte relationship is retained; native compositing remains authoritative.")
            }
            return VectorSceneNode(
                id = stableId(layer.ref, raw),
                name = layer.name,
                kind = kind,
                transform = VectorTransform(
                    positionX = position?.getOrElse(0) { layer.matrix.e } ?: layer.matrix.e,
                    positionY = position?.getOrElse(1) { layer.matrix.f } ?: layer.matrix.f,
                    pivotX = pivot?.getOrElse(0) { 0.0 } ?: 0.0,
                    pivotY = pivot?.getOrElse(1) { 0.0 } ?: 0.0,
                    scaleX = (scale?.getOrElse(0) { 100.0 } ?: 100.0) / 100.0,
                    scaleY = (scale?.getOrElse(1) { 100.0 } ?: 100.0) / 100.0,
                    rotationDegrees = rotation,
                    opacity = layer.opacity,
                    tracks = transformTracks(ks),
                    matrixOverride = layer.matrix,
                ),
                paths = paths,
                pathTracks = collectPathTracks(raw?.arr("shapes")),
                children = layer.children.map(::node),
                sourceXml = raw?.string("_amXml"),
                sourceAttributes = raw?.fields?.mapValues { (_, value) -> value.toString() }.orEmpty(),
                textContent = layer.text?.text,
                fontFamily = layer.text?.fontFamily,
                fontSize = layer.text?.fontSize,
                fontWeight = layer.text?.fontWeight,
                fontItalic = layer.text?.italic ?: false,
                textColor = layer.text?.color,
                textAlignment = layer.text?.alignment ?: 0,
                matteMode = matteMode,
                warnings = warnings,
                blendMode = blendName(layer.blendMode),
                masks = masks,
                matteSourceId = matte?.layer?.let { stableId(it.ref, index.layerRaw(it.ref)) },
            )
        }

        val root = VectorSceneNode(
            id = "scene-root",
            name = document.name ?: "Alight Motion Scene",
            kind = VectorNodeKind.SCENE,
            children = scene.layers.map(::node),
        )
        return VectorSceneGraph(
            width = scene.width,
            height = scene.height,
            frameRate = document.frameRate,
            durationFrames = document.durationFrames,
            root = root,
            sourceFormat = if (document.root.has("_amXmlRootAttrs")) "alight-motion-xml" else "lottie-json",
        )
    }
}

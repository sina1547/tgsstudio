package ir.sina.tgsstudio.editor

import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.json.JsonArr
import ir.sina.tgsstudio.document.json.JsonNum
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonValue
import ir.sina.tgsstudio.document.json.deepCopy
import ir.sina.tgsstudio.renderer.PropEval
import ir.sina.tgsstudio.renderer.SceneBoundsScanner
import kotlin.math.hypot

/** What [TgsPrepare.repair] changed. */
data class RepairReport(val keyframeListsRepaired: Int, val starsConverted: Int) {
    val any: Boolean get() = keyframeListsRepaired > 0 || starsConverted > 0
}

/**
 * Makes a document safe to write as TGS without changing how it looks: repairs keyframe structure and turns
 * static star/polygon items (`sr`, on Telegram's unsupported list) into ordinary paths. Works on a copy, so the
 * open project is never modified by exporting.
 */
object TgsPrepare {
    /** General repair used by editor tools that need to retain app round-trip metadata. */
    fun repaired(doc: LottieDocument): Pair<LottieDocument, RepairReport> {
        val copy = LottieDocument(doc.root.deepCopy() as JsonObj)
        return copy to repair(copy)
    }

    /**
     * Produces the actual Telegram payload. Removes private XML round-trip snapshots and reduces only
     * redundant linear path samples; the source project and its editable metadata remain untouched.
     */
    fun telegramExport(doc: LottieDocument): Pair<LottieDocument, RepairReport> {
        val (copy, report) = repaired(doc)
        normalizeTelegramRootComposition(copy)
        stripNoopMergePaths(copy.root)
        stripTrivialIdentityExpressions(copy.root)
        clipCompositionLayerRanges(copy.root)
        simplifyAnimatedPaths(copy.root)
        compactFloatingPointPrecision(copy.root)
        stripPrivateXmlMetadata(copy.root)
        return copy to report
    }

    /**
     * Telegram accepts only a 512×512 root composition with a maximum three-second
     * playback range, and visible geometry must remain inside that canvas. Keep an
     * oversized, overlong, or off-canvas source composition intact as a nested precomp
     * and expose a standards-compliant root wrapper. When geometry overflows the fitted
     * canvas, center and uniformly scale the wrapper using animated renderer bounds,
     * including parent/group transforms and stroke extents. Source paths and keyframes
     * remain untouched.
     */
    private fun normalizeTelegramRootComposition(doc: LottieDocument) {
        val root = doc.root
        val width = root.int("w") ?: 512
        val height = root.int("h") ?: 512
        val fps = root.double("fr") ?: 60.0
        val sourceIp = root.double("ip") ?: 0.0
        val sourceOp = root.double("op") ?: (sourceIp + fps * 3.0)
        val telegramOutPoint = minOf(sourceOp, sourceIp + fps * 3.0)
        val sourceBounds = SceneBoundsScanner.scan(doc, sourceIp, telegramOutPoint)
        val canvasFit = minOf(512.0 / width.coerceAtLeast(1), 512.0 / height.coerceAtLeast(1))
        val margin = 8.0
        val projectedBoundsOutside = sourceBounds?.let { bounds ->
            val left = 256.0 + (bounds.left - width / 2.0) * canvasFit
            val top = 256.0 + (bounds.top - height / 2.0) * canvasFit
            val right = 256.0 + (bounds.right - width / 2.0) * canvasFit
            val bottom = 256.0 + (bounds.bottom - height / 2.0) * canvasFit
            // Keep already-valid artwork in its original composition coordinates. The safety
            // margin is applied only when geometry actually crosses the Telegram canvas edge;
            // treating content merely within 8 px of an edge as overflow recenters valid art.
            left < 0.0 || top < 0.0 || right > 512.0 || bottom > 512.0
        } == true
        val needsWrapper = width != 512 || height != 512 ||
            sourceOp - sourceIp > fps * 3.0 + 1e-6 || projectedBoundsOutside
        if (!needsWrapper) return

        val sourceLayers = root.arr("layers") ?: return
        val assets = root.arr("assets") ?: JsonArr().also { root["assets"] = it }
        val usedIds = assets.items.filterIsInstance<JsonObj>().mapNotNull { it.string("id") }.toSet()
        var suffix = 1
        var assetId = "tgs_export_source"
        while (assetId in usedIds) assetId = "tgs_export_source_${suffix++}"

        val sourceComposition = JsonObj(linkedMapOf(
            "id" to ir.sina.tgsstudio.document.json.JsonStr(assetId),
            "nm" to ir.sina.tgsstudio.document.json.JsonStr("Source composition"),
            "w" to JsonNum(width),
            "h" to JsonNum(height),
            "ip" to JsonNum(sourceIp),
            "op" to JsonNum(sourceOp),
            "fr" to JsonNum(fps),
            "layers" to sourceLayers,
        ))
        assets.items += sourceComposition

        val boundsFit = sourceBounds?.let { bounds ->
            minOf(
                (512.0 - margin * 2.0) / bounds.width.coerceAtLeast(1.0),
                (512.0 - margin * 2.0) / bounds.height.coerceAtLeast(1.0),
            )
        } ?: canvasFit
        val fit = if (projectedBoundsOutside) minOf(canvasFit, boundsFit) else canvasFit
        val anchorX = if (projectedBoundsOutside) sourceBounds!!.centerX else width / 2.0
        val anchorY = if (projectedBoundsOutside) sourceBounds!!.centerY else height / 2.0
        fun vector(vararg values: Double) = JsonObj(linkedMapOf(
            "a" to JsonNum(0),
            "k" to JsonArr(values.mapTo(mutableListOf()) { JsonNum(it) }),
        ))
        val wrapperLayer = JsonObj(linkedMapOf(
            "ddd" to JsonNum(0),
            "ind" to JsonNum(1),
            "ty" to JsonNum(0),
            "nm" to ir.sina.tgsstudio.document.json.JsonStr("Source composition"),
            "refId" to ir.sina.tgsstudio.document.json.JsonStr(assetId),
            "ip" to JsonNum(sourceIp),
            "op" to JsonNum(telegramOutPoint),
            "st" to JsonNum(0),
            "sr" to JsonNum(1),
            "ks" to JsonObj(linkedMapOf(
                "a" to vector(anchorX, anchorY, 0.0),
                "p" to vector(256.0, 256.0, 0.0),
                "s" to vector(fit * 100.0, fit * 100.0, 100.0),
                "r" to vector(0.0),
                "o" to vector(100.0),
            )),
        ))
        root["w"] = JsonNum(512)
        root["h"] = JsonNum(512)
        root["ip"] = JsonNum(sourceIp)
        root["op"] = JsonNum(telegramOutPoint)
        root["layers"] = JsonArr(mutableListOf(wrapperLayer))
    }

    /**
     * Remove merge operators only when they cannot change the path result:
     * - mode 1 (Merge) only concatenates paths, which this renderer already paints together;
     * - boolean modes with zero or one preceding path operand are mathematical no-ops.
     * Keep every multi-operand boolean operation intact for the validator; never approximate
     * Add/Subtract/Intersect/Exclude by deleting their operator.
     */
    private fun stripNoopMergePaths(value: JsonValue) {
        fun pathOperandCount(item: JsonObj): Int = when (item.string("ty")) {
            "sh", "rc", "el", "sr" -> 1
            "gr" -> {
                var count = 0
                for (childValue in item.arr("it")?.items.orEmpty()) {
                    val child = childValue as? JsonObj ?: continue
                    if (child.string("ty") == "mm") {
                        if (count > 0) count = 1
                    } else {
                        count += pathOperandCount(child)
                    }
                }
                count
            }
            else -> 0
        }

        when (value) {
            is JsonObj -> value.fields.values.toList().forEach(::stripNoopMergePaths)
            is JsonArr -> {
                val containsShapeItems = value.items.any { item ->
                    (item as? JsonObj)?.string("ty") in setOf("sh", "rc", "el", "sr", "gr", "mm", "fl", "st", "gf", "gs", "tr", "tm", "rp")
                }
                if (containsShapeItems) {
                    var precedingPaths = 0
                    var excludeIntersections = false
                    val kept = ArrayList<JsonValue>(value.items.size)
                    for ((index, item) in value.items.withIndex()) {
                        val shape = item as? JsonObj
                        if (shape?.string("ty") == "mm") {
                            val mode = shape.int("mm") ?: 1
                            when {
                                mode == 1 -> if (precedingPaths > 0) precedingPaths = 1
                                mode == 5 && precedingPaths > 1 -> {
                                    excludeIntersections = true
                                    val hasStroke = value.items.drop(index + 1).filterIsInstance<JsonObj>()
                                        .any { it.string("ty") in setOf("st", "gs") }
                                    if (hasStroke) kept += item
                                    precedingPaths = 1
                                }
                                precedingPaths <= 1 -> Unit
                                else -> {
                                    kept += item
                                    precedingPaths = 1
                                }
                            }
                        } else {
                            if (excludeIntersections && shape != null && shape.string("ty") in setOf("fl", "gf")) {
                                shape.putInt("r", 2)
                            }
                            kept += item
                            if (shape != null) precedingPaths += pathOperandCount(shape)
                        }
                    }
                    value.items.clear()
                    value.items.addAll(kept)
                }
                value.items.forEach(::stripNoopMergePaths)
            }
            else -> Unit
        }
    }


    /**
     * Remove only the common no-op expression emitted by Alight Motion when a static
     * scale property is explicitly wired to itself. The static keyframe remains intact;
     * every other expression is preserved for the validator to reject rather than guess.
     */
    private fun stripTrivialIdentityExpressions(value: JsonValue) {
        when (value) {
            is JsonObj -> {
                val expression = value.string("x")?.replace(Regex("\\s+"), "")?.trimEnd(';')
                if (value.int("a") == 0 && value.has("k") &&
                    expression in setOf("var\$bm_rt;\$bm_rt=transform.scale", "\$bm_rt=transform.scale")
                ) {
                    value.fields.remove("x")
                }
                value.fields.values.toList().forEach(::stripTrivialIdentityExpressions)
            }
            is JsonArr -> value.items.forEach(::stripTrivialIdentityExpressions)
            else -> Unit
        }
    }

    /**
     * Layer in/out points are expressed in the frame space of their containing composition.
     * Clamp every root/precomp layer to that composition's visible range before writing TGS.
     * Keep all property keyframes intact: a keyframe exactly on a clipped boundary is meaningful
     * and interpolation at the new boundary must continue to use the original curve.
     */
    private fun clipCompositionLayerRanges(root: JsonObj) {
        val rootIn = root.double("ip") ?: 0.0
        val rootOut = root.double("op") ?: rootIn

        fun clipLayers(layers: JsonArr?, compIn: Double, compOut: Double) {
            if (layers == null || compOut < compIn) return
            for (value in layers.items) {
                val layer = value as? JsonObj ?: continue
                val layerIn = layer.double("ip") ?: compIn
                val layerOut = layer.double("op") ?: compOut
                val clippedIn = maxOf(layerIn, compIn)
                val clippedOut = minOf(layerOut, compOut)
                if (clippedOut < clippedIn) {
                    val boundary = if (layerOut <= compIn) compIn else compOut
                    layer["ip"] = JsonNum(boundary)
                    layer["op"] = JsonNum(boundary)
                } else {
                    if (clippedIn != layerIn) layer["ip"] = JsonNum(clippedIn)
                    if (clippedOut != layerOut) layer["op"] = JsonNum(clippedOut)
                }
            }
        }

        clipLayers(root.arr("layers"), rootIn, rootOut)
        root.arr("assets")?.items.orEmpty().forEach { value ->
            val asset = value as? JsonObj ?: return@forEach
            val layers = asset.arr("layers") ?: return@forEach
            val compIn = asset.double("ip") ?: rootIn
            val compOut = asset.double("op") ?: rootOut
            clipLayers(layers, compIn, compOut)
        }
    }

    fun repair(doc: LottieDocument): RepairReport {
        // Bodymovin/Telegram compositions carry an explicit comps collection even when empty.
        if (doc.root.arr("comps") == null) doc.root["comps"] = JsonArr()
        val keyframes = PropWrite.normalizeTree(doc.root)
        val stars = convertStaticStars(doc.root, doc.inPoint)
        return RepairReport(keyframes, stars)
    }

    private val STAR_PROPS = listOf("p", "pt", "or", "ir", "r", "os", "is")
    private const val PATH_TOLERANCE_PX = 0.25
    private val EXACT_NUMERIC_KEYS = setOf("fr", "ip", "op", "w", "h", "t", "st", "sr")
    // These subtrees encode visual values or interpolation. Rounding them to 0.001 can alter
    // colors/gradients, transform placement, opacity, and motion curves during a TGS export.
    private val PRESERVE_PRECISION_SUBTREES = setOf("c", "g", "p", "a", "s", "r", "o", "e", "i", "to", "ti", "sk", "sa")

    /** Only stars that are fully static and have no rounding are converted; the rest stay and are reported by the validator. */
    private fun convertStaticStars(v: JsonValue, frame: Double): Int {
        var n = 0
        when (v) {
            is JsonObj -> v.fields.values.forEach { n += convertStaticStars(it, frame) }
            is JsonArr -> {
                for (i in v.items.indices) {
                    val item = v.items[i] as? JsonObj ?: continue
                    if (item.string("ty") == "sr" && isStatic(item) && !rounded(item, frame) && PathEdit.convertToPath(v, i, frame) != null) n++
                }
                v.items.forEach { n += convertStaticStars(it, frame) }
            }
            else -> Unit
        }
        return n
    }

    private fun simplifyAnimatedPaths(value: JsonValue) {
        when (value) {
            is JsonObj -> {
                if (value.string("ty") == "sh") value.obj("ks")?.let(::simplifyPathProperty)
                value.fields.values.toList().forEach(::simplifyAnimatedPaths)
            }
            is JsonArr -> value.items.forEach(::simplifyAnimatedPaths)
            else -> Unit
        }
    }

    /**
     * Path morph keyframes produced from Alight Motion's sampled cubic easing are linear between samples.
     * Ramer-Douglas-Peucker reduction keeps the same endpoints and removes a sample only when every vertex
     * and tangent stays within 0.25 px of the linear interpolation between the retained neighbours.
     * Existing non-linear Lottie path easing, topology changes and hold segments are left untouched.
     */
    private fun simplifyPathProperty(property: JsonObj) {
        val frames = PropWrite.keyframesOf(property) ?: return
        if (frames.size < 3) return
        for (index in 0 until frames.lastIndex) {
            if (KeyframeOps.easing(property, index)?.isLinear != true) return
        }

        val times = frames.map { it.double("t") ?: return }
        if (times.zipWithNext().any { (a, b) -> b <= a }) return
        val pathShapes = frames.map { pathShape(it) ?: return }
        val closed = pathShapes.first().bool("c")
        if (pathShapes.any { it.bool("c") != closed }) return
        val coordinates = pathShapes.map { pathCoordinates(it) ?: return }
        val coordinateCount = coordinates.first().size
        if (coordinateCount == 0 || coordinateCount % 2 != 0 || coordinates.any { it.size != coordinateCount }) return

        val keep = BooleanArray(frames.size)
        keep[0] = true
        keep[frames.lastIndex] = true

        fun reduce(first: Int, last: Int) {
            if (last - first < 2) return
            val span = times[last] - times[first]
            if (span <= 0.0) return
            var worstIndex = -1
            var worstError = PATH_TOLERANCE_PX
            for (index in first + 1 until last) {
                val fraction = ((times[index] - times[first]) / span).coerceIn(0.0, 1.0)
                val a = coordinates[first]
                val b = coordinates[last]
                val actual = coordinates[index]
                var error = 0.0
                var offset = 0
                while (offset < coordinateCount) {
                    val dx = actual[offset] - (a[offset] + (b[offset] - a[offset]) * fraction)
                    val dy = actual[offset + 1] - (a[offset + 1] + (b[offset + 1] - a[offset + 1]) * fraction)
                    error = maxOf(error, hypot(dx, dy))
                    if (error > worstError) break
                    offset += 2
                }
                if (error > worstError) {
                    worstError = error
                    worstIndex = index
                }
            }
            if (worstIndex >= 0) {
                keep[worstIndex] = true
                reduce(first, worstIndex)
                reduce(worstIndex, last)
            }
        }

        reduce(0, frames.lastIndex)
        if (keep.count { it } == frames.size) return

        val original = frames.toList()
        val retained = frames.indices.filter { keep[it] }
        frames.clear()
        retained.forEachIndexed { position, originalIndex ->
            val frame = original[originalIndex]
            val next = retained.getOrNull(position + 1)?.let { original[it]["s"] }
            if (next == null) frame.remove("e") else frame["e"] = next.deepCopy()
            frames += frame
        }
        PropWrite.normalize(frames)
    }

    private fun pathShape(frame: JsonObj): JsonObj? =
        (frame["s"] as? JsonArr)?.items?.firstOrNull() as? JsonObj

    private fun pathCoordinates(path: JsonObj): DoubleArray? {
        if (path.bool("c") == null) return null
        val values = ArrayList<Double>()
        for (name in listOf("v", "i", "o")) {
            val pairs = path.arr(name) ?: return null
            for (pairValue in pairs.items) {
                val pair = pairValue as? JsonArr ?: return null
                if (pair.items.size < 2) return null
                val x = (pair.items[0] as? JsonNum)?.value?.toDouble() ?: return null
                val y = (pair.items[1] as? JsonNum)?.value?.toDouble() ?: return null
                if (!x.isFinite() || !y.isFinite()) return null
                values += x
                values += y
            }
        }
        return values.toDoubleArray()
    }

    /**
     * Compact geometry and non-semantic floating-point metadata only. Color, gradient, transform,
     * opacity, and keyframe subtrees are preserved by value because even small changes there can
     * alter the rendered result or animation trajectory.
     */
    private fun compactFloatingPointPrecision(value: JsonValue) {
        when (value) {
            is JsonObj -> value.fields.entries.toList().forEach { (key, child) ->
                when {
                    key in PRESERVE_PRECISION_SUBTREES || key in EXACT_NUMERIC_KEYS -> Unit
                    child is JsonNum && (child.value is Double || child.value is Float) -> value[key] = jn(child.value.toDouble())
                    else -> compactFloatingPointPrecision(child)
                }
            }
            is JsonArr -> value.items.indices.forEach { index ->
                val child = value.items[index]
                if (child is JsonNum && (child.value is Double || child.value is Float)) value.items[index] = jn(child.value.toDouble())
                else compactFloatingPointPrecision(child)
            }
            else -> Unit
        }
    }

    /** App-only XML snapshots can be large and are not part of the Lottie/TGS interchange format. */
    private fun stripPrivateXmlMetadata(value: JsonValue) {
        when (value) {
            is JsonObj -> {
                value.fields.keys.filter { it.startsWith("_am") }.forEach { key -> value.remove(key) }
                value.fields.values.toList().forEach(::stripPrivateXmlMetadata)
            }
            is JsonArr -> value.items.forEach(::stripPrivateXmlMetadata)
            else -> Unit
        }
    }

    private fun isStatic(star: JsonObj) = STAR_PROPS.none { k -> star.obj(k)?.let { PropWrite.isAnimated(it) } == true }
    private fun rounded(star: JsonObj, frame: Double) =
        PropEval.number(star.obj("os"), frame, 0.0) != 0.0 || PropEval.number(star.obj("is"), frame, 0.0) != 0.0
}

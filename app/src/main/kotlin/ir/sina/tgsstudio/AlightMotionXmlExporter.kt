package ir.sina.tgsstudio

import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.json.*
import ir.sina.tgsstudio.renderer.Transforms
import java.util.Locale
import kotlin.math.roundToInt

/** Loss-aware Alight Motion XML export. Unchanged imported layers retain their source XML subtree. */
internal object AlightMotionXmlExporter {
    fun export(document: LottieDocument): ByteArray {
        val root = document.root
        val attrs = linkedMapOf<String, String>()
        root.obj("_amXmlRootAttrs")?.fields?.forEach { (k, v) -> (v as? JsonStr)?.value?.let { attrs[k] = it } }
        attrs["title"] = document.name ?: "TGS Studio"
        attrs["width"] = document.width.toString()
        attrs["height"] = document.height.toString()
        attrs["exportWidth"] = document.width.toString()
        attrs["exportHeight"] = document.height.toString()
        attrs["fps"] = integerValue(document.frameRate)
        attrs["totalTime"] = integerValue(document.durationSeconds * 1000.0)
        if (attrs["bgcolor"].isNullOrBlank()) attrs["bgcolor"] = "#00000000"
        val header = attrs.entries.joinToString(" ") { it.key + "=\"" + esc(it.value) + "\"" }
        val assets = root.arr("assets")
        val totalTimeMs = integerValue(document.durationSeconds * 1000.0)
        val sourceLayers = root.arr("layers")?.items?.filterIsInstance<JsonObj>().orEmpty()
        // The XML scene timeline starts at zero. Shift the root layer windows and their
        // keyframes by the composition in-point so XML frame zero represents Lottie's
        // first visible frame rather than the hidden source frame zero.
        val visibleLayers = if (document.inPoint == 0.0) sourceLayers else sourceLayers.map {
            remapPrecompLayerTimeline(it, document.inPoint, 1.0, document.outPoint)
        }
        val body = layersXml(visibleLayers, document.frameRate, assets, document.width, document.height, totalTimeMs)
        return ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<scene " + header + ">\n" + singlePathPerShape(body) + "\n</scene>")
            .toByteArray(Charsets.UTF_8)
    }

    /**
     * Lottie stores a track-matte source immediately before its target in the top-to-bottom
     * layer array. XML siblings are bottom-to-top, so the matte source is emitted after the
     * target and marked with the AM mask blending token; the XML importer reverses that order
     * and reconstructs the original tt/td relationship.
     */
    private fun layersXml(
        layers: List<JsonObj>,
        fps: Double,
        assets: JsonArr?,
        width: Int,
        height: Int,
        durationMs: String,
    ): String = layers.mapIndexed { index, layer ->
        val matteBlend = if (layer.int("td") == 1) {
            when (layers.getOrNull(index + 1)?.int("tt")) {
                1 -> "mask"
                2 -> "inverted mask"
                3 -> "luma mask"
                4 -> "inverted luma mask"
                else -> null
            }
        } else null
        layer to matteBlend
    }.asReversed().joinToString("\n") { (layer, matteBlend) ->
        layerXml(layer, fps, assets, width, height, durationMs, matteBlend)
    }

    private fun layerXml(
        layer: JsonObj,
        fps: Double,
        assets: JsonArr?,
        sceneWidth: Int = 512,
        sceneHeight: Int = 512,
        sceneTotalTimeMs: String = "3000",
        matteBlend: String? = null,
    ): String {
        val safeFps = fps.coerceAtLeast(1.0)
        val sceneEndFrame = (sceneTotalTimeMs.toDoubleOrNull()?.times(safeFps / 1000.0) ?: fps * 3.0)
            .coerceAtLeast(1.0)
        val sourceIp = layer.double("ip") ?: 0.0
        val sourceOp = layer.double("op") ?: sceneEndFrame
        val overlapsScene = sourceOp > 0.0 && sourceIp < sceneEndFrame && sourceOp > sourceIp
        val ip: Double
        val op: Double
        if (overlapsScene) {
            ip = sourceIp.coerceIn(0.0, sceneEndFrame)
            op = sourceOp.coerceIn(0.0, sceneEndFrame).coerceAtLeast(minOf(sceneEndFrame, ip + 1.0))
        } else if (sourceOp <= 0.0) {
            ip = 0.0
            op = minOf(1.0, sceneEndFrame)
        } else {
            ip = (sceneEndFrame - 1.0).coerceAtLeast(0.0)
            op = sceneEndFrame
        }
        val raw = layer.string("_amXml")
        val rawWindowIsValid = sourceIp >= 0.0 && sourceOp <= sceneEndFrame && sourceOp > sourceIp
        if (!raw.isNullOrBlank() && rawWindowIsValid && overlapsScene &&
            snapshot(layer) == layer.string("_amSnapshot")) return raw
        val forceHidden = !overlapsScene
        val type = layer.int("ty") ?: -1
        val id = (layer.int("ind") ?: 1).toString()
        val name = layer.string("nm") ?: "Layer " + id
        val originalBlend = layer.int("sinaBlend") ?: layer.int("bm") ?: 0
        val blendAttribute = (matteBlend ?: blendName(originalBlend))?.let { " blending=\"" + it + "\"" }.orEmpty() +
            if (matteBlend != null && originalBlend != 0) " sinaBlend=\"" + originalBlend + "\"" else ""
        val parentAttribute = layer.int("parent")?.let { " parent=\"" + it + "\" lottieParentTransform=\"true\"" }.orEmpty()
        val hiddenAttribute = if (layer.bool("hd") == true || forceHidden) " hidden=\"true\"" else ""
        val common = "id=\"" + id + "\" label=\"" + esc(name) + "\" startTime=\"" +
            integerValue(ip * 1000.0 / safeFps) + "\" endTime=\"" +
            integerValue(op * 1000.0 / safeFps) + "\"" + parentAttribute + hiddenAttribute + blendAttribute
        val transform = transformXml(layer.obj("ks"), ip, op)
        return when (type) {
            4 -> {
                val shapes = layer.arr("shapes")?.items?.filterIsInstance<JsonObj>().orEmpty()
                if (requiresNestedShapeScene(shapes)) {
                    val duration = integerValue((op - ip).coerceAtLeast(0.0) * 1000.0 / fps.coerceAtLeast(1.0))
                    // Re-anchor the embedded scene at the clipped visible in-point. Transform,
                    // path and style tracks are sampled there so a layer that began before the
                    // root composition still has the correct pose at the first visible frame.
                    "<embedScene " + common + " lottieSt=\"" + fmt(ip) + "\" lottiePivot=\"centred\" fillType=\"intrinsic\">" +
                        transform +
                        shapeSceneXml(shapes, fps, ip, op, sceneWidth, sceneHeight, duration) + "</embedScene>"
                } else {
                    val gradient = shapes.any { hasKind(it, "gf") }
                    val fill = shapes.any { hasKind(it, "fl") } || gradient
                    val fillType = if (gradient) "gradient" else if (fill) "color" else "none"
                    val style = shapeStyle(shapes)?.let { " s=\"" + it + "\"" }.orEmpty()
                    "<shape " + common + style + " fillType=\"" + fillType +
                        "\" mediaFillMode=\"fill\">" + transform + holedBody(shapes.joinToString("") { shapeXml(it, ip, op, ShapeMatrix.Identity) }, shapes) + "</shape>"
                }
            }
            5 -> {
                val style = layer.obj("t")?.obj("d")?.arr("k")?.items?.firstOrNull().let { it as? JsonObj }?.obj("s")
                val text = style?.string("t") ?: ""
                val size = style?.double("s") ?: 48.0
                val font = style?.string("f") ?: "Roboto-Regular"
                "<text " + common + " size=\"" + fmt(size) + "\" font=\"googlefonts?name=" +
                    esc(font.substringBeforeLast('-', font)) + "&amp;weight=400\" fillType=\"color\">" + transform +
                    "<content>" + esc(text) + "</content></text>"
            }
            1 -> "<color " + common + ">" + transform + "<fillColor value=\"" +
                esc(layer.string("sc") ?: "#FFFFFFFF") + "\"/></color>"
            3 -> "<nullobj " + common + " type=\"null\">" + transform + "</nullobj>"
            6 -> "<audio " + common + " src=\"" + esc(layer.string("_amAudioSource") ?: "") + "\"/>"
            0 -> {
                val ref = layer.string("refId")
                val asset = assets?.items?.filterIsInstance<JsonObj>()?.firstOrNull { it.string("id") == ref }
                if (asset == null) raw ?: "<nullobj " + common + " type=\"null\"/>"
                else {
                    // If the precomp layer began before the visible scene window, sample
                    // its source at scene frame zero, not at its earlier layer in-point.
                    val sourceStartFrame = (ip.coerceAtLeast(0.0) - (layer.double("st") ?: 0.0)) /
                        (layer.double("sr")?.takeIf { it != 0.0 } ?: 1.0)
                    val sourceTimeScale = layer.double("sr")?.takeIf { it != 0.0 } ?: 1.0
                    val centreX = (asset.int("w") ?: sceneWidth) / 2.0
                    val centreY = (asset.int("h") ?: sceneHeight) / 2.0
                    "<embedScene " + common + " lottieTransform=\"true\" lottiePivot=\"centred\" fillType=\"intrinsic\">" +
                        transformXml(layer.obj("ks"), ip, op, pivotOffset = -centreX to -centreY) +
                        sceneAssetXml(asset, fps, assets, sourceStartFrame, sourceTimeScale) + "</embedScene>"
                }
            }
            else -> raw ?: "<nullobj " + common + " type=\"null\"/>"
        }
    }

    internal data class ShapeBounds(val left: Double, val top: Double, val right: Double, val bottom: Double) {
        val width: Double get() = (right - left).coerceAtLeast(1.0e-6)
        val height: Double get() = (bottom - top).coerceAtLeast(1.0e-6)
    }

    private class ShapeLayerIds {
        private var value = 1
        fun next(): Int = value++
    }

    private fun requiresNestedShapeScene(items: List<JsonObj>): Boolean {
        var groups = 0
        var styles = 0
        var complex = false
        fun visit(item: JsonObj) {
            if (item.string("ty") != "gr") return
            groups++
            val children = item.arr("it")?.items?.filterIsInstance<JsonObj>().orEmpty()
            val directStyles = children.count { it.string("ty") in setOf("fl", "gf", "st", "gs") }
            styles += directStyles
            val animatedGradientPoints = children.any { style ->
                style.string("ty") in setOf("gf", "gs") &&
                    (style.obj("s")?.int("a") == 1 || style.obj("e")?.int("a") == 1)
            }
            // The compact single-style shape path only supports static paint attributes.
            // Route animated solid colors and stroke widths through the nested style-layer
            // representation, which serializes their full keyframe windows.
            val animatedSolidPaint = children.any { style ->
                style.string("ty") in setOf("fl", "st") &&
                    (style.obj("c")?.int("a") == 1 || style.obj("w")?.int("a") == 1)
            }
            if (directStyles > 1 || animatedSolidPaint || children.any { it.string("ty") in setOf("gf", "gs", "tm") } ||
                children.any { it.string("ty") == "mm" && (it.int("mm") ?: 1) != 1 } ||
                children.any { it.string("ty") == "gr" } || animatedGradientPoints ||
                children.any { it.string("ty") in setOf("fl", "gf", "st", "gs") && hasNonDefaultStyleOpacity(it) } ||
                children.firstOrNull { it.string("ty") == "tr" }?.let(::hasAnimatedGroupTransform) == true
            ) complex = true
            children.filter { it.string("ty") == "gr" }.forEach(::visit)
        }
        items.forEach(::visit)
        if (items.any { hasKind(it, "gf") || hasKind(it, "gs") || hasKind(it, "tm") }) complex = true
        return complex || groups > 1 || styles > 1
    }

    private fun hasAnimatedGroupTransform(transform: JsonObj): Boolean =
        listOf("a", "p", "s", "r", "o").any { key -> transform.obj(key)?.int("a") == 1 }

    private fun hasNonDefaultStyleOpacity(style: JsonObj): Boolean {
        val opacity = style.obj("o") ?: return false
        if (opacity.int("a") == 1) return true
        val value = numberValue(opacity["k"]) ?: return false
        return kotlin.math.abs(value - 100.0) > 0.000001
    }

    private fun shapeSceneXml(
        items: List<JsonObj>,
        fps: Double,
        ip: Double,
        op: Double,
        width: Int,
        height: Int,
        durationMs: String,
    ): String {
        val ids = ShapeLayerIds()
        val layers = items.asReversed().joinToString("") { item ->
            shapeGroupXml(item, fps, ip, op, width, height, durationMs, ids)
        }
        return "<scene width=\"" + width + "\" height=\"" + height + "\" fps=\"" +
            integerValue(fps) + "\" totalTime=\"" + durationMs + "\" bgcolor=\"#00000000\">" + layers + "</scene>"
    }

    private fun shapeGroupXml(
        group: JsonObj,
        fps: Double,
        ip: Double,
        op: Double,
        width: Int,
        height: Int,
        durationMs: String,
        ids: ShapeLayerIds,
    ): String {
        if (group.string("ty") != "gr") return ""
        val children = group.arr("it")?.items?.filterIsInstance<JsonObj>().orEmpty()
        val transform = children.firstOrNull { it.string("ty") == "tr" }
        val nestedGroups = children.filter { it.string("ty") == "gr" }
        val geometry = children.filter { it.string("ty") in setOf("sh", "rc", "el", "sr") }
        val styles = children.filter { it.string("ty") in setOf("fl", "gf", "st", "gs") }
        val trim = children.firstOrNull { it.string("ty") == "tm" }
        val groupId = ids.next()
        val groupName = group.string("nm") ?: "Group " + groupId
        val common = "id=\"" + groupId + "\" label=\"" + esc(groupName) + "\" startTime=\"0\" endTime=\"" + durationMs + "\""
        val center = width / 2.0 to height / 2.0
        val groupTransform = transform?.let { transformXml(it, ip, op, center) }
            ?: "<transform><location value=\"" + fmt(center.first) + "," + fmt(center.second) + ",0\"/></transform>"

        // Only Exclude Intersections (mode 5) has a lossless compound-contour representation
        // in native XML. Other Boolean operators must fail explicitly instead of being dropped
        // or being approximated as an even-odd fill.
        val activeMergeIndices = children.indices.filter {
            children[it].string("ty") == "mm" && (children[it].int("mm") ?: 1) != 1
        }
        // Materialize Exclude only when it is the sole active Boolean operator. Other
        // Boolean modes (and groups with multiple operators) remain as editable source
        // contours. The interop layer reports the fidelity limitation; one unsupported
        // operator must never abort conversion of the entire sticker.
        val soleActiveMerge = activeMergeIndices.singleOrNull()
        val canMaterializeExclude = soleActiveMerge != null && children[soleActiveMerge].int("mm") == 5
        val mergeIndex = if (canMaterializeExclude) soleActiveMerge!! else -1
        val mergeInputs = if (mergeIndex >= 0) {
            children.take(mergeIndex).filter { it.string("ty") in setOf("gr", "sh", "rc", "el", "sr") }
        } else emptyList()
        val mergedGeometryXml = if (mergeInputs.isNotEmpty()) {
            val sourceGeometry = mergeInputs.joinToString("") { shapeXml(it, ip, op, ShapeMatrix.Identity) }
            if (countPathElements(sourceGeometry) > 0) mergeCompoundPathXml(sourceGeometry) else ""
        } else ""

        val nestedIds = ShapeLayerIds()
        val nestedGroupsToEmit = if (mergedGeometryXml.isNotEmpty()) {
            children.drop(mergeIndex + 1).filter { it.string("ty") == "gr" }
        } else nestedGroups
        val unpainted = if (styles.isNotEmpty() && mergedGeometryXml.isEmpty()) nestedGroups.filterNot(::hasPaint) else emptyList()
        val nested = nestedGroupsToEmit.filterNot { group -> unpainted.any { it === group } }.asReversed().joinToString("") {
            shapeGroupXml(it, fps, ip, op, width, height, durationMs, nestedIds)
        }
        val geometryToEmit = if (mergedGeometryXml.isNotEmpty()) {
            children.drop(mergeIndex + 1).filter { it.string("ty") in setOf("sh", "rc", "el", "sr") }
        } else geometry
        val plainInputs = unpainted + geometryToEmit
        val plainXml = if (mergedGeometryXml.isEmpty() && styles.isNotEmpty()) {
            plainInputs.joinToString("") { shapeXml(it, ip, op, ShapeMatrix.Identity) }
        } else ""
        val evenOdd = styles.any { it.string("ty") in setOf("fl", "gf") && it.int("r") == 2 }
        val compound = if (trim == null && countPathElements(plainXml) > 1) compoundWithHoles(plainXml, evenOdd) else null
        val mergedAndTrailingGeometry = when {
            mergedGeometryXml.isNotEmpty() -> mergedGeometryXml + geometryToEmit.joinToString("") { shapeXml(it, ip, op, ShapeMatrix.Identity) }
            compound != null -> compound
            unpainted.isNotEmpty() && plainXml.isNotEmpty() -> plainXml
            else -> null
        }
        val mergedBounds = when {
            mergedGeometryXml.isNotEmpty() -> geometryBounds(mergeInputs + geometryToEmit)
            mergedAndTrailingGeometry != null -> geometryBounds(plainInputs)
            else -> null
        }
        val parts = if (styles.isNotEmpty() && (mergedAndTrailingGeometry?.isNotEmpty() == true || geometryToEmit.isNotEmpty())) {
            styles.mapIndexed { index, style ->
                shapeStyleLayerXml(
                    style, geometryToEmit, trim, ip, op, width, height, durationMs, groupName, index + 1, nestedIds,
                    geometryXmlOverride = mergedAndTrailingGeometry,
                    boundsOverride = mergedBounds,
                )
            }.joinToString("")
        } else ""
        if (nested.isEmpty() && parts.isEmpty()) return ""
        return "<embedScene " + common + " fillType=\"intrinsic\">" + groupTransform +
            "<scene width=\"" + width + "\" height=\"" + height + "\" fps=\"" + integerValue(fps) +
            "\" totalTime=\"" + durationMs + "\" bgcolor=\"#00000000\">" + nested + parts + "</scene></embedScene>"
    }

    private fun shapeStyleLayerXml(
        style: JsonObj,
        geometry: List<JsonObj>,
        trim: JsonObj?,
        ip: Double,
        op: Double,
        width: Int,
        height: Int,
        durationMs: String,
        groupName: String,
        styleIndex: Int,
        ids: ShapeLayerIds,
        geometryXmlOverride: String? = null,
        boundsOverride: ShapeBounds? = null,
    ): String {
        val id = ids.next()
        val type = style.string("ty") ?: "fill"
        val label = groupName + " " + type.uppercase(Locale.US) + " " + styleIndex
        val blend = blendName(style.int("bm") ?: 0)?.let { " blending=\"" + it + "\"" }.orEmpty()
        val hidden = if (style.bool("hd") == true) " hidden=\"true\"" else ""
        val common = "id=\"" + id + "\" label=\"" + esc(label) + "\" startTime=\"0\" endTime=\"" +
            durationMs + "\"" + blend + hidden
        val fillType = when (type) {
            "fl" -> "color"
            "gf" -> "gradient"
            else -> "none"
        }
        val bounds = boundsOverride ?: geometryBounds(geometry)
        val geometryXml = geometryXmlOverride ?: geometry.joinToString("") { item ->
            when (item.string("ty")) {
                "sh" -> pathShapeXml(item, ip, op, ShapeMatrix.Identity)
                "rc" -> primitivePathXml(item, ShapeMatrix.Identity, "rect")
                "el" -> primitivePathXml(item, ShapeMatrix.Identity, "ellipse")
                "sr" -> primitivePathXml(item, ShapeMatrix.Identity, "star")
                else -> ""
            }
        }
        val styleXml = when (type) {
            "fl" -> colorPropXml("fillColor", style.obj("c"), ip, op)
            "gf" -> gradientXml(style, bounds, ip, op)
            "st" -> "<path-stroke direction=\"centered\" join=\"" + lineJoin(style.int("lj")) +
                "\" cap=\"" + lineCap(style.int("lc")) + "\">" +
                colorPropXml("color", style.obj("c"), ip, op) + propXml("size", style.obj("w"), ip, op) + "</path-stroke>"
            "gs" -> "<path-stroke direction=\"centered\" join=\"" + lineJoin(style.int("lj")) +
                "\" cap=\"" + lineCap(style.int("lc")) + "\">" +
                gradientXml(style, bounds, ip, op) + propXml("size", style.obj("w"), ip, op) + "</path-stroke>"
            else -> ""
        }
        val opacity = propXml("opacity", style.obj("o"), ip, op, 0.01)
        val transformXml = "<transform><location value=\"" + fmt(width / 2.0) + "," +
            fmt(height / 2.0) + ",0\"/>" + opacity + "</transform>"
        val trimXml = trim?.let { trimPathXml(it, ip, op) }.orEmpty()
        return "<shape " + common + " fillType=\"" + fillType + "\" mediaFillMode=\"fill\">" +
            transformXml + geometryXml + styleXml + trimXml + "</shape>"
    }

    private fun lineCap(value: Int?): String = when (value) {
        1 -> "butt"
        3 -> "square"
        else -> "round"
    }

    private fun lineJoin(value: Int?): String = when (value) {
        1 -> "miter"
        3 -> "bevel"
        else -> "round"
    }

    private fun trimPathXml(item: JsonObj, ip: Double, op: Double): String =
        "<trimPath mode=\"" + (item.int("m") ?: 1) + "\">" +
            propXml("start", item.obj("s"), ip, op) +
            propXml("end", item.obj("e"), ip, op) +
            propXml("offset", item.obj("o"), ip, op) +
            "</trimPath>"

    internal fun geometryBounds(items: List<JsonObj>): ShapeBounds {
        val points = ArrayList<Pair<Double, Double>>()
        fun add(x: Double, y: Double, matrix: ShapeMatrix) {
            val point = matrix.point(x, y)
            if (point.first.isFinite() && point.second.isFinite()) points += point
        }
        fun numbers(property: JsonObj?, fallback: List<Double>): List<Double> {
            val raw = property?.get("k") ?: return fallback
            val sample = if (raw is JsonArr && raw.items.firstOrNull() is JsonObj)
                (raw.items.first() as JsonObj)["s"] else raw
            val values = when (sample) {
                is JsonArr -> sample.toDoubles()
                is JsonNum -> listOf(sample.value.toDouble())
                else -> emptyList()
            }
            return values.ifEmpty { fallback }
        }
        fun pathValue(item: JsonObj): JsonObj? {
            val raw = item.obj("ks")?.get("k")
            return when (raw) {
                is JsonObj -> raw
                is JsonArr -> {
                    val frame = raw.items.firstOrNull() as? JsonObj
                    when (val start = frame?.get("s")) {
                        is JsonObj -> start
                        is JsonArr -> start.items.firstOrNull() as? JsonObj
                        else -> null
                    }
                }
                else -> null
            }
        }
        fun visit(item: JsonObj, parentMatrix: ShapeMatrix) {
            when (item.string("ty")) {
                "gr" -> {
                    val children = item.arr("it")?.items?.filterIsInstance<JsonObj>().orEmpty()
                    val transform = children.firstOrNull { it.string("ty") == "tr" }
                    val matrix = transform?.let { parentMatrix * groupMatrix(it) } ?: parentMatrix
                    children.filter { it.string("ty") != "tr" }.forEach { visit(it, matrix) }
                }
                "sh" -> {
                    val path = pathValue(item) ?: return
                    val vertices = path.arr("v")?.toDoubles().orEmpty().chunked(2)
                    val incoming = path.arr("i")?.toDoubles().orEmpty().chunked(2)
                    val outgoing = path.arr("o")?.toDoubles().orEmpty().chunked(2)
                    vertices.forEachIndexed { index, vertex ->
                        if (vertex.size == 2) {
                            add(vertex[0], vertex[1], parentMatrix)
                            incoming.getOrNull(index)?.takeIf { it.size == 2 }?.let {
                                add(vertex[0] + it[0], vertex[1] + it[1], parentMatrix)
                            }
                            outgoing.getOrNull(index)?.takeIf { it.size == 2 }?.let {
                                add(vertex[0] + it[0], vertex[1] + it[1], parentMatrix)
                            }
                        }
                    }
                }
                "rc" -> {
                    val center = numbers(item.obj("p"), listOf(0.0, 0.0))
                    val size = numbers(item.obj("s"), listOf(100.0, 100.0))
                    val cx = center.getOrElse(0) { 0.0 }; val cy = center.getOrElse(1) { 0.0 }
                    val rx = size.getOrElse(0) { 100.0 } / 2.0
                    val ry = size.getOrElse(1) { size.getOrElse(0) { 100.0 } } / 2.0
                    add(cx - rx, cy - ry, parentMatrix); add(cx + rx, cy - ry, parentMatrix)
                    add(cx + rx, cy + ry, parentMatrix); add(cx - rx, cy + ry, parentMatrix)
                }
                "el" -> {
                    val center = numbers(item.obj("p"), listOf(0.0, 0.0))
                    val size = numbers(item.obj("s"), listOf(100.0, 100.0))
                    val cx = center.getOrElse(0) { 0.0 }; val cy = center.getOrElse(1) { 0.0 }
                    val rx = size.getOrElse(0) { 100.0 } / 2.0
                    val ry = size.getOrElse(1) { size.getOrElse(0) { 100.0 } } / 2.0
                    val transformed = parentMatrix.point(cx, cy)
                    val extentX = kotlin.math.sqrt(parentMatrix.a * parentMatrix.a * rx * rx + parentMatrix.c * parentMatrix.c * ry * ry)
                    val extentY = kotlin.math.sqrt(parentMatrix.b * parentMatrix.b * rx * rx + parentMatrix.d * parentMatrix.d * ry * ry)
                    add(transformed.first - extentX, transformed.second - extentY, ShapeMatrix.Identity)
                    add(transformed.first + extentX, transformed.second + extentY, ShapeMatrix.Identity)
                }
                "sr" -> {
                    val center = numbers(item.obj("p"), listOf(0.0, 0.0))
                    val cx = center.getOrElse(0) { 0.0 }; val cy = center.getOrElse(1) { 0.0 }
                    val outer = numbers(item.obj("or"), listOf(50.0)).firstOrNull() ?: 50.0
                    val inner = numbers(item.obj("ir"), listOf(outer / 2.0)).firstOrNull() ?: outer / 2.0
                    val count = numbers(item.obj("pt"), listOf(5.0)).firstOrNull()?.toInt()?.coerceIn(3, 64) ?: 5
                    val star = (item.int("sy") ?: 1) == 1
                    val vertices = if (star) count * 2 else count
                    val rotation = Math.toRadians(numbers(item.obj("r"), listOf(0.0)).first())
                    repeat(vertices) { index ->
                        val radius = if (star && index % 2 == 1) inner else outer
                        val angle = rotation + 2.0 * Math.PI * index / vertices
                        add(cx + kotlin.math.cos(angle) * radius, cy + kotlin.math.sin(angle) * radius, parentMatrix)
                    }
                }
            }
        }
        items.forEach { visit(it, ShapeMatrix.Identity) }
        if (points.isEmpty()) return ShapeBounds(-1.0, -1.0, 1.0, 1.0)
        return ShapeBounds(points.minOf { it.first }, points.minOf { it.second }, points.maxOf { it.first }, points.maxOf { it.second })
    }

    private fun sceneAssetXml(
        asset: JsonObj,
        fps: Double,
        assets: JsonArr?,
        sourceFrameAtClipStart: Double = 0.0,
        sourceTimeScale: Double = 1.0,
    ): String {
        val safeFps = fps.coerceAtLeast(1.0)
        val w = asset.int("w") ?: 512
        val h = asset.int("h") ?: 512
        val sourceLayers = asset.arr("layers")?.items?.filterIsInstance<JsonObj>().orEmpty()
        val sourceDurationFrames = asset.double("_amDurationMs")?.takeIf { it > 0.0 }
            ?.let { it * safeFps / 1000.0 }
            ?: sourceLayers.maxOfOrNull { it.double("op") ?: 0.0 }
            ?: safeFps * 3.0
        val mappedDurationFrames = ((sourceDurationFrames - sourceFrameAtClipStart) * sourceTimeScale)
            .coerceAtLeast(1.0)
        val duration = integerValue(mappedDurationFrames * 1000.0 / safeFps)
        val mappedLayers = sourceLayers.map {
            remapPrecompLayerTimeline(it, sourceFrameAtClipStart, sourceTimeScale, sourceDurationFrames)
        }
        val layers = layersXml(mappedLayers, fps, assets, w, h, duration)
        return "<scene title=\"" + esc(asset.string("nm") ?: "") + "\" width=\"" + w +
            "\" height=\"" + h + "\" fps=\"" + integerValue(fps) + "\" totalTime=\"" + duration + "\">" + layers + "</scene>"
    }

    /**
     * A Lottie precomposition samples its source at (parentFrame - st) / sr.
     * The native embedded scene starts at local frame zero, so shift and scale every
     * child layer window and keyframe into that clip-relative time domain.
     */
    private fun remapPrecompLayerTimeline(
        source: JsonObj,
        sourceFrameAtClipStart: Double,
        sourceTimeScale: Double,
        sourceDurationFrames: Double,
    ): JsonObj {
        val layer = source.deepCopy() as JsonObj
        val sourceIp = source.double("ip") ?: 0.0
        val sourceOp = source.double("op") ?: sourceDurationFrames
        val sourceSt = source.double("st") ?: 0.0
        layer["ip"] = JsonNum((sourceIp - sourceFrameAtClipStart) * sourceTimeScale)
        layer["op"] = JsonNum((sourceOp - sourceFrameAtClipStart) * sourceTimeScale)
        layer["st"] = JsonNum((sourceSt - sourceFrameAtClipStart) * sourceTimeScale)
        layer["sr"] = JsonNum((source.double("sr") ?: 1.0) * sourceTimeScale)
        layer.fields.remove("_amXml")
        layer.fields.remove("_amSnapshot")
        remapKeyframeTimes(layer, sourceFrameAtClipStart, sourceTimeScale)
        return layer
    }

    private fun remapKeyframeTimes(value: JsonValue, offset: Double, scale: Double) {
        when (value) {
            is JsonObj -> value.fields.toMap().forEach { (key, child) ->
                if (key == "t" && child is JsonNum && !value.has("ty")) {
                    value[key] = JsonNum((child.value.toDouble() - offset) * scale)
                } else {
                    remapKeyframeTimes(child, offset, scale)
                }
            }
            is JsonArr -> value.items.forEach { remapKeyframeTimes(it, offset, scale) }
            else -> Unit
        }
    }

    internal fun singlePathPerShape(xml: String): String {
        val shape = Regex("""<shape [^>]*?(?<!/)>.*?</shape>""", RegexOption.DOT_MATCHES_ALL)
        val path = Regex("""<path(?:\s[^>]*?)?/>|<path(?:\s[^>]*)?>.*?</path>""", RegexOption.DOT_MATCHES_ALL)
        return shape.replace(xml) { match ->
            val paths = path.findAll(match.value).toList()
            if (paths.size < 2) return@replace match.value
            val merged = "<path>" + paths.joinToString("") { asContours(it.value) } + "</path>"
            var index = 0
            path.replace(match.value) { if (index++ == 0) merged else "" }
        }
    }

    private fun asContours(path: String): String {
        val head = path.substringBefore('>')
        val data = Regex("""\sd="([^"]*)"""").find(head)?.groupValues?.get(1)
        val body = if (head.endsWith("/")) "" else path.substringAfter('>').removeSuffix("</path>")
        val own = body.substringBefore("<contour")
        val rest = body.substring(own.length)
        val first = when {
            own.contains("<knot") -> "<contour" + head.removePrefix("<path") + ">" + own + "</contour>"
            data != null -> "<contour d=\"" + data + "\"/>"
            else -> ""
        }
        return first + rest
    }

    private fun blendName(mode: Int): String? = when (mode) {
        0 -> "normal"
        1 -> "multiply"
        2 -> "screen"
        3 -> "overlay"
        4 -> "darken"
        5 -> "lighten"
        6 -> "color-dodge"
        7 -> "color-burn"
        8 -> "hard-light"
        9 -> "soft-light"
        10 -> "difference"
        11 -> "exclude"
        12 -> "hue"
        13 -> "saturation"
        14 -> "color"
        15 -> "luminosity"
        16 -> "add"
        else -> null
    }

    /**
     * Complex shape scenes are re-anchored around the composition centre by the XML bridge.
     * Compensate the source layer anchor in its location so the composed matrix remains equal
     * to the original Lottie layer matrix. Animated transform components retain the legacy
     * centre-anchor path until their combined motion can be represented without approximation.
     */
    private fun transformXml(
        ks: JsonObj?,
        ip: Double,
        op: Double,
        locationOffset: Pair<Double, Double>? = null,
        pivotOffset: Pair<Double, Double>? = null,
    ): String {
        if (ks == null) return "<transform><location value=\"0,0,0\"/></transform>"
        val out = StringBuilder("<transform>")
        out.append(propXml("pivot", ks.obj("a") ?: pivotOffset?.let { JsonObj(linkedMapOf<String, JsonValue>("k" to JsonArr(mutableListOf<JsonValue>(JsonNum(0), JsonNum(0))))) }, ip, op, offset = pivotOffset))
        out.append(propXml("location", ks.obj("p"), ip, op, offset = locationOffset))
        out.append(propXml("scale", ks.obj("s"), ip, op, 0.01))
        out.append(propXml("rotation", ks.obj("r"), ip, op))
        out.append(propXml("opacity", ks.obj("o"), ip, op, 0.01))
        out.append("</transform>")
        return out.toString()
    }

    private fun colorPropXml(tag: String, prop: JsonObj?, ip: Double, op: Double): String {
        if (prop == null) return ""
        val value = prop["k"]
        val frames = AnimationKeyframeWindow.forLayer(prop, ip, op)
        if (frames.isNotEmpty()) {
            val span = (op - ip).takeIf { it > 0.0 } ?: 1.0
            val body = frames.joinToString("") { frame ->
                val t = ((frame.double("t") ?: ip) - ip) / span
                val endValue = frame["e"]?.let { " endValue=\"" + esc(colorHex(it)) + "\"" }.orEmpty()
                "<kf t=\"" + fmt(t.coerceIn(0.0, 1.0)) + "\" v=\"" +
                    esc(colorHex(frame["s"])) + "\"" + endValue + easingAttribute(frame) + "/>"
            }
            return "<" + tag + ">" + body + "</" + tag + ">"
        }
        return "<" + tag + " value=\"" + esc(colorHex(value)) + "\"/>"
    }

    private fun propXml(
        tag: String,
        prop: JsonObj?,
        ip: Double,
        op: Double,
        factor: Double = 1.0,
        offset: Pair<Double, Double>? = null,
    ): String {
        if (prop == null) return ""
        fun encode(value: JsonValue?): String {
            if (offset == null) return valueString(value, factor)
            val values = when (value) {
                is JsonArr -> value.toDoubles()
                else -> emptyList()
            }
            if (values.size < 2) return valueString(value, factor)
            val adjusted = values.toMutableList()
            adjusted[0] += offset.first
            adjusted[1] += offset.second
            return adjusted.joinToString(",") { fmt(it * factor) }
        }
        val value = prop["k"]
        val frames = AnimationKeyframeWindow.forLayer(prop, ip, op, preserveSpatial = tag == "location")
        if (frames.isNotEmpty()) {
            val span = (op - ip).takeIf { it > 0.0 } ?: 1.0
            val body = frames.joinToString("") { frame ->
                val t = ((frame.double("t") ?: ip) - ip) / span
                val endValue = frame["e"]?.let { " endValue=\"" + esc(encode(it)) + "\"" }.orEmpty()
                "<kf t=\"" + fmt(t.coerceIn(0.0, 1.0)) + "\" v=\"" + esc(encode(frame["s"])) + "\"" + endValue + easingAttribute(frame) + spatialAttributes(frame, factor) + "/>"
            }
            return "<" + tag + ">" + body + "</" + tag + ">"
        }
        return "<" + tag + " value=\"" + esc(encode(value)) + "\"/>"
    }

    /** Preserve Lottie's spatial motion tangents without applying position offsets to vectors. */
    private fun spatialAttributes(frame: JsonObj, factor: Double): String {
        val to = frame["to"]?.let { valueString(it, factor) }?.takeIf { it.isNotBlank() }
        val ti = frame["ti"]?.let { valueString(it, factor) }?.takeIf { it.isNotBlank() }
        return buildString {
            if (to != null) append(" to=\"").append(esc(to)).append("\"")
            if (ti != null) append(" ti=\"").append(esc(ti)).append("\"")
        }
    }

    /** Preserve Lottie's outgoing/incoming temporal interpolation when crossing the XML bridge. */
    private fun easingAttribute(frame: JsonObj): String {
        if (frame.int("h") == 1) return " e=\"hold\""
        fun first(obj: JsonObj?, key: String): Double? {
            return when (val value = obj?.get(key)) {
                is JsonArr -> (value.items.firstOrNull() as? JsonNum)?.value?.toDouble()
                is JsonNum -> value.value.toDouble()
                else -> null
            }
        }
        val ox = first(frame.obj("o"), "x") ?: return ""
        val oy = first(frame.obj("o"), "y") ?: return ""
        val ix = first(frame.obj("i"), "x") ?: return ""
        val iy = first(frame.obj("i"), "y") ?: return ""
        return " e=\"cubicBezier ${fmt(ox)} ${fmt(oy)} ${fmt(ix)} ${fmt(iy)}\""
    }

    private fun shapeStyle(items: List<JsonObj>): String? {
        val geometry = ArrayList<JsonObj>()
        fun collect(item: JsonObj) {
            when (item.string("ty")) {
                "rc", "el", "sr" -> geometry += item
                "gr" -> item.arr("it")?.items?.filterIsInstance<JsonObj>()?.forEach(::collect)
            }
        }
        items.forEach(::collect)
        if (geometry.size != 1) return null
        val item = geometry.single()
        return when (item.string("ty")) {
            "rc" -> if ((numberValue(item.obj("r")?.get("k")) ?: 0.0) > 0.0) ".roundrect" else ".rect"
            "el" -> ".circle"
            "sr" -> if ((item.int("sy") ?: 1) == 1) ".star" else ".poly"
            else -> null
        }
    }

    private fun numberValue(value: JsonValue?): Double? = when (value) {
        is JsonNum -> value.value.toDouble()
        is JsonArr -> value.items.firstNotNullOfOrNull(::numberValue)
        is JsonObj -> numberValue(value["k"] ?: value["s"])
        else -> null
    }

    private fun shapeXml(item: JsonObj, ip: Double, op: Double, parentMatrix: ShapeMatrix): String = when (item.string("ty")) {
        "gr" -> {
            val children = item.arr("it")?.items?.filterIsInstance<JsonObj>().orEmpty()
            val transform = children.firstOrNull { it.string("ty") == "tr" }
            val matrix = transform?.let { parentMatrix * groupMatrix(it) } ?: parentMatrix
            val content = children.filter { it.string("ty") != "tr" }
            val activeMergeIndices = content.indices.filter {
                content[it].string("ty") == "mm" && (content[it].int("mm") ?: 1) != 1
            }
            val evenOddIndex = content.indexOfFirst {
                it.string("ty") in setOf("fl", "gf") && it.int("r") == 2
            }.takeIf { it >= 0 }
            // Unsupported Boolean operators must not abort the containing layer. Preserve the
            // original editable contours in source order; the interop result reports that the
            // Boolean operation could not be reproduced losslessly. Exclude (mm=5) remains
            // materialized as a compound even-odd path when it is the only active operator.
            if (activeMergeIndices.size > 1) {
                content.filterNot { it.string("ty") == "mm" }
                    .joinToString("") { shapeXml(it, ip, op, matrix) }
            } else {
                val mergeIndex = listOfNotNull(activeMergeIndices.singleOrNull(), evenOddIndex).minOrNull() ?: -1
                if (mergeIndex < 0) {
                    content.joinToString("") { shapeXml(it, ip, op, matrix) }
                } else {
                    val merge = content[mergeIndex]
                    val before = content.take(mergeIndex).joinToString("") { shapeXml(it, ip, op, matrix) }
                    val pathCount = countPathElements(before)
                    val tail = content.drop(mergeIndex + 1).joinToString("") { shapeXml(it, ip, op, matrix) }
                    if (merge.string("ty") in setOf("fl", "gf")) {
                        mergeCompoundPathXml(before) + shapeXml(merge, ip, op, matrix) + tail
                    } else {
                        val mode = merge.int("mm") ?: 1
                        when {
                            mode == 5 -> mergeCompoundPathXml(before) + tail
                            else -> before + tail
                        }
                    }
                }
            }
        }
        "sh" -> pathShapeXml(item, ip, op, parentMatrix)
        "fl" -> "<fillColor value=\"" + colorHex(item.obj("c")?.get("k")) + "\"/>"
        "gf" -> gradientXml(item)
        "gs" -> "<path-stroke direction=\"centered\" join=\"round\"><color value=\"" +
            colorHex(item.obj("g")?.obj("k")?.get("k")) + "\"/><size value=\"" +
            esc(valueString(item.obj("w")?.get("k"))) + "\"/></path-stroke>"
        "st" -> "<path-stroke direction=\"centered\" join=\"round\"><color value=\"" +
            colorHex(item.obj("c")?.get("k")) + "\"/><size value=\"" +
            esc(valueString(item.obj("w")?.get("k"))) + "\"/></path-stroke>"
        "rc" -> primitivePathXml(item, parentMatrix, "rect")
        "el" -> primitivePathXml(item, parentMatrix, "ellipse")
        "sr" -> primitivePathXml(item, parentMatrix, "star")
        else -> ""
    }

    /**
     * Lottie Exclude Intersections (mm=5) is represented by a compound native path:
     * the first contour is the outer contour and subsequent contours are explicit holes.
     * Alight Motion's XML format supports this through contour@exclude.
     */
    private fun countPathElements(xml: String): Int =
        Regex("""<path(?:\s+[^>]*)?(?:/>|>)""").findAll(xml).count()

    private fun hasPaint(group: JsonObj): Boolean = group.arr("it")?.items?.filterIsInstance<JsonObj>().orEmpty().any {
        it.string("ty") in setOf("fl", "gf", "st", "gs") || (it.string("ty") == "gr" && hasPaint(it))
    }

    private fun holedBody(body: String, shapes: List<JsonObj>): String {
        if (shapes.any { hasKind(it, "tm") || hasKind(it, "st") }) return body
        val pattern = Regex("""<path d="[^"]*"\s*/>""")
        val paths = pattern.findAll(body).joinToString("") { it.value }
        val compound = compoundWithHoles(paths, shapes.any(::isEvenOdd)) ?: return body
        return compound + pattern.replace(body, "")
    }

    private fun isEvenOdd(item: JsonObj): Boolean =
        (item.string("ty") in setOf("fl", "gf") && item.int("r") == 2) ||
            item.arr("it")?.items?.filterIsInstance<JsonObj>().orEmpty().any(::isEvenOdd)

    private fun compoundWithHoles(xml: String, evenOdd: Boolean): String? {
        val pattern = Regex("""<path d="([^"]*)"\s*/>""")
        val data = pattern.findAll(xml).map { it.groupValues[1] }.toList()
        if (data.size < 2 || pattern.replace(xml, "").isNotBlank()) return null
        val areas = data.map(::signedArea)
        val holes = areas.indices.map { it > 0 && (evenOdd || areas[it] * areas[0] < 0) }
        if (holes.none { it }) return null
        return "<path>" + data.indices.joinToString("") { index ->
            "<contour d=\"" + data[index] + "\"" + (if (holes[index]) " exclude=\"true\"" else "") + "/>"
        } + "</path>"
    }

    private fun signedArea(data: String): Double {
        val values = Regex("""-?\d+(\.\d+)?([eE]-?\d+)?""").findAll(data).map { it.value.toDouble() }.toList()
        val points = values.chunked(2).filter { it.size == 2 }
        return points.indices.sumOf {
            val a = points[it]
            val b = points[(it + 1) % points.size]
            a[0] * b[1] - b[0] * a[1]
        }
    }

    private fun mergeCompoundPathXml(xml: String): String {
        val contours = ArrayList<String>()
        val pathWithData = Regex("""<path\s+d="([^"]*)"\s*/>""")
        val pathWithContours = Regex("""<path>(.*?)</path>""", RegexOption.DOT_MATCHES_ALL)
        val contourPattern = Regex("""<contour\b[^>]*/>|<contour\b[^>]*>.*?</contour>""", RegexOption.DOT_MATCHES_ALL)

        var remainder = pathWithData.replace(xml) { match ->
            val exclude = if (contours.isEmpty()) "" else " exclude=\"true\""
            contours += "<contour d=\"" + match.groupValues[1] + "\"$exclude/>"
            ""
        }
        remainder = pathWithContours.replace(remainder) { match ->
            contourPattern.findAll(match.groupValues[1]).forEach { contour ->
                val raw = contour.value
                val normalized = if (contours.isNotEmpty() && !Regex("""\bexclude=""").containsMatchIn(raw)) {
                    raw.replaceFirst("<contour", "<contour exclude=\"true\"")
                } else raw
                contours += normalized
            }
            ""
        }
        if (contours.isEmpty()) return xml
        return "<path>" + contours.joinToString("") + "</path>" + remainder
    }

    /** Convert Lottie's RGB and optional alpha stop arrays into the native editable stop list. */
    private fun gradientXml(item: JsonObj, bounds: ShapeBounds? = null, ip: Double = 0.0, op: Double = 1.0): String {
        val gradient = item.obj("g")
        val encoded = gradient?.obj("k")?.get("k")
        val sample = if (encoded is JsonArr && encoded.items.firstOrNull() is JsonObj)
            (encoded.items.first() as JsonObj)["s"] else encoded
        val numbers = (sample as? JsonArr)?.toDoubles().orEmpty()
        val declaredCount = gradient?.int("p") ?: (numbers.size / 4)
        val colorCount = declaredCount.coerceIn(2, 32).coerceAtMost(numbers.size / 4)
        data class Stop(val position: Double, val channels: List<Double>)
        val colors = (0 until colorCount).map { index ->
            val offset = index * 4
            Stop(numbers[offset].coerceIn(0.0, 1.0), listOf(
                numbers[offset + 1].coerceIn(0.0, 1.0),
                numbers[offset + 2].coerceIn(0.0, 1.0),
                numbers[offset + 3].coerceIn(0.0, 1.0),
            ))
        }.sortedBy { it.position }
        if (colors.size < 2) {
            return "<gradient type=\"linear\" startColor=\"#FF1F7AFF\" endColor=\"#FF8C40F0\" stops=\"0.000000:#FF1F7AFF;1.000000:#FF8C40F0\" start=\"0,0\" end=\"1,0\"/>"
        }
        val alphaStops = numbers.drop(colorCount * 4).chunked(2).filter { it.size == 2 }
            .map { Stop(it[0].coerceIn(0.0, 1.0), listOf(it[1].coerceIn(0.0, 1.0))) }
            .sortedBy { it.position }
        fun sample(stops: List<Stop>, position: Double, fallback: List<Double>): List<Double> {
            if (stops.isEmpty()) return fallback
            val before = stops.lastOrNull { it.position <= position } ?: stops.first()
            val after = stops.firstOrNull { it.position >= position } ?: stops.last()
            if (before === after || after.position <= before.position) return before.channels
            val fraction = ((position - before.position) / (after.position - before.position)).coerceIn(0.0, 1.0)
            return before.channels.indices.map { axis ->
                before.channels[axis] + (after.channels.getOrElse(axis) { before.channels[axis] } - before.channels[axis]) * fraction
            }
        }
        // Preserve every source color/opacity stop. Truncating to nine stops changes
        // intermediate colors in complex Telegram stickers even when endpoints match.
        val positions = (colors.map { it.position } + alphaStops.map { it.position }).distinct().sorted()
        val resolved = positions.map { position ->
            val rgb = sample(colors, position, listOf(1.0, 1.0, 1.0))
            val alpha = sample(alphaStops, position, listOf(1.0)).first()
            position to colorHex(rgb + alpha)
        }
        val first = resolved.first().second
        val last = resolved.last().second
        val stopsAttribute = resolved.joinToString(";") { (position, color) -> fmt(position) + ":" + color }
        val type = if ((item.int("t") ?: 1) == 2) "radial" else "linear"
        val start = gradientPoint(item.obj("s"), bounds, listOf(0.0, 0.0))
        val end = gradientPoint(item.obj("e"), bounds, listOf(1.0, 0.0))
        val animatedPoints = gradientPointXml("start", item.obj("s"), bounds, ip, op) +
            gradientPointXml("end", item.obj("e"), bounds, ip, op)
        val animatedStops = gradient?.obj("k")?.let { property ->
            val frames = AnimationKeyframeWindow.forLayer(property, ip, op)
            if (frames.isEmpty()) "" else {
                val span = (op - ip).takeIf { it > 0.0 } ?: 1.0
                "<animatedStops>" + frames.joinToString("") { frame ->
                    val values = (frame["s"] as? JsonArr)?.toDoubles().orEmpty()
                    val endValues = (frame["e"] as? JsonArr)?.toDoubles().orEmpty()
                    val endValue = if (endValues.isEmpty()) "" else " endValue=\"" + esc(endValues.joinToString(",") { fmt(it) }) + "\""
                    val t = (((frame.double("t") ?: ip) - ip) / span).coerceIn(0.0, 1.0)
                    "<kf t=\"" + fmt(t) + "\" v=\"" + esc(values.joinToString(",") { fmt(it) }) + "\"" + endValue + easingAttribute(frame) + "/>"
                } + "</animatedStops>"
            }
        }.orEmpty()
        return "<gradient type=\"" + type + "\" startColor=\"" + first + "\" endColor=\"" + last +
            "\" stops=\"" + esc(stopsAttribute) + "\" start=\"" + fmt(start.first) + "," + fmt(start.second) +
            "\" end=\"" + fmt(end.first) + "," + fmt(end.second) + "\">" + animatedPoints + animatedStops + "</gradient>"
    }

    private data class ShapeMatrix(
        val a: Double, val b: Double, val c: Double, val d: Double, val tx: Double, val ty: Double,
    ) {
        fun point(x: Double, y: Double): Pair<Double, Double> = (a * x + c * y + tx) to (b * x + d * y + ty)
        fun vector(x: Double, y: Double): Pair<Double, Double> = (a * x + c * y) to (b * x + d * y)
        operator fun times(other: ShapeMatrix) = ShapeMatrix(
            a * other.a + c * other.b, b * other.a + d * other.b,
            a * other.c + c * other.d, b * other.c + d * other.d,
            a * other.tx + c * other.ty + tx, b * other.tx + d * other.ty + ty,
        )
        companion object { val Identity = ShapeMatrix(1.0, 0.0, 0.0, 1.0, 0.0, 0.0) }
    }

    /** Resolve the base transform for each nested shape group. */
    private fun gradientPointXml(tag: String, property: JsonObj?, bounds: ShapeBounds?, ip: Double, op: Double): String {
        if (bounds == null) return ""
        val frames = property?.get("k") as? JsonArr ?: return ""
        if (frames.items.firstOrNull() !is JsonObj || !(frames.items.first() as JsonObj).has("t")) return ""
        val span = (op - ip).takeIf { it > 0.0 } ?: 1.0
        val body = frames.items.filterIsInstance<JsonObj>().joinToString("") { frame ->
            val raw = frame["s"]
            val values = when (raw) {
                is JsonArr -> raw.toDoubles()
                is JsonObj -> raw.arr("k")?.toDoubles().orEmpty()
                else -> emptyList()
            }
            val x = values.getOrElse(0) { 0.0 }
            val y = values.getOrElse(1) { 0.0 }
            val point = if (bounds == null) x to y else
                ((x - bounds.left) / bounds.width) to ((y - bounds.top) / bounds.height)
            val t = (((frame.double("t") ?: ip) - ip) / span).coerceIn(0.0, 1.0)
            "<kf t=\"" + fmt(t) + "\" v=\"" + fmt(point.first) + "," + fmt(point.second) + "\"" + easingAttribute(frame) + "/>"
        }
        return if (body.isEmpty()) "" else "<" + tag + ">" + body + "</" + tag + ">"
    }

    private fun gradientPoint(property: JsonObj?, bounds: ShapeBounds?, fallback: List<Double>): Pair<Double, Double> {
        val raw = property?.get("k")
        val sample = if (raw is JsonArr && raw.items.firstOrNull() is JsonObj)
            (raw.items.first() as JsonObj)["s"] else raw
        val values = when (sample) {
            is JsonArr -> sample.toDoubles()
            is JsonNum -> listOf(sample.value.toDouble())
            else -> emptyList()
        }
        val x = values.getOrElse(0) { fallback[0] }
        val y = values.getOrElse(1) { fallback[1] }
        if (bounds == null) return fallback[0] to fallback[1]
        return ((x - bounds.left) / bounds.width) to ((y - bounds.top) / bounds.height)
    }

    private fun groupMatrix(transform: JsonObj): ShapeMatrix {
        fun values(name: String, fallback: List<Double>): List<Double> {
            val property = transform.obj(name) ?: return fallback
            val raw = property["k"]
            val sample = if (raw is JsonArr && raw.items.firstOrNull() is JsonObj) (raw.items.first() as JsonObj)["s"] else raw
            val numbers = when (sample) {
                is JsonArr -> sample.toDoubles()
                is JsonNum -> listOf(sample.value.toDouble())
                else -> emptyList()
            }
            return if (numbers.isEmpty()) fallback else numbers
        }
        val anchor = values("a", listOf(0.0, 0.0))
        val position = values("p", listOf(0.0, 0.0))
        val scale = values("s", listOf(100.0, 100.0))
        val angle = Math.toRadians(values("r", listOf(0.0)).first())
        val sx = scale.getOrElse(0) { 100.0 } / 100.0
        val sy = scale.getOrElse(1) { 100.0 } / 100.0
        val cos = kotlin.math.cos(angle)
        val sin = kotlin.math.sin(angle)
        val a = cos * sx
        val b = sin * sx
        val c = -sin * sy
        val d = cos * sy
        val ax = anchor.getOrElse(0) { 0.0 }
        val ay = anchor.getOrElse(1) { 0.0 }
        return ShapeMatrix(a, b, c, d,
            position.getOrElse(0) { 0.0 } - a * ax - c * ay,
            position.getOrElse(1) { 0.0 } - b * ax - d * ay)
    }

    /**
     * Lottie primitives have their own local position and are nested inside independently
     * transformed groups. Convert their geometry to editable paths after applying both,
     * rather than dropping the primitive position/group matrix during XML export.
     */
    private fun primitivePathXml(item: JsonObj, matrix: ShapeMatrix, kind: String): String {
        fun values(name: String, fallback: List<Double>): List<Double> {
            val raw = item.obj(name)?.get("k") ?: return fallback
            val sample = if (raw is JsonArr && raw.items.firstOrNull() is JsonObj)
                (raw.items.first() as JsonObj)["s"] else raw
            val result = when (sample) {
                is JsonArr -> sample.toDoubles()
                is JsonNum -> listOf(sample.value.toDouble())
                else -> emptyList()
            }
            return if (result.isEmpty()) fallback else result
        }
        val center = values("p", listOf(0.0, 0.0))
        val size = values("s", listOf(100.0, 100.0))
        val cx = center.getOrElse(0) { 0.0 }
        val cy = center.getOrElse(1) { 0.0 }
        val width = size.getOrElse(0) { 100.0 }.coerceAtLeast(0.0)
        val height = size.getOrElse(1) { width }.coerceAtLeast(0.0)
        fun point(x: Double, y: Double): String {
            val (tx, ty) = matrix.point(x, y)
            return fmt(tx) + " " + fmt(ty)
        }
        val path = when (kind) {
            "rect" -> {
                val x0 = cx - width / 2.0
                val x1 = cx + width / 2.0
                val y0 = cy - height / 2.0
                val y1 = cy + height / 2.0
                val radius = values("r", listOf(0.0)).first().coerceIn(0.0, minOf(width, height) / 2.0)
                if (radius <= 0.000001) {
                    "M " + point(x0, y0) + " L " + point(x1, y0) + " L " +
                        point(x1, y1) + " L " + point(x0, y1) + " Z"
                } else {
                    val k = 0.5522847498307936
                    "M " + point(x0 + radius, y0) +
                        " L " + point(x1 - radius, y0) +
                        " C " + point(x1 - radius + k * radius, y0) + " " +
                        point(x1, y0 + radius - k * radius) + " " + point(x1, y0 + radius) +
                        " L " + point(x1, y1 - radius) +
                        " C " + point(x1, y1 - radius + k * radius) + " " +
                        point(x1 - radius + k * radius, y1) + " " + point(x1 - radius, y1) +
                        " L " + point(x0 + radius, y1) +
                        " C " + point(x0 + radius - k * radius, y1) + " " +
                        point(x0, y1 - radius + k * radius) + " " + point(x0, y1 - radius) +
                        " L " + point(x0, y0 + radius) +
                        " C " + point(x0, y0 + radius - k * radius) + " " +
                        point(x0 + radius - k * radius, y0) + " " + point(x0 + radius, y0) + " Z"
                }
            }
            "ellipse" -> {
                val rx = width / 2.0
                val ry = height / 2.0
                val kx = rx * 0.5522847498307936
                val ky = ry * 0.5522847498307936
                "M " + point(cx + rx, cy) +
                    " C " + point(cx + rx, cy + ky) + " " + point(cx + kx, cy + ry) + " " + point(cx, cy + ry) +
                    " C " + point(cx - kx, cy + ry) + " " + point(cx - rx, cy + ky) + " " + point(cx - rx, cy) +
                    " C " + point(cx - rx, cy - ky) + " " + point(cx - kx, cy - ry) + " " + point(cx, cy - ry) +
                    " C " + point(cx + kx, cy - ry) + " " + point(cx + rx, cy - ky) + " " + point(cx + rx, cy) + " Z"
            }
            else -> {
                val star = (item.int("sy") ?: 1) == 1
                val count = values("pt", listOf(5.0)).first().toInt().coerceIn(3, 64)
                val outer = values("or", listOf(minOf(width, height) / 2.0)).first().coerceAtLeast(0.0)
                val inner = values("ir", listOf(outer / 2.0)).first().coerceIn(0.0, outer)
                val rotation = Math.toRadians(values("r", listOf(0.0)).first())
                val vertices = if (star) count * 2 else count
                buildString {
                    repeat(vertices) { index ->
                        val radius = if (star && index % 2 == 1) inner else outer
                        val angle = rotation + 2.0 * Math.PI * index / vertices
                        append(if (index == 0) "M " else " L ")
                        append(point(cx + kotlin.math.cos(angle) * radius, cy + kotlin.math.sin(angle) * radius))
                    }
                    append(" Z")
                }
            }
        }
        return if (path.isBlank()) "" else "<path d=\"" + esc(path) + "\"/>"
    }

    /**
     * Lottie path vertices and tangents are arrays of [x, y] pairs. Serialize them as
     * editable Alight Motion contours, including animated path keyframes.
     */
    private fun pathShapeXml(item: JsonObj, ip: Double, op: Double, matrix: ShapeMatrix): String {
        val property = item.obj("ks") ?: return ""
        val value = property["k"]
        val staticPath = value as? JsonObj
        if (staticPath != null) {
            val d = pathData(staticPath, matrix)
            return if (d.isBlank()) "" else "<path d=\"" + esc(d) + "\"/>"
        }

        val sourceFrames = (value as? JsonArr)?.items?.filterIsInstance<JsonObj>().orEmpty()
        val clippedFrames = AnimationKeyframeWindow.forPathLayer(property, ip, op)
        require(sourceFrames.isEmpty() || clippedFrames.isNotEmpty()) {
            "Unable to sample animated Bézier path at the visible layer boundary; refusing to export incomplete geometry."
        }
        val frames = if (sourceFrames.isNotEmpty()) clippedFrames else sourceFrames
        val pathFrames = frames.mapNotNull { frame ->
            val path = when (val start = frame["s"]) {
                is JsonObj -> start
                is JsonArr -> start.items.firstOrNull() as? JsonObj
                else -> null
            }
            path?.let { frame to it }
        }
        require(sourceFrames.isEmpty() || pathFrames.isNotEmpty()) {
            "Animated Bézier path contains no usable keyframe geometry after clipping."
        }
        if (pathFrames.isEmpty()) return ""
        if (pathFrames.size == 1) {
            val d = pathData(pathFrames.first().second, matrix)
            return if (d.isBlank()) "" else "<path d=\"" + esc(d) + "\"/>"
        }

        fun pairs(path: JsonObj, key: String): List<Pair<Double, Double>> {
            val values = path.arr(key)?.toDoubles().orEmpty()
            require(values.size % 2 == 0) { "Lottie path coordinates must be x/y pairs." }
            return values.chunked(2).map {
                if (key == "v") matrix.point(it[0], it[1]) else matrix.vector(it[0], it[1])
            }
        }

        val vertexCount = pairs(pathFrames.first().second, "v").size
        require(vertexCount >= 2) { "Animated Lottie path must contain at least two vertices." }
        pathFrames.forEach { (_, path) ->
            require(pairs(path, "v").size == vertexCount) {
                "Animated Lottie path changes vertex count; this topology change cannot be represented as an editable contour."
            }
        }

        val span = (op - ip).takeIf { it > 0.0 } ?: 1.0
        fun frameTime(frame: JsonObj): String =
            fmt((((frame.double("t") ?: ip) - ip) / span).coerceIn(0.0, 1.0))
        fun easing(frameIndex: Int): String {
            // Lottie stores both cubic handles on the outgoing keyframe itself.
            // Reading the next keyframe's incoming handle mixes two separate segments
            // and loses the final segment after the terminal keyframe is normalized.
            val keyframe = pathFrames[frameIndex].first
            val outgoing = keyframe.obj("o") ?: return ""
            val incoming = keyframe.obj("i") ?: return ""
            fun component(value: JsonObj, key: String): Double? = when (val item = value[key]) {
                is JsonNum -> item.value.toDouble()
                is JsonArr -> (item.items.firstOrNull() as? JsonNum)?.value?.toDouble()
                else -> null
            }
            val x1 = component(outgoing, "x") ?: return ""
            val y1 = component(outgoing, "y") ?: return ""
            val x2 = component(incoming, "x") ?: return ""
            val y2 = component(incoming, "y") ?: return ""
            return " e=\"cubicBezier $x1 $y1 $x2 $y2\""
        }
        fun propertyXml(tag: String, knotIndex: Int, key: String): String {
            val framesXml = pathFrames.mapIndexed { frameIndex, (frame, path) ->
                val point = pairs(path, key).getOrNull(knotIndex)
                    ?: throw IllegalArgumentException("Animated Lottie path is missing tangent data for a vertex.")
                "<kf t=\"" + frameTime(frame) + "\" v=\"" + fmt(point.first) + "," +
                    fmt(point.second) + "\"" + easing(frameIndex) + "/>"
            }.joinToString("")
            return "<" + tag + ">" + framesXml + "</" + tag + ">"
        }

        val closed = pathFrames.first().second.bool("c") ?: false
        val knots = (0 until vertexCount).joinToString("") { index ->
            "<knot>" + propertyXml("p", index, "v") +
                propertyXml("in", index, "i") + propertyXml("out", index, "o") + "</knot>"
        }
        return "<path><contour closed=\"" + closed + "\">" + knots + "</contour></path>"
    }
    private fun hasKind(item: JsonObj, kind: String): Boolean =
        item.string("ty") == kind || item.arr("it")?.items?.filterIsInstance<JsonObj>()?.any { hasKind(it, kind) } == true

    private fun pathData(path: JsonObj, matrix: ShapeMatrix): String {
        val v = path.arr("v")?.toDoubles() ?: return ""
        val i = path.arr("i")?.toDoubles() ?: return ""
        val o = path.arr("o")?.toDoubles() ?: return ""
        val n = v.size / 2
        if (n == 0) return ""
        val closed = path.bool("c") ?: false
        val first = matrix.point(v[0], v[1])
        val b = StringBuilder("M " + fmt(first.first) + " " + fmt(first.second))
        val segments = if (closed) n else n - 1
        for (k in 0 until segments) {
            val j = (k + 1) % n
            val start = matrix.point(v[2*k], v[2*k+1])
            val end = matrix.point(v[2*j], v[2*j+1])
            val out = matrix.vector(o.getOrElse(2*k) { 0.0 }, o.getOrElse(2*k+1) { 0.0 })
            val incoming = matrix.vector(i.getOrElse(2*j) { 0.0 }, i.getOrElse(2*j+1) { 0.0 })
            b.append(" C ").append(fmt(start.first + out.first)).append(" ")
                .append(fmt(start.second + out.second)).append(" ")
                .append(fmt(end.first + incoming.first)).append(" ")
                .append(fmt(end.second + incoming.second)).append(" ")
                .append(fmt(end.first)).append(" ").append(fmt(end.second))
        }
        if (closed) b.append(" Z")
        return b.toString()
    }

    private fun snapshot(layer: JsonObj): String {
        val fields = LinkedHashMap(layer.fields)
        fields.remove("_amXml")
        fields.remove("_amSnapshot")
        return JsonObj(fields).toString()
    }

    private fun valueString(value: JsonValue?, factor: Double = 1.0): String = when (value) {
        is JsonArr -> value.items.joinToString(",") { valueString(it, factor) }
        is JsonNum -> fmt(value.value.toDouble() * factor)
        is JsonStr -> value.value
        is JsonBool -> if (value.value) "1" else "0"
        else -> ""
    }

    private fun colorHex(value: JsonValue?): String {
        val values = when (value) {
            is JsonArr -> value.toDoubles()
            is JsonObj -> value.arr("k")?.toDoubles().orEmpty()
            else -> emptyList()
        }
        if (values.size < 3) return "#FFFFFFFF"
        val r = (values[0] * 255).roundToInt().coerceIn(0,255)
        val g = (values[1] * 255).roundToInt().coerceIn(0,255)
        val b = (values[2] * 255).roundToInt().coerceIn(0,255)
        val a = (values.getOrElse(3) { 1.0 } * 255).roundToInt().coerceIn(0,255)
        return String.format(Locale.US, "#%02X%02X%02X%02X", a, r, g, b)
    }

    private fun colorHex(values: List<Double>): String {
        val a = (values.getOrElse(3) { 1.0 } * 255).roundToInt().coerceIn(0,255)
        val r = (values.getOrElse(0) { 1.0 } * 255).roundToInt().coerceIn(0,255)
        val g = (values.getOrElse(1) { 1.0 } * 255).roundToInt().coerceIn(0,255)
        val b = (values.getOrElse(2) { 1.0 } * 255).roundToInt().coerceIn(0,255)
        return String.format(Locale.US, "#%02X%02X%02X%02X", a, r, g, b)
    }

    private fun JsonArr.toDoubles(): List<Double> = items.flatMap { value ->
        when (value) {
            is JsonNum -> listOf(value.value.toDouble())
            is JsonArr -> value.toDoubles()
            else -> emptyList()
        }
    }
    private fun integerValue(v: Double): String = if (v.isFinite()) java.lang.Math.round(v).toString() else "0"
    private fun fmt(v: Double): String = String.format(Locale.US, "%.6f", v)
    private fun esc(s: String): String = s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&apos;")
}

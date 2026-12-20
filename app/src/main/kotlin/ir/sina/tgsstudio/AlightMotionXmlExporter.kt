package ir.sina.tgsstudio

import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.json.*
import java.util.Locale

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
        attrs["fps"] = fmt(document.frameRate)
        attrs["totalTime"] = fmt(document.durationSeconds * 1000.0)
        if (attrs["bgcolor"].isNullOrBlank()) attrs["bgcolor"] = "#00000000"
        val header = attrs.entries.joinToString(" ") { it.key + "=\"" + esc(it.value) + "\"" }
        val assets = root.arr("assets")
        val body = root.arr("layers")?.items?.filterIsInstance<JsonObj>()?.asReversed()?.joinToString("\n") {
            layerXml(it, document.frameRate, assets, document.width.toDouble(), document.height.toDouble())
        }.orEmpty()
        return ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<scene " + header + ">\n" + body + "\n</scene>")
            .toByteArray(Charsets.UTF_8)
    }

    private fun layerXml(layer: JsonObj, fps: Double, assets: JsonArr?, canvasWidth: Double, canvasHeight: Double): String {
        val raw = layer.string("_amXml")
        if (!raw.isNullOrBlank() && snapshot(layer) == layer.string("_amSnapshot")) return raw
        val type = layer.int("ty") ?: -1
        val id = (layer.int("ind") ?: 1).toString()
        val name = layer.string("nm") ?: "Layer " + id
        val ip = layer.double("ip") ?: 0.0
        val op = layer.double("op") ?: fps * 3.0
        val blendAttribute = blendName(layer.int("sinaBlend") ?: layer.int("bm") ?: 0)?.let { " blending=\"" + it + "\"" }.orEmpty()
        val parentAttribute = layer.int("parent")?.let { " parent=\"" + it + "\"" }.orEmpty()
        val hiddenAttribute = if (layer.bool("hd") == true) " hidden=\"true\"" else ""
        val common = "id=\"" + id + "\" label=\"" + esc(name) + "\" startTime=\"" +
            fmt(ip * 1000.0 / fps.coerceAtLeast(1.0)) + "\" endTime=\"" +
            fmt(op * 1000.0 / fps.coerceAtLeast(1.0)) + "\"" + parentAttribute + hiddenAttribute + blendAttribute
        val transform = transformXml(layer.obj("ks"), ip, op)
        return when (type) {
            4 -> {
                val shapes = layer.arr("shapes")?.items?.filterIsInstance<JsonObj>().orEmpty()
                val hasGradient = shapes.any { hasKind(it, "gf") }
                val fill = shapes.any { hasKind(it, "fl") || hasGradient }
                val fillType = if (hasGradient) "gradient" else if (fill) "color" else "none"
                val style = shapeStyle(shapes)?.let { " s=\"" + it + "\"" }.orEmpty()
                "<shape " + common + style + " fillType=\"" + fillType +
                    "\" mediaFillMode=\"fill\">" + transform + shapes.joinToString("") { shapeXml(it, ip, op, ShapeMatrix.Identity, canvasWidth, canvasHeight) } + "</shape>"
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
                else "<embedScene " + common + " fillType=\"intrinsic\">" + transform +
                    sceneAssetXml(asset, fps, assets) + "</embedScene>"
            }
            else -> raw ?: "<nullobj " + common + " type=\"null\"/>"
        }
    }

    private fun sceneAssetXml(asset: JsonObj, fps: Double, assets: JsonArr?): String {
        val w = asset.int("w") ?: 512
        val h = asset.int("h") ?: 512
        val layers = asset.arr("layers")?.items?.filterIsInstance<JsonObj>()?.asReversed()?.joinToString("\n") {
            layerXml(it, fps, assets, w.toDouble(), h.toDouble())
        }.orEmpty()
        return "<scene title=\"" + esc(asset.string("nm") ?: "") + "\" width=\"" + w +
            "\" height=\"" + h + "\" fps=\"" + fmt(fps) + "\" totalTime=\"3000\">" + layers + "</scene>"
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

    private fun transformXml(ks: JsonObj?, ip: Double, op: Double): String {
        if (ks == null) return "<transform><location value=\"0,0,0\"/></transform>"
        val out = StringBuilder("<transform>")
        out.append(propXml("pivot", ks.obj("a"), ip, op))
        out.append(propXml("location", ks.obj("p"), ip, op))
        out.append(propXml("scale", ks.obj("s"), ip, op, 0.01))
        out.append(propXml("rotation", ks.obj("r"), ip, op))
        out.append(propXml("opacity", ks.obj("o"), ip, op, 0.01))
        out.append("</transform>")
        return out.toString()
    }

    private fun propXml(tag: String, prop: JsonObj?, ip: Double, op: Double, factor: Double = 1.0): String {
        if (prop == null) return ""
        val value = prop["k"]
        val frames = value as? JsonArr
        if (frames != null && frames.items.firstOrNull() is JsonObj && (frames.items.first() as JsonObj).has("t")) {
            val span = (op - ip).takeIf { it > 0.0 } ?: 1.0
            val body = frames.items.filterIsInstance<JsonObj>().joinToString("") { frame ->
                val t = ((frame.double("t") ?: ip) - ip) / span
                "<kf t=\"" + fmt(t.coerceIn(0.0, 1.0)) + "\" v=\"" + esc(valueString(frame["s"], factor)) + "\"/>"
            }
            return "<" + tag + ">" + body + "</" + tag + ">"
        }
        return "<" + tag + " value=\"" + esc(valueString(value, factor)) + "\"/>"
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

    /** Convert native Lottie primitives to path geometry after applying every parent group transform. */
    private fun primitiveShapeXml(item: JsonObj, matrix: ShapeMatrix, rounded: Boolean): String {
        fun vector(name: String, fallback: Pair<Double, Double>): Pair<Double, Double> {
            val raw = item.obj(name)?.get("k") ?: return fallback
            val sample = if (raw is JsonArr && raw.items.firstOrNull() is JsonObj) {
                (raw.items.first() as JsonObj)["s"]
            } else raw
            val values = when (sample) {
                is JsonArr -> sample.toDoubles()
                is JsonObj -> sample.arr("k")?.toDoubles().orEmpty()
                else -> emptyList()
            }
            return (values.getOrNull(0) ?: fallback.first) to (values.getOrNull(1) ?: fallback.second)
        }
        val center = vector("p", 0.0 to 0.0)
        val size = vector("s", 0.0 to 0.0)
        val rx = kotlin.math.abs(size.first) / 2.0
        val ry = kotlin.math.abs(size.second) / 2.0
        if (rx <= 0.0 || ry <= 0.0) return ""
        fun xy(x: Double, y: Double): String {
            val point = matrix.point(center.first + x, center.second + y)
            return fmt(point.first) + "," + fmt(point.second)
        }
        val commands = if (!rounded) {
            val k = 0.5522847498307936
            listOf(
                "M " + xy(0.0, -ry),
                "C " + xy(k * rx, -ry) + " " + xy(rx, -k * ry) + " " + xy(rx, 0.0),
                "C " + xy(rx, k * ry) + " " + xy(k * rx, ry) + " " + xy(0.0, ry),
                "C " + xy(-k * rx, ry) + " " + xy(-rx, k * ry) + " " + xy(-rx, 0.0),
                "C " + xy(-rx, -k * ry) + " " + xy(-k * rx, -ry) + " " + xy(0.0, -ry),
                "Z",
            )
        } else {
            val rawRadius = numberValue(item.obj("r")?.get("k")) ?: 0.0
            val radius = rawRadius.coerceIn(0.0, minOf(rx, ry))
            if (radius <= 0.0) {
                listOf(
                    "M " + xy(-rx, -ry), "L " + xy(rx, -ry), "L " + xy(rx, ry),
                    "L " + xy(-rx, ry), "Z",
                )
            } else {
                val k = 0.5522847498307936
                val c = radius * k
                listOf(
                    "M " + xy(-rx + radius, -ry),
                    "L " + xy(rx - radius, -ry),
                    "C " + xy(rx - radius + c, -ry) + " " + xy(rx, -ry + radius - c) + " " + xy(rx, -ry + radius),
                    "L " + xy(rx, ry - radius),
                    "C " + xy(rx, ry - radius + c) + " " + xy(rx - radius + c, ry) + " " + xy(rx - radius, ry),
                    "L " + xy(-rx + radius, ry),
                    "C " + xy(-rx + radius - c, ry) + " " + xy(-rx, ry - radius + c) + " " + xy(-rx, ry - radius),
                    "L " + xy(-rx, -ry + radius),
                    "C " + xy(-rx, -ry + radius - c) + " " + xy(-rx + radius - c, -ry) + " " + xy(-rx + radius, -ry),
                    "Z",
                )
            }
        }
        return "<path d=\"" + esc(commands.joinToString(" ")) + "\"/>"
    }

    private fun shapeXml(item: JsonObj, ip: Double, op: Double, parentMatrix: ShapeMatrix, canvasWidth: Double, canvasHeight: Double, groupOpacity: Double = 1.0): String = when (item.string("ty")) {
        "gr" -> {
            val children = item.arr("it")?.items?.filterIsInstance<JsonObj>().orEmpty()
            val transform = children.firstOrNull { it.string("ty") == "tr" }
            val matrix = transform?.let { parentMatrix * groupMatrix(it) } ?: parentMatrix
            val localOpacity = ((numberValue(transform?.obj("o")?.get("k")) ?: 100.0) / 100.0).coerceIn(0.0, 1.0)
            children.filter { it.string("ty") != "tr" }.joinToString("") { shapeXml(it, ip, op, matrix, canvasWidth, canvasHeight, groupOpacity * localOpacity) }
        }
        "sh" -> pathShapeXml(item, ip, op, parentMatrix)
        "fl" -> "<fillColor value=\"" + applyOpacity(colorHex(item.obj("c")?.get("k")), groupOpacity * ((numberValue(item.obj("o")?.get("k")) ?: 100.0) / 100.0)) + "\"/>"
        "gf" -> {
            val gradient = item.obj("g")
            val colorCount = (gradient?.int("p") ?: 2).coerceIn(2, 64)
            val values = gradient?.obj("k")?.get("k")?.let { value ->
                // Animated Lottie gradients store stop data in each keyframe's s/e
                // arrays. Use the first complete frame instead of falling back to
                // two synthetic colours when the top-level value is keyframed.
                when (value) {
                    is JsonArr -> {
                        val direct = value.toDoubles()
                        if (direct.size >= colorCount * 4) direct else {
                            val first = value.items.filterIsInstance<JsonObj>().firstOrNull()
                            first?.arr("s")?.toDoubles()?.takeIf { it.size >= colorCount * 4 }
                                ?: first?.arr("e")?.toDoubles().orEmpty()
                        }
                    }
                    is JsonObj -> {
                        val direct = value.arr("k")?.toDoubles().orEmpty()
                        if (direct.size >= colorCount * 4) direct else {
                            val first = value.arr("k")?.items?.filterIsInstance<JsonObj>()?.firstOrNull()
                            first?.arr("s")?.toDoubles()?.takeIf { it.size >= colorCount * 4 }
                                ?: first?.arr("e")?.toDoubles().orEmpty()
                        }
                    }
                    else -> emptyList()
                }
            }.orEmpty()
            val colorStops = (0 until colorCount).mapNotNull { index ->
                val offset = index * 4
                if (values.size < offset + 4) null else {
                    val position = values[offset].coerceIn(0.0, 1.0)
                    val color = colorHex(values.subList(offset + 1, offset + 4) + 1.0)
                    position to color
                }
            }
            val stops = if (colorStops.size >= 2) colorStops else listOf(0.0 to "#FF1F7AFF", 1.0 to "#FF8C40F0")
            val opacityValues = values.drop(colorCount * 4)
            val opacityStops = opacityValues.chunked(2).filter { it.size == 2 }
            val stopXml = stops.joinToString("") { (position, color) ->
                "<stop offset=\"" + fmt(position) + "\" color=\"" + color + "\"/>"
            }
            val opacityXml = opacityStops.joinToString("") { pair ->
                "<opacityStop offset=\"" + fmt(pair[0]) + "\" opacity=\"" + fmt(pair[1]) + "\"/>"
            }
            fun transformedPoint(raw: String, fallback: Pair<Double, Double>): String {
                val parts = raw.split(',').mapNotNull { it.trim().toDoubleOrNull() }
                val local = (parts.getOrNull(0) ?: fallback.first) to (parts.getOrNull(1) ?: fallback.second)
                val point = parentMatrix.point(local.first, local.second)
                return fmt(point.first) + "," + fmt(point.second)
            }
            val start = transformedPoint(valueString(item.obj("s")?.get("k")), 0.0 to 0.0)
            val end = transformedPoint(valueString(item.obj("e")?.get("k")), 100.0 to 0.0)
            val type = if ((item.int("t") ?: 1) == 2) "radial" else "linear"
            val highlight = item.obj("h")?.get("k")?.let { valueString(it) }.orEmpty()
            val angle = item.obj("a")?.get("k")?.let { valueString(it) }.orEmpty()
            val opacity = fmt(((numberValue(item.obj("o")?.get("k")) ?: 100.0) * groupOpacity).coerceIn(0.0, 100.0))
            "<gradient type=\"" + type + "\" coordinateSpace=\"layer\" canvasSize=\"" +
                fmt(canvasWidth) + "," + fmt(canvasHeight) + "\" start=\"" + esc(start) + "\" end=\"" + esc(end) +
                "\" highlight=\"" + esc(highlight) + "\" angle=\"" + esc(angle) +
                "\" opacity=\"" + esc(opacity) + "\">" +
                stopXml + opacityXml + "</gradient>"
        }
        "st" -> "<path-stroke direction=\"centered\" join=\"round\"><color value=\"" +
            applyOpacity(colorHex(item.obj("c")?.get("k")), groupOpacity * ((numberValue(item.obj("o")?.get("k")) ?: 100.0) / 100.0)) + "\"/><size value=\"" +
            esc(valueString(item.obj("w")?.get("k"))) + "\"/></path-stroke>"
        "rc" -> primitiveShapeXml(item, parentMatrix, rounded = true)
        "el" -> primitiveShapeXml(item, parentMatrix, rounded = false)
        "sr" -> {
            val star = (item.int("sy") ?: 1) == 1
            val properties = if (star) listOf(
                "pointCount" to item.obj("pt")?.get("k"),
                "outerRadius" to item.obj("or")?.get("k"),
                "innerRadius" to item.obj("ir")?.get("k"),
                "offsetAngle" to item.obj("r")?.get("k"),
            ) else listOf(
                "sideCount" to item.obj("pt")?.get("k"),
                "radius" to item.obj("or")?.get("k"),
                "offsetAngle" to item.obj("r")?.get("k"),
            )
            properties.filter { it.second != null }.joinToString("") { (name, value) ->
                "<property name=\"" + name + "\" type=\"float\" value=\"" + esc(valueString(value)) + "\"/>"
            }
        }
        else -> ""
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

        val frames = (value as? JsonArr)?.items?.filterIsInstance<JsonObj>().orEmpty()
        val pathFrames = frames.mapNotNull { frame ->
            val path = when (val start = frame["s"]) {
                is JsonObj -> start
                is JsonArr -> start.items.firstOrNull() as? JsonObj
                else -> null
            }
            path?.let { frame to it }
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
            val outgoing = pathFrames[frameIndex].first.obj("o") ?: return ""
            val incoming = pathFrames.getOrNull(frameIndex + 1)?.first?.obj("i") ?: return ""
            val x1 = outgoing.double("x") ?: return ""
            val y1 = outgoing.double("y") ?: return ""
            val x2 = incoming.double("x") ?: return ""
            val y2 = incoming.double("y") ?: return ""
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
        val r = (values[0] * 255).toInt().coerceIn(0,255)
        val g = (values[1] * 255).toInt().coerceIn(0,255)
        val b = (values[2] * 255).toInt().coerceIn(0,255)
        val a = (values.getOrElse(3) { 1.0 } * 255).toInt().coerceIn(0,255)
        return String.format(Locale.US, "#%02X%02X%02X%02X", a, r, g, b)
    }

    private fun applyOpacity(color: String, multiplier: Double): String {
        val alpha = color.drop(1).take(2).toIntOrNull(16) ?: 255
        val adjusted = (alpha * multiplier.coerceIn(0.0, 1.0)).let { kotlin.math.roundToInt(it) }.coerceIn(0, 255)
        return "#" + String.format(Locale.US, "%02X", adjusted) + color.drop(3)
    }

    private fun colorHex(values: List<Double>): String {
        val a = (values.getOrElse(3) { 1.0 } * 255).toInt().coerceIn(0,255)
        val r = (values.getOrElse(0) { 1.0 } * 255).toInt().coerceIn(0,255)
        val g = (values.getOrElse(1) { 1.0 } * 255).toInt().coerceIn(0,255)
        val b = (values.getOrElse(2) { 1.0 } * 255).toInt().coerceIn(0,255)
        return String.format(Locale.US, "#%02X%02X%02X%02X", a, r, g, b)
    }

    private fun JsonArr.toDoubles(): List<Double> = items.flatMap { value ->
        when (value) {
            is JsonNum -> listOf(value.value.toDouble())
            is JsonArr -> value.toDoubles()
            else -> emptyList()
        }
    }
    private fun fmt(v: Double): String = String.format(Locale.US, "%.6f", v)
    private fun esc(s: String): String = s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&apos;")
}

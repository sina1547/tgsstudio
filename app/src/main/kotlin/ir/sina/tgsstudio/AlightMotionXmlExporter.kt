package ir.sina.tgsstudio

import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.json.*
import java.util.Locale
import kotlin.math.ceil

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
        attrs["totalTime"] = timeEndMs(document.durationFrames, document.frameRate).toString()
        if (attrs["bgcolor"].isNullOrBlank()) attrs["bgcolor"] = "#00000000"
        val header = attrs.entries.joinToString(" ") { it.key + "=\"" + esc(it.value) + "\"" }
        val assets = root.arr("assets")
        val body = root.arr("layers")?.items?.filterIsInstance<JsonObj>()?.asReversed()?.joinToString("\n") {
            layerXml(it, document.frameRate, assets)
        }.orEmpty()
        return ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<scene " + header + ">\n" + body + "\n</scene>")
            .toByteArray(Charsets.UTF_8)
    }

    private fun layerXml(layer: JsonObj, fps: Double, assets: JsonArr?): String {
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
        val pivotModeAttribute = if (type == 0) " tgsPivotMode=\"amCentered\"" else ""
        val common = "id=\"" + id + "\" label=\"" + esc(name) + "\" startTime=\"" +
            timeStartMs(ip, fps).toString() + "\" endTime=\"" +
            timeEndMs(op, fps).toString() + "\"" + pivotModeAttribute + parentAttribute + hiddenAttribute + blendAttribute
        val precompAsset = if (type == 0) {
            val ref = layer.string("refId")
            assets?.items?.filterIsInstance<JsonObj>()?.firstOrNull { it.string("id") == ref && it.arr("layers") != null }
        } else null
        val transform = if (precompAsset != null) {
            embedSceneTransformXml(layer.obj("ks"), ip, op, precompAsset.int("w") ?: 512, precompAsset.int("h") ?: 512)
        } else transformXml(layer.obj("ks"), ip, op)
        return when (type) {
            4 -> {
                val shapes = layer.arr("shapes")?.items?.filterIsInstance<JsonObj>().orEmpty()
                val fill = shapes.any { hasKind(it, "fl") || hasKind(it, "gf") }
                val style = shapeStyle(shapes)?.let { " s=\"" + it + "\"" }.orEmpty()
                "<shape " + common + style + " fillType=\"" + (if (fill) "color" else "none") +
                    "\" mediaFillMode=\"fill\">" + transform + shapes.joinToString("") { shapeXml(it, ip, op, ShapeMatrix.Identity) } + "</shape>"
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
                val asset = precompAsset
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
            layerXml(it, fps, assets)
        }.orEmpty()
        val endFrame = asset.arr("layers")?.items?.filterIsInstance<JsonObj>()?.maxOfOrNull { it.double("op") ?: 0.0 } ?: fps * 3.0
        return "<scene title=\"" + esc(asset.string("nm") ?: "") + "\" width=\"" + w +
            "\" height=\"" + h + "\" fps=\"" + fmt(fps) + "\" totalTime=\"" + timeEndMs(endFrame, fps) + "\">" + layers + "</scene>"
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
     * Alight Motion embedScene coordinates are centred on the nested canvas.
     * Convert Lottie's anchor/position pair to that convention before writing
     * XML, otherwise a non-centre Lottie anchor shifts the whole precomp.
     */
    private fun embedSceneTransformXml(ks: JsonObj?, ip: Double, op: Double, width: Int, height: Int): String {
        if (ks == null) return "<transform><location value=\"${width / 2.0},${height / 2.0},0.000000\"/></transform>"
        val anchor = propertyValuesAt(ks.obj("a"), ip, listOf(0.0, 0.0))
        val position = propertyValuesAt(ks.obj("p"), ip, listOf(width / 2.0, height / 2.0))
        val scale = propertyValuesAt(ks.obj("s"), ip, listOf(100.0, 100.0))
        val rotation = propertyValuesAt(ks.obj("r"), ip, listOf(0.0)).firstOrNull() ?: 0.0
        val sx = scale.getOrElse(0) { 100.0 } / 100.0
        val sy = scale.getOrElse(1) { 100.0 } / 100.0
        val radians = Math.toRadians(rotation)
        val dx = width / 2.0 - anchor.getOrElse(0) { 0.0 }
        val dy = height / 2.0 - anchor.getOrElse(1) { 0.0 }
        val compensatedX = position.getOrElse(0) { width / 2.0 } +
            kotlin.math.cos(radians) * sx * dx - kotlin.math.sin(radians) * sy * dy
        val compensatedY = position.getOrElse(1) { height / 2.0 } +
            kotlin.math.sin(radians) * sx * dx + kotlin.math.cos(radians) * sy * dy
        val out = StringBuilder("<transform>")
        out.append("<pivot value=\"").append(fmt(width / 2.0)).append(",").append(fmt(height / 2.0)).append("\"/>")
        val animated = listOf("a", "p", "s", "r").any { hasAnimatedProperty(ks.obj(it)) }
        if (!animated) {
            out.append("<location value=\"").append(fmt(compensatedX)).append(",").append(fmt(compensatedY)).append(",0.000000\"/>")
        } else {
            val frames = (listOf("a", "p", "s", "r").flatMap { propertyKeyframes(ks.obj(it)).mapNotNull { frame -> frame.double("t") } } +
                listOf(ip, op)).filter { it >= ip && it <= op }.distinct().sorted()
            out.append("<location>")
            frames.forEach { frame ->
                val a = propertyValuesAt(ks.obj("a"), frame, listOf(0.0, 0.0))
                val p = propertyValuesAt(ks.obj("p"), frame, listOf(width / 2.0, height / 2.0))
                val s = propertyValuesAt(ks.obj("s"), frame, listOf(100.0, 100.0))
                val r = propertyValuesAt(ks.obj("r"), frame, listOf(0.0)).firstOrNull() ?: 0.0
                val sxAt = s.getOrElse(0) { 100.0 } / 100.0
                val syAt = s.getOrElse(1) { 100.0 } / 100.0
                val rad = Math.toRadians(r)
                val ox = width / 2.0 - a.getOrElse(0) { 0.0 }
                val oy = height / 2.0 - a.getOrElse(1) { 0.0 }
                val x = p.getOrElse(0) { width / 2.0 } + kotlin.math.cos(rad) * sxAt * ox - kotlin.math.sin(rad) * syAt * oy
                val y = p.getOrElse(1) { height / 2.0 } + kotlin.math.sin(rad) * sxAt * ox + kotlin.math.cos(rad) * syAt * oy
                val t = ((frame - ip) / (op - ip).coerceAtLeast(1.0)).coerceIn(0.0, 1.0)
                out.append("<kf t=\"").append(fmt(t)).append("\" v=\"").append(fmt(x)).append(",").append(fmt(y)).append(",0.000000\"/>")
            }
            out.append("</location>")
        }
        out.append(propXml("scale", ks.obj("s"), ip, op, 0.01))
        out.append(propXml("rotation", ks.obj("r"), ip, op))
        out.append(propXml("opacity", ks.obj("o"), ip, op, 0.01))
        out.append("</transform>")
        return out.toString()
    }

    private fun hasAnimatedProperty(prop: JsonObj?): Boolean =
        prop?.get("k") is JsonArr && propertyKeyframes(prop).isNotEmpty()

    private fun propertyKeyframes(prop: JsonObj?): List<JsonObj> =
        (prop?.get("k") as? JsonArr)?.items?.filterIsInstance<JsonObj>()?.filter { it.has("t") }.orEmpty()

    private fun propertyValuesAt(prop: JsonObj?, frame: Double, fallback: List<Double>): List<Double> {
        if (prop == null) return fallback
        val raw = prop["k"] ?: return fallback
        val keyframes = propertyKeyframes(prop)
        if (keyframes.isEmpty()) return when (raw) {
            is JsonArr -> raw.toDoubles().ifEmpty { fallback }
            is JsonNum -> listOf(raw.value.toDouble())
            else -> fallback
        }
        fun values(value: JsonValue?): List<Double> = when (value) {
            is JsonArr -> value.toDoubles()
            is JsonNum -> listOf(value.value.toDouble())
            else -> emptyList()
        }
        val first = keyframes.first()
        if (frame <= (first.double("t") ?: frame)) return values(first["s"] ?: first["e"]).ifEmpty { fallback }
        for (index in 0 until keyframes.size - 1) {
            val current = keyframes[index]
            val next = keyframes[index + 1]
            val t0 = current.double("t") ?: continue
            val t1 = next.double("t") ?: continue
            if (frame <= t1) {
                val start = values(current["s"] ?: current["e"]).ifEmpty { fallback }
                val end = values(current["e"] ?: next["s"]).ifEmpty { start }
                val fraction = if (t1 > t0) ((frame - t0) / (t1 - t0)).coerceIn(0.0, 1.0) else 0.0
                return (0 until maxOf(start.size, end.size)).map { i ->
                    val a = start.getOrElse(i) { start.lastOrNull() ?: 0.0 }
                    val b = end.getOrElse(i) { a }
                    a + (b - a) * fraction
                }
            }
        }
        return values(keyframes.last()["s"] ?: keyframes.last()["e"]).ifEmpty { fallback }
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

    private fun shapeXml(item: JsonObj, ip: Double, op: Double, parentMatrix: ShapeMatrix): String = when (item.string("ty")) {
        "gr" -> {
            val children = item.arr("it")?.items?.filterIsInstance<JsonObj>().orEmpty()
            val transform = children.firstOrNull { it.string("ty") == "tr" }
            val matrix = transform?.let { parentMatrix * groupMatrix(it) } ?: parentMatrix
            children.filter { it.string("ty") != "tr" }.joinToString("") { shapeXml(it, ip, op, matrix) }
        }
        "sh" -> pathShapeXml(item, ip, op, parentMatrix)
        "fl" -> {
            val opacity = combinedOpacityProperty(parentMatrix.opacityTracks, item.obj("o"), ip, op)
            "<fillColor value=\"" + colorHex(item.obj("c")?.get("k")) + "\">" +
                propXml("opacity", opacity, ip, op, 0.01) + "</fillColor>"
        }
        "gf" -> {
            val gradient = item.obj("g")
            val nums = gradient?.obj("k")?.get("k")?.let(::sampleGradientValues).orEmpty()
            val colorCount = (gradient?.int("p") ?: (nums.size / 4).coerceAtLeast(2)).coerceIn(2, 64)
            val first = if (nums.size >= 4) gradientStopColor(nums, colorCount, 0) else "#FF1F7AFF"
            val lastOffset = (colorCount - 1) * 4
            val last = if (nums.size >= lastOffset + 4) gradientStopColor(nums, colorCount, colorCount - 1) else "#FF8C40F0"
            val type = if ((item.int("t") ?: 1) == 2) "radial" else "linear"
            val startValues = item.obj("s")?.get("k")?.let(::sampleGradientValues).orEmpty()
            val endValues = item.obj("e")?.get("k")?.let(::sampleGradientValues).orEmpty()
            val transformedStart = if (startValues.size >= 2) parentMatrix.point(startValues[0], startValues[1]).let { listOf(it.first, it.second) + startValues.drop(2) } else startValues
            val transformedEnd = if (endValues.size >= 2) parentMatrix.point(endValues[0], endValues[1]).let { listOf(it.first, it.second) + endValues.drop(2) } else endValues
            val start = if (transformedStart.isNotEmpty()) transformedStart.joinToString(",") { fmt(it) } else valueString(item.obj("s")?.get("k"))
            val end = if (transformedEnd.isNotEmpty()) transformedEnd.joinToString(",") { fmt(it) } else valueString(item.obj("e")?.get("k"))
            val highlight = valueString(item.obj("h")?.get("k") ?: JsonNum(0.0))
            val angle = valueString(item.obj("a")?.get("k") ?: JsonNum(0.0))
            val stops = nums.joinToString(",") { fmt(it) }
            val opacity = combinedOpacityProperty(parentMatrix.opacityTracks, item.obj("o"), ip, op)
            val native = "<gradient coordMode=\"" + gradientCoordMode(transformedStart, transformedEnd) + "\" type=\"" + type + "\" startColor=\"" + first + "\" endColor=\"" + last +
                "\" start=\"" + esc(start) + "\" end=\"" + esc(end) + "\" stopCount=\"" +
                colorCount + "\" stops=\"" + esc(stops) + "\" highlight=\"" + esc(highlight) +
                "\" angle=\"" + esc(angle) + "\">" + propXml("opacity", opacity, ip, op, 0.01) + "</gradient>"
            native + multiColorGradientEffect(nums, colorCount, transformedStart, transformedEnd)
        }
        "st" -> {
            val opacity = combinedOpacityProperty(parentMatrix.opacityTracks, item.obj("o"), ip, op)
            "<path-stroke direction=\"centered\" join=\"round\"><color value=\"" +
                colorHex(item.obj("c")?.get("k")) + "\"/>" +
                propXml("size", item.obj("w"), ip, op) +
                propXml("opacity", opacity, ip, op, 0.01) + "</path-stroke>"
        }
        "gs" -> {
            val gradient = item.obj("g")
            val nums = gradient?.obj("k")?.get("k")?.let(::sampleGradientValues).orEmpty()
            val colorCount = (gradient?.int("p") ?: (nums.size / 4).coerceAtLeast(2)).coerceIn(2, 64)
            val first = if (nums.size >= 4) gradientStopColor(nums, colorCount, 0) else "#FF1F7AFF"
            val lastOffset = (colorCount - 1) * 4
            val last = if (nums.size >= lastOffset + 4) gradientStopColor(nums, colorCount, colorCount - 1) else "#FF8C40F0"
            val type = if ((item.int("t") ?: 1) == 2) "radial" else "linear"
            val startValues = item.obj("s")?.get("k")?.let(::sampleGradientValues).orEmpty()
            val endValues = item.obj("e")?.get("k")?.let(::sampleGradientValues).orEmpty()
            val transformedStart = if (startValues.size >= 2) parentMatrix.point(startValues[0], startValues[1]).let { listOf(it.first, it.second) + startValues.drop(2) } else startValues
            val transformedEnd = if (endValues.size >= 2) parentMatrix.point(endValues[0], endValues[1]).let { listOf(it.first, it.second) + endValues.drop(2) } else endValues
            val start = if (transformedStart.isNotEmpty()) transformedStart.joinToString(",") { fmt(it) } else valueString(item.obj("s")?.get("k"))
            val end = if (transformedEnd.isNotEmpty()) transformedEnd.joinToString(",") { fmt(it) } else valueString(item.obj("e")?.get("k"))
            val highlight = valueString(item.obj("h")?.get("k") ?: JsonNum(0.0))
            val angle = valueString(item.obj("a")?.get("k") ?: JsonNum(0.0))
            val stops = nums.joinToString(",") { fmt(it) }
            val opacity = combinedOpacityProperty(parentMatrix.opacityTracks, item.obj("o"), ip, op)
            val width = propXml("size", item.obj("w"), ip, op)
            val opacityXml = propXml("opacity", opacity, ip, op, 0.01)
            val gradientXml = "<gradient coordMode=\"" + gradientCoordMode(transformedStart, transformedEnd) + "\" type=\"" + type + "\" startColor=\"" + first + "\" endColor=\"" + last +
                "\" start=\"" + esc(start) + "\" end=\"" + esc(end) + "\" stopCount=\"" +
                colorCount + "\" stops=\"" + esc(stops) + "\" highlight=\"" + esc(highlight) +
                "\" angle=\"" + esc(angle) + "\"/>"
            "<path-stroke direction=\"centered\" join=\"round\">" + width + opacityXml + gradientXml + "</path-stroke>"
        }
        "rc", "el", "sr" -> primitivePathXml(item, parentMatrix)
        else -> ""
    }

    private fun primitivePathXml(item: JsonObj, parentMatrix: ShapeMatrix): String {
        fun values(key: String, fallback: List<Double>): List<Double> {
            val raw = item.obj(key)?.get("k") ?: return fallback
            val sample = if (raw is JsonArr && raw.items.firstOrNull() is JsonObj) (raw.items.first() as JsonObj)["s"] else raw
            return when (sample) {
                is JsonArr -> sample.toDoubles()
                is JsonNum -> listOf(sample.value.toDouble())
                else -> fallback
            }
        }
        val position = values("p", listOf(0.0, 0.0))
        val matrix = parentMatrix * ShapeMatrix(1.0, 0.0, 0.0, 1.0,
            position.getOrElse(0) { 0.0 }, position.getOrElse(1) { 0.0 })
        fun point(x: Double, y: Double): String {
            val p = matrix.point(x, y)
            return fmt(p.first) + " " + fmt(p.second)
        }
        val d = when (item.string("ty")) {
            "rc" -> {
                val size = values("s", listOf(100.0, 100.0))
                val w = size.getOrElse(0) { 100.0 }.coerceAtLeast(0.0) / 2.0
                val h = size.getOrElse(1) { w * 2.0 }.coerceAtLeast(0.0) / 2.0
                val radius = values("r", listOf(0.0)).firstOrNull()?.coerceIn(0.0, minOf(w, h)) ?: 0.0
                if (radius <= 0.0) "M " + point(-w, -h) + " L " + point(w, -h) + " L " +
                    point(w, h) + " L " + point(-w, h) + " Z"
                else {
                    val k = 0.5522847498307936
                    "M " + point(-w + radius, -h) + " L " + point(w - radius, -h) +
                    " C " + point(w - radius + k * radius, -h) + " " + point(w, -h + radius - k * radius) +
                    " " + point(w, -h + radius) + " L " + point(w, h - radius) +
                    " C " + point(w, h - radius + k * radius) + " " + point(w - radius + k * radius, h) +
                    " " + point(w - radius, h) + " L " + point(-w + radius, h) +
                    " C " + point(-w + radius - k * radius, h) + " " + point(-w, h - radius + k * radius) +
                    " " + point(-w, h - radius) + " L " + point(-w, -h + radius) +
                    " C " + point(-w, -h + radius - k * radius) + " " + point(-w + radius - k * radius, -h) +
                    " " + point(-w + radius, -h) + " Z"
                }
            }
            "el" -> {
                val size = values("s", listOf(100.0, 100.0))
                val rx = size.getOrElse(0) { 100.0 } / 2.0
                val ry = size.getOrElse(1) { size.getOrElse(0) { 100.0 } } / 2.0
                val k = 0.5522847498307936
                "M " + point(0.0, -ry) + " C " + point(k * rx, -ry) + " " + point(rx, -k * ry) +
                    " " + point(rx, 0.0) + " C " + point(rx, k * ry) + " " + point(k * rx, ry) +
                    " " + point(0.0, ry) + " C " + point(-k * rx, ry) + " " + point(-rx, k * ry) +
                    " " + point(-rx, 0.0) + " C " + point(-rx, -k * ry) + " " + point(-k * rx, -ry) +
                    " " + point(0.0, -ry) + " Z"
            }
            "sr" -> {
                val count = values("pt", listOf(5.0)).firstOrNull()?.toInt()?.coerceIn(3, 64) ?: 5
                val star = (item.int("sy") ?: 1) == 1
                val outer = values("or", listOf(100.0)).firstOrNull() ?: 100.0
                val inner = values("ir", listOf(outer / 2.0)).firstOrNull() ?: outer / 2.0
                val rotation = Math.toRadians(values("r", listOf(0.0)).firstOrNull() ?: 0.0) - Math.PI / 2.0
                val vertices = if (star) count * 2 else count
                (0 until vertices).joinToString(" ") { i ->
                    val radius = if (star && i % 2 == 1) inner else outer
                    val angle = rotation + 2.0 * Math.PI * i / vertices
                    (if (i == 0) "M " else "L ") + point(kotlin.math.cos(angle) * radius, kotlin.math.sin(angle) * radius)
                } + " Z"
            }
            else -> ""
        }
        return if (d.isBlank()) "" else "<path d=\"" + esc(d) + "\"/>"
    }

    private data class ShapeMatrix(
        val a: Double, val b: Double, val c: Double, val d: Double, val tx: Double, val ty: Double,
        val opacityTracks: List<JsonObj> = emptyList(),
    ) {
        fun point(x: Double, y: Double): Pair<Double, Double> = (a * x + c * y + tx) to (b * x + d * y + ty)
        fun vector(x: Double, y: Double): Pair<Double, Double> = (a * x + c * y) to (b * x + d * y)
        operator fun times(other: ShapeMatrix) = ShapeMatrix(
            a * other.a + c * other.b, b * other.a + d * other.b,
            a * other.c + c * other.d, b * other.c + d * other.d,
            a * other.tx + c * other.ty + tx, b * other.tx + d * other.ty + ty,
            opacityTracks + other.opacityTracks,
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
            position.getOrElse(1) { 0.0 } - b * ax - d * ay,
            listOfNotNull(transform.obj("o")))
    }

    private fun gradientCoordMode(start: List<Double>, end: List<Double>): String =
        if ((start.take(2) + end.take(2)).all { it in -1.0..1.0 }) "normalized" else "absolute"

    /** Combine nested shape-group opacity tracks with the style's own opacity. */
    private fun combinedOpacityProperty(tracks: List<JsonObj>, own: JsonObj?, ip: Double, op: Double): JsonObj? {
        val properties = tracks + listOfNotNull(own)
        if (properties.isEmpty()) return null
        fun opacityAt(frame: Double): Double = properties.fold(100.0) { total, property ->
            total * (propertyValuesAt(property, frame, listOf(100.0)).firstOrNull() ?: 100.0) / 100.0
        }
        if (properties.none(::hasAnimatedProperty)) return JsonObj(linkedMapOf("k" to JsonNum(opacityAt(ip))))
        val times = (properties.flatMap { propertyKeyframes(it).mapNotNull { frame -> frame.double("t") } } +
            listOf(ip, op)).filter { it >= ip && it <= op }.distinct().sorted()
        fun jNum(value: Double) = JsonNum(value)
        fun jArr(value: Double) = JsonArr(mutableListOf<JsonValue>(jNum(value)))
        fun jObj(vararg values: Pair<String, JsonValue>) = JsonObj(linkedMapOf(*values))
        val frames = JsonArr()
        times.forEach { frame ->
            frames.items += jObj("t" to jNum(frame), "s" to jArr(opacityAt(frame)))
        }
        return jObj("a" to jNum(1.0), "k" to frames)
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

    /** Read static or animated Lottie property values without collapsing a gradient to its endpoints. */
    private fun sampleGradientValues(value: JsonValue?): List<Double> = when (value) {
        is JsonArr -> {
            val first = value.items.firstOrNull()
            if (first is JsonObj && first.has("t")) {
                sampleGradientValues(first["s"] ?: first["e"])
            } else value.toDoubles()
        }
        is JsonObj -> sampleGradientValues(value["k"])
        else -> emptyList()
    }

    private fun gradientStopColor(values: List<Double>, colorCount: Int, index: Int): String {
        val offset = index * 4
        if (values.size < offset + 4) return "#FFFFFFFF"
        val position = values[offset]
        val alphaStops = values.drop(colorCount * 4).chunked(2)
            .filter { it.size == 2 }.map { it[0] to it[1] }.sortedBy { it.first }
        val alpha = when {
            alphaStops.isEmpty() -> 1.0
            position <= alphaStops.first().first -> alphaStops.first().second
            position >= alphaStops.last().first -> alphaStops.last().second
            else -> {
                val pair = alphaStops.zipWithNext().firstOrNull { (a, b) -> position >= a.first && position <= b.first }
                if (pair == null || pair.second.first <= pair.first.first) pair?.second?.second ?: 1.0
                else pair.first.second + (pair.second.second - pair.first.second) *
                    ((position - pair.first.first) / (pair.second.first - pair.first.first))
            }
        }
        return colorHex(listOf(values[offset + 1], values[offset + 2], values[offset + 3], alpha.coerceIn(0.0, 1.0)))
    }

    /** AM's native gradient node renders two endpoints; retain 3/4-stop artwork with its native gradient effects too. */
    private fun multiColorGradientEffect(
        values: List<Double>,
        colorCount: Int,
        start: List<Double>,
        end: List<Double>,
    ): String {
        if (colorCount !in 3..4 || values.size < colorCount * 4) return ""
        val colors = List(colorCount) { index -> gradientStopColor(values, colorCount, index) }
        val offsets = List(colorCount) { values[it * 4].coerceIn(0.0, 1.0) }
        val sx = start.getOrElse(0) { 0.0 }
        val sy = start.getOrElse(1) { 0.0 }
        val ex = end.getOrElse(0) { 100.0 }
        val ey = end.getOrElse(1) { 0.0 }
        val angle = Math.toDegrees(kotlin.math.atan2(ey - sy, ex - sx))
        val scale = (kotlin.math.hypot(ex - sx, ey - sy) / 100.0).coerceAtLeast(0.01)
        return if (colorCount == 3) {
            """<effect id="com.alightcreative.3colorgrad" locallyApplied="true">
                <property name="color1" type="color" value="${colors[0]}"/>
                <property name="color2" type="color" value="${colors[1]}"/>
                <property name="color3" type="color" value="${colors[2]}"/>
                <property name="progressa" type="float" value="${fmt(offsets[1])}"/>
                <property name="progressb" type="float" value="${fmt(maxOf(offsets[1], offsets[2]))}"/>
                <property name="offsetx" type="float" value="0.000000"/>
                <property name="scale" type="float" value="${fmt(scale)}"/>
                <property name="alpha" type="float" value="1.000000"/>
                <property name="angle" type="float" value="${fmt(angle)}"/>
                <property name="bright" type="float" value="1.000000"/>
                <property name="blendMode" type="int" value="0"/>
                <property name="alphab" type="float" value="1.000000"/>
            </effect>"""
        } else {
            """<effect id="com.alightcreative.fourcolorgradient" locallyApplied="true">
                <property name="color1" type="color" value="${colors[0]}"/>
                <property name="offset1" type="vec2" value="${fmt(sx)},${fmt(sy)}"/>
                <property name="color2" type="color" value="${colors[1]}"/>
                <property name="offset2" type="vec2" value="${fmt(ex)},${fmt(sy)}"/>
                <property name="color3" type="color" value="${colors[2]}"/>
                <property name="offset3" type="vec2" value="${fmt(sx)},${fmt(ey)}"/>
                <property name="color4" type="color" value="${colors[3]}"/>
                <property name="blend" type="float" value="1.000000"/>
                <property name="alpha" type="float" value="1.000000"/>
                <property name="blendMode" type="int" value="0"/>
            </effect>"""
        }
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
    /** Native AbsentMotion scene times are inclusive integer milliseconds; Lottie out-points are exclusive. */
    private fun timeStartMs(frame: Double, fps: Double): Long =
        ceil(frame.coerceAtLeast(0.0) * 1000.0 / fps.coerceAtLeast(1.0)).toLong()

    private fun timeEndMs(outFrame: Double, fps: Double): Long =
        (timeStartMs(outFrame, fps) - 1L).coerceAtLeast(0L)

    private fun fmt(v: Double): String = String.format(Locale.US, "%.6f", v)
    private fun esc(s: String): String = s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&apos;")
}

package ir.sina.tgsstudio

import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.json.*
import ir.sina.tgsstudio.editor.Creator
import ir.sina.tgsstudio.editor.PathOps
import ir.sina.tgsstudio.editor.SvgPath
import ir.sina.tgsstudio.renderer.Rgba
import ir.sina.tgsstudio.renderer.Bezier
import ir.sina.tgsstudio.editor.bezierJson
import ir.sina.tgsstudio.editor.staticPathProp
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import java.io.StringReader
import kotlin.math.roundToInt

internal data class AlightXmlImportResult(
    val document: LottieDocument,
    val importedLayers: Int,
    val skippedLayers: Int,
    val skippedEffects: Int,
    val skippedMedia: Int,
    /** Font families referenced by XML but not embedded as font files in the project. */
    val fontWarnings: List<String> = emptyList(),
)

/** Standalone adapter for Alight Motion scene XML; it does not depend on Alight Motion code. */
internal object AlightMotionXmlImporter {
    private const val MAX_XML_BYTES = 32 * 1024 * 1024
    private val layerTags = setOf("shape", "rect", "rectangle", "ellipse", "circle", "star", "polygon", "triangle", "text", "color", "solid", "solidcolor", "group", "layer", "embedscene", "media", "image", "audio", "nullobj", "drawing")
    private val shapeTags = setOf("shape", "rect", "rectangle", "ellipse", "circle", "star", "polygon", "triangle")

    fun parse(bytes: ByteArray, fallbackName: String): AlightXmlImportResult {
        require(bytes.isNotEmpty() && bytes.size <= MAX_XML_BYTES) { "XML project must be between 1 byte and 32 MB." }
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { isExpandEntityReferences = false }
            runCatching { isXIncludeAware = false }
            // Android's built-in DocumentBuilderFactory does not implement every JAXP feature.
            // Apply supported protections without making otherwise valid XML imports fail.
            safeSetFeature("http://javax.xml.XMLConstants/feature/secure-processing", true)
            safeSetFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            safeSetFeature("http://xml.org/sax/features/external-general-entities", false)
            safeSetFeature("http://xml.org/sax/features/external-parameter-entities", false)
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
        }
        val root = try {
            factory.newDocumentBuilder().apply {
                // Final defense on Android implementations that ignore unsupported JAXP flags.
                setEntityResolver { _, _ -> InputSource(StringReader("")) }
            }.parse(ByteArrayInputStream(bytes)).documentElement
        } catch (error: Exception) {
            throw IllegalArgumentException("XML قابل‌خواندن نیست: ${error.message ?: error.javaClass.simpleName}", error)
        }
        val allElements = root.descendants(includeSelf = true)
        val scene = allElements.firstOrNull { it.localTag() in setOf("scene", "composition", "project", "document") } ?: root
        val width = scene.intAttr("width", scene.intAttr("w", 512)).coerceIn(16, 4096)
        val height = scene.intAttr("height", scene.intAttr("h", 512)).coerceIn(16, 4096)
        val fps = scene.doubleAttr("fps", scene.doubleAttr("frameRate", 30.0)).coerceIn(1.0, 120.0)
        val name = scene.getAttribute("title").ifBlank { scene.getAttribute("name").ifBlank { fallbackName } }
        val sceneEndMs = scene.doubleAttr("totalTime", scene.doubleAttr("duration", 0.0)).takeIf { it > 0.0 }
            ?: scene.elements().maxOfOrNull { it.doubleAttr("endTime", it.doubleAttr("end", 0.0)) }?.takeIf { it > 0.0 } ?: 3000.0
        val durationFrames = (sceneEndMs * fps / 1000.0).coerceAtLeast(1.0)
        val parsedBackground = parseColor(scene.getAttribute("bgcolor").ifBlank { scene.getAttribute("background") })
        val bg = if (parsedBackground == null || parsedBackground.a <= 0.001) "transparent" else
            "#%02X%02X%02X".format((parsedBackground.r * 255).roundToInt(), (parsedBackground.g * 255).roundToInt(), (parsedBackground.b * 255).roundToInt())
        val doc = Creator.blankDocument(name, width, height, fps, bg)
        doc.inPoint = 0.0
        doc.outPoint = durationFrames

        val assets = JsonArr()
        val fonts = linkedMapOf<String, JsonObj>()
        val fontWarnings = linkedSetOf<String>()
        var imported = 0
        var skipped = 0
        var effects = 0
        var media = 0
        var generatedAssetId = 1
        val usedAssetIds = linkedSetOf<String>()

        fun uniqueAssetId(sourceId: String): String {
            val base = sourceId.ifBlank { "am_precomp_${generatedAssetId++}" }
            if (usedAssetIds.add(base)) return base
            var suffix = 2
            while (true) {
                val candidate = "${base}_${suffix++}"
                if (usedAssetIds.add(candidate)) return candidate
            }
        }

        fun countOwnEffects(layer: Element): Int {
            var count = 0
            fun visit(parent: Element) {
                parent.elements().forEach { child ->
                    // Effects belong to the nearest layer; do not count nested scene layers
                    // here because each one is visited independently by buildSceneLayers.
                    if (child.localTag() in layerTags) return@forEach
                    if (child.localTag() == "effect" && !(layer.localTag() == "shape" && isDrawProgress(child))) count++
                    visit(child)
                }
            }
            visit(layer)
            return count
        }

        fun makeMedia(element: Element, index: Int, label: String, start: Double, end: Double, transform: JsonObj): JsonObj {
            val source = element.getAttribute("src").ifBlank { element.getAttribute("path") }.trim()
            val mediaType = element.getAttribute("type").lowercase()
            val extension = source.substringBefore('?').substringAfterLast('.', "").lowercase()
            val isVideo = mediaType.contains("video") || extension in setOf("mp4", "mov", "m4v", "mkv", "webm", "avi")
            val embeddedImage = source.startsWith("data:image/") && source.contains(";base64,")
            val width = element.intAttr("width", element.intAttr("w", 0)).coerceAtLeast(0)
            val height = element.intAttr("height", element.intAttr("h", 0)).coerceAtLeast(0)
            val assetId = uniqueAssetId(element.getAttribute("id").ifBlank { "am_media_$index" })
            val asset = obj(
                "id" to str(assetId), "nm" to str(label),
                "w" to num(width), "h" to num(height),
                "p" to str(source), "e" to num(if (embeddedImage) 1 else 0),
            )
            if (isVideo && source.isNotBlank()) asset.putString("sinaVideoPath", source)
            else if (!embeddedImage && source.isNotBlank()) asset.putString("sinaImagePath", source)
            assets.items += asset
            if (!embeddedImage) media++
            return baseLayer(index, 2, label, start, end, transform).also { layer ->
                layer.putString("refId", assetId)
                layer.putInt("sw", width)
                layer.putInt("sh", height)
                layer.putString("_amXml", element.toXml())
                layer.putString("_amMediaSource", source)
            }
        }

        fun buildSceneLayers(container: Element, canvasWidth: Int, canvasHeight: Int, endMs: Double, countAsImported: Boolean = true): JsonArr {
            val result = JsonArr()
            val centres = HashMap<Int, Pair<Double, Double>>()
            fun collectLayerElements(parent: Element): List<Element> = parent.elements().flatMap { child ->
                val tag = child.localTag()
                when {
                    // A scene-level group is a real layer with its own transform and opacity.
                    // Keep it intact so buildSceneLayers can turn its children into a precomp;
                    // flattening it here discards the group transform and changes child placement.
                    tag == "group" -> listOf(child)
                    tag in setOf("layers", "layer") -> collectLayerElements(child)
                    // A nested color node inside a generic wrapper is styling, not a full-canvas layer.
                    tag == "color" && parent.localTag() in setOf("layer", "group") -> emptyList()
                    tag in layerTags -> listOf(child)
                    else -> emptyList()
                }
            }
            // Alight Motion stores siblings bottom-to-top; Lottie stores them top-to-bottom.
            // Reverse once here so the native renderer's bottom-first traversal reproduces AM's
            // original compositing order. The same reordered indices are used by parent links.
            val children = collectLayerElements(container).asReversed()
            require(children.size <= 2000) { "XML scene contains more than 2000 direct layers." }
            // Alight Motion's parent attribute references the source layer ID, while
            // Lottie expects the imported sibling's numeric ind. Resolve it per scene.
            val sourceIds = children.mapIndexedNotNull { childIndex, child ->
                child.getAttribute("id").takeIf { it.isNotBlank() }?.let { it to (childIndex + 1) }
            }.toMap()
            var pendingMatteType: Int? = null
            var pendingMatteSource: JsonObj? = null
            children.forEachIndexed { index, element ->
                // A matte only targets its immediately following XML sibling. Consume the
                // pending relation before attempting to import this element so a skipped or
                // unsupported sibling cannot silently retarget the matte to a later layer.
                val matteForThisElement = pendingMatteType
                val sourceForThisElement = pendingMatteSource
                pendingMatteType = null
                pendingMatteSource = null
                val tag = element.localTag()
                // Lottie layers may legitimately begin before the composition's visible in-point.
                // Clamping negative start times to zero shifts their animation on XML round-trip.
                val startMs = element.doubleAttr("startTime", element.doubleAttr("start", 0.0))
                    .takeIf { it.isFinite() } ?: 0.0
                val start = startMs * fps / 1000.0
                val rawEndTimeMs = element.doubleAttr("endTime", element.doubleAttr("end", endMs))
                    .takeIf { it.isFinite() } ?: endMs
                val endTimeMs = rawEndTimeMs.coerceAtLeast(startMs + 1.0)
                val end = endTimeMs * fps / 1000.0
                val label = element.getAttribute("label").ifBlank {
                    element.getAttribute("name").ifBlank { "$tag ${index + 1}" }
                }
                val transformElement = element.child("transform")
                val nestedScene = when (tag) {
                    "embedscene" -> element.child("scene")
                    "group" -> element
                    else -> null
                }
                val nestedWidth = nestedScene?.intAttr("width", canvasWidth)?.coerceIn(16, 4096) ?: canvasWidth
                val nestedHeight = nestedScene?.intAttr("height", canvasHeight)?.coerceIn(16, 4096) ?: canvasHeight
                // Alight Motion's embedScene location is already compensated for its
                // serialized pivot. Treating that offset as a Lottie anchor applies it twice.
                // Ordinary groups keep their own serialized pivot and transform.
                val precompPivotCenter = if (tag == "embedscene" &&
                    !element.getAttribute("lottieTransform").equals("true", ignoreCase = true)
                ) nestedWidth / 2.0 to nestedHeight / 2.0 else null
                val centredPivot = element.getAttribute("lottiePivot").equals("centred", ignoreCase = true)
                val transform = transformElement?.toTransform(start, end, canvasWidth, canvasHeight, precompPivotCenter.takeUnless { centredPivot })
                    ?: defaultTransform(canvasWidth, canvasHeight, precompPivotCenter)
                if (centredPivot) transform.obj("a")?.let { transform["a"] = offsetVector(it, nestedWidth / 2.0, nestedHeight / 2.0) }
                if (centredPivot) centres[index + 1] = nestedWidth / 2.0 to nestedHeight / 2.0
                val layer = when {
                    tag in setOf("embedscene", "group") -> {
                        if (nestedScene == null) {
                            skipped++
                            null
                        } else {
                            val nestedEnd = nestedScene.doubleAttr("totalTime", endTimeMs).takeIf { it > 0.0 } ?: endTimeMs
                            val assetId = uniqueAssetId(element.getAttribute("id"))
                            val nestedLayers = buildSceneLayers(nestedScene, nestedWidth, nestedHeight, nestedEnd, countAsImported = false)
                            assets.items += obj(
                                "id" to str(assetId), "nm" to str(label), "w" to num(nestedWidth), "h" to num(nestedHeight),
                                "layers" to nestedLayers,
                                "_amDurationMs" to num(nestedEnd),
                            )
                            baseLayer(index + 1, 0, label, start, end, transform).also {
                                it.putString("refId", assetId)
                                // Complex shape layers are embedded as a scene whose local
                                // frame zero corresponds to the original layer in-point.
                                element.getAttribute("lottieSt").toDoubleOrNull()
                                    ?.takeIf { value -> value.isFinite() }.let { value -> it.putDouble("st", value ?: start) }
                                it.putString("_amXml", element.toXml())
                            }
                        }
                    }
                    tag in shapeTags || tag == "drawing" -> makeShape(element, index + 1, label, start, end, transform)
                        ?: baseLayer(index + 1, 3, label, start, end, transform).takeIf {
                            tag == "shape" && element.getAttribute("s").isBlank() && element.getElementsByTagName("path").length == 0
                        }
                    tag == "text" -> makeText(element, index + 1, label, start, end, transform, fonts, fontWarnings)
                    tag in setOf("color", "solid", "solidcolor") -> makeSolid(element, index + 1, label, start, end, transform, canvasWidth, canvasHeight)
                    tag == "nullobj" ->
                        baseLayer(index + 1, 3, label, start, end, transform)
                    tag == "audio" -> baseLayer(index + 1, 6, label, start, end, transform).also {
                        it.putString("_amXml", element.toXml())
                        it.putString("_amAudioSource", element.getAttribute("src"))
                    }
                    tag in setOf("media", "image") ->
                        makeMedia(element, index + 1, label, start, end, transform)
                    else -> null
                }
                if (layer == null) {
                    // If the immediate sibling cannot be imported, the source is no longer
                    // a valid track-matte source. Restore it as an ordinary visible layer.
                    sourceForThisElement?.remove("td")
                    if (tag !in setOf("embedscene", "group")) skipped++
                } else {
                    // The preceding AM sibling in document order is above this one. After the
                    // bottom-to-top -> top-to-bottom reversal, a mask layer is therefore the
                    // immediately preceding Lottie layer and the following imported layer is
                    // its target (Lottie's tt/td track-matte convention).
                    matteForThisElement?.let { matteType ->
                        layer.putInt("tt", matteType)
                        sourceForThisElement?.int("ind")?.let { sourceId ->
                            layer.putInt("sinaMatteSourceInd", sourceId)
                        }
                    }
                    val blending = element.getAttribute("blending").trim().lowercase()
                    val matteType = when {
                        blending.contains("luma") && (blending.contains("invert") || blending.contains("inverted")) -> 4
                        blending.contains("luma") -> 3
                        (blending.contains("mask") || blending.contains("matte") || blending.contains("alpha")) &&
                            (blending.contains("invert") || blending.contains("inverted")) -> 2
                        blending.contains("mask") || blending.contains("matte") || blending.contains("alpha") -> 1
                        else -> null
                    }
                    if (matteType != null) {
                        layer.putInt("td", 1)
                        // A matte source can also carry a normal Lottie blend mode. The XML
                        // blending attribute is reserved for the matte relation, so keep that
                        // independent source blend in a private round-trip attribute.
                        element.getAttribute("sinaBlend").toIntOrNull()?.let { layer.putInt("sinaBlend", it) }
                        pendingMatteType = matteType
                        pendingMatteSource = layer
                    } else {
                        // "exclude" remains the Exclusion blend mode (11); it is distinct from
                        // inverted-alpha matte type and must remain a regular blend mode.
                        blendingMode(blending)?.let { blend ->
                            if (blend == 16) layer.putInt("sinaBlend", blend) else layer.putInt("bm", blend)
                        }
                    }
                    // Preserve source visibility and parent hierarchy.
                    if (element.getAttribute("hidden").equals("true", true) || element.getAttribute("hidden") == "1") {
                        layer["hd"] = JsonBool(true)
                    }
                    sourceIds[element.getAttribute("parent")]?.let { layer.putInt("parent", it) }
                    if (!layer.has("_amXml")) layer.putString("_amXml", element.toXml())
                    val snapshotFields = LinkedHashMap(layer.fields)
                    snapshotFields.remove("_amXml")
                    snapshotFields.remove("_amSnapshot")
                    layer.putString("_amSnapshot", JsonObj(snapshotFields).toString())
                    effects += countOwnEffects(element)
                    result.items += layer
                    if (countAsImported) imported++
                }
            }
            for (child in result.items.filterIsInstance<JsonObj>()) {
                val centre = centres[child.int("parent") ?: continue] ?: continue
                val transform = child.obj("ks") ?: continue
                transform.obj("p")?.let { transform["p"] = offsetVector(it, centre.first, centre.second) }
            }
            return result
        }

        val outputLayers = buildSceneLayers(scene, width, height, sceneEndMs)
        require(outputLayers.items.isNotEmpty()) {
            "ساختار XML شناخته شد، اما هیچ لایه قابل‌واردکردنی پیدا نشد (root=${root.localTag()})."
        }
        doc.root["layers"] = outputLayers
        doc.root["assets"] = assets
        val sourceAttributes = JsonObj()
        val sourceNamedAttributes = scene.attributes
        for (i in 0 until sourceNamedAttributes.length) {
            val attribute = sourceNamedAttributes.item(i)
            sourceAttributes.putString(attribute.nodeName, attribute.nodeValue)
        }
        doc.root["_amXmlRootAttrs"] = sourceAttributes
        if (fonts.isNotEmpty()) doc.root["fonts"] = obj("list" to JsonArr(fonts.values.mapTo(mutableListOf()) { it }))
        return AlightXmlImportResult(doc, imported, skipped, effects, media, fontWarnings.toList())
    }

    private fun DocumentBuilderFactory.safeSetFeature(name: String, value: Boolean) {
        runCatching { setFeature(name, value) }
    }

    private fun isDrawProgress(effect: Element): Boolean = effect.getAttribute("id").endsWith("drawingprogress", true)

    private fun trimFromDrawProgress(effect: Element, ip: Double, op: Double): JsonObj {
        fun percent(name: String, fallback: Double): JsonObj {
            val property = effect.elements().firstOrNull { it.getAttribute("name") == name }
            val frames = property?.elements()?.filter { it.localTag() == "kf" }.orEmpty().map { frame ->
                val value = (frame.getAttribute("v").toDoubleOrNull() ?: fallback) * 100.0
                obj("t" to num(ip + frame.doubleAttr("t", 0.0).coerceIn(0.0, 1.0) * (op - ip)), "s" to arr(value))
                    .also { applyXmlKeyframeEasing(it, frame) }
            }
            if (frames.isEmpty()) return staticProp((property?.getAttribute("value")?.toDoubleOrNull() ?: fallback) * 100.0)
            return obj("a" to num(1), "k" to JsonArr(frames.mapTo(mutableListOf<JsonValue>()) { it }))
        }
        return obj("ty" to str("tm"), "s" to percent("start", 0.0), "e" to percent("end", 1.0), "o" to staticProp(0.0), "m" to num(1))
    }

    private fun trimFromTrimPath(trim: Element, ip: Double, op: Double): JsonObj {
        fun value(name: String, fallback: Double): JsonObj {
            val node = trim.elements().firstOrNull { it.localTag() == name }
            val frames = node?.elements()?.filter { it.localTag() == "kf" }.orEmpty().map { frame ->
                obj(
                    "t" to num(ip + frame.doubleAttr("t", 0.0).coerceIn(0.0, 1.0) * (op - ip)),
                    "s" to arr(frame.getAttribute("v").toDoubleOrNull() ?: fallback),
                ).also { applyXmlKeyframeEasing(it, frame) }
            }
            if (frames.isEmpty()) return staticProp(node?.getAttribute("value")?.toDoubleOrNull() ?: fallback)
            return obj("a" to num(1), "k" to JsonArr(frames.mapTo(mutableListOf<JsonValue>()) { it }))
        }
        val mode = trim.getAttribute("mode").toIntOrNull() ?: 1
        return obj("ty" to str("tm"), "s" to value("start", 0.0), "e" to value("end", 100.0), "o" to value("offset", 0.0), "m" to num(mode))
    }

    private fun makeShape(e: Element, index: Int, label: String, ip: Double, op: Double, ks: JsonObj): JsonObj? {
        val shape = e.getAttribute("s").ifBlank {
            e.getAttribute("type").ifBlank { e.getAttribute("shape") }
        }.substringAfterLast('.').lowercase()
        val props = e.descendants().filter { it.localTag() == "property" }
            .associateBy { it.getAttribute("name").ifBlank { it.getAttribute("key") } }
        // AM's native size property stores half-extents (radius/half-width/half-height),
        // while Lottie rc/el and the native editor store full width and height.
        // Convert only the native property form; legacy width/height attributes are full sizes.
        val nativeSize = props["size"]?.getAttribute("value")?.numbers()
        val size = nativeSize
            ?: doubleArrayOf(e.doubleAttr("width", 200.0), e.doubleAttr("height", e.doubleAttr("width", 200.0)))
        val sizeScale = if (nativeSize != null) 2.0 else 1.0
        val w = (size.getOrElse(0) { 200.0 } * sizeScale).coerceAtLeast(1.0)
        val h = (size.getOrElse(1) { size.getOrElse(0) { 200.0 } } * sizeScale).coerceAtLeast(1.0)
        val radius = props["cornerRadius"]?.doubleAttr("value", minOf(w, h) / 2.0)
            ?: props["roundness"]?.doubleAttr("value", 0.0) ?: e.doubleAttr("rx", 0.0)
        val inner = props["innerRadius"]?.doubleAttr("value", minOf(w, h) / 4.0) ?: minOf(w, h) / 4.0
        val points = (props["pointCount"]?.doubleAttr("value", 5.0) ?: 5.0).roundToInt().coerceIn(3, 32)

        // Alight Motion exports both SVG-like path data and native editable contours.
        // Native contours store vertices/handles in contour/knot/p nodes, sometimes animated.
        val pathItems = buildList {
            e.descendants().filter { it.localTag() == "path" && it.getAttribute("d").isNotBlank() }
                .forEach { pathElement ->
                    runCatching { SvgPath.parse(pathElement.getAttribute("d")) }
                        .getOrNull()?.forEach { contour ->
                            PathOps.fromContour(contour)?.let { add(Creator.pathItem(it, "Path")) }
                        }
                }
            e.descendants().filter { it.localTag() == "contour" }.forEach { contour ->
                val d = contour.getAttribute("d")
                if (d.isNotBlank()) {
                    runCatching { SvgPath.parse(d) }.getOrNull()?.forEach { parsed ->
                        PathOps.fromContour(parsed)?.let { add(Creator.pathItem(it, "Path")) }
                    }
                } else {
                    contourToPathItem(contour, ip, op)?.let(::add)
                }
            }
        }
        val geometry = when (shape) {
            "rect", "rectangle", "roundrect", "calloutrr" -> Creator.rectItem(w, h, radius)
            "circle", "ellipse" -> Creator.ellipseItem(w, h)
            "star" -> Creator.starPath(points, maxOf(w, h) / 2.0, inner)
            "poly", "penta" -> Creator.polygonPath(points, maxOf(w, h) / 2.0)
            "triangle" -> Creator.polygonPath(3, maxOf(w, h) / 2.0)
            else -> primitivePath(shape, props, w, h)
        }
        if (pathItems.isEmpty() && geometry == null) return null

        val items = mutableListOf<JsonObj>()
        if (pathItems.isNotEmpty()) items += pathItems else geometry?.let { items += it }
        e.elements().firstOrNull { it.localTag() == "trimpath" }?.let { items += trimFromTrimPath(it, ip, op) }
        e.elements().firstOrNull { it.localTag() == "effect" && isDrawProgress(it) && it.getAttribute("hidden") != "true" }
            ?.let { items += trimFromDrawProgress(it, ip, op) }
        items.forEachIndexed { i, item -> if (item.string("nm") == "Path") item.putString("nm", "Path ${i + 1}") }
        // In native Alight Motion XML, a stroke's <color> is nested below
        // <path-stroke>. It must never be mistaken for the shape's fill color.
        val strokeElement = e.descendants().firstOrNull { it.localTag() in setOf("path-stroke", "stroke", "border") }
        val fillType = e.getAttribute("fillType").trim().lowercase()
        val fillElement = e.descendants().firstOrNull { it.localTag() in setOf("fillcolor", "fill") }
            ?: e.descendants().firstOrNull { it.localTag() == "color" && strokeElement == null }
        val fill = fillElement?.let { parseColor(it.getAttribute("value").ifBlank { it.getAttribute("color") }) }
        val gradient = e.descendants().firstOrNull { it.localTag() == "gradient" }
        val evenOddFill = e.descendants().any { contour ->
            contour.localTag() == "contour" &&
                (contour.getAttribute("exclude").equals("true", true) || contour.getAttribute("exclude") == "1")
        }
        if (fillType !in setOf("none", "stroke")) {
            if (gradient != null) {
                val stops = gradient.getAttribute("stops").split(';').mapNotNull { entry ->
                    val parts = entry.split(':', limit = 2)
                    val position = parts.getOrNull(0)?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return@mapNotNull null
                    val color = parseColor(parts.getOrNull(1)) ?: return@mapNotNull null
                    position.coerceIn(0.0, 1.0) to color
                }.sortedBy { it.first }.take(32)
                val style = if (stops.size >= 2) {
                    Creator.gradientFill(stops)
                } else {
                    val first = parseColor(gradient.getAttribute("startColor")) ?: Rgba(0.1, 0.4, 1.0, 1.0)
                    val last = parseColor(gradient.getAttribute("endColor")) ?: Rgba(0.7, 0.2, 0.9, 1.0)
                    Creator.gradientFill(first, last)
                }
                val animatedStops = gradient.child("animatedStops")?.elements()
                    ?.filter { it.localTag() == "kf" }.orEmpty()
                if (animatedStops.isNotEmpty()) {
                    val frames = animatedStops.mapNotNull { frame ->
                        val time = frame.doubleAttr("t", Double.NaN)
                        val values = frame.getAttribute("v").numbers()
                        if (!time.isFinite() || values.size < 8) null else obj(
                            "t" to num(ip + time.coerceIn(0.0, 1.0) * (op - ip)),
                            "s" to JsonArr(values.mapTo(mutableListOf()) { JsonNum(it) }),
                        ).also { frameObj ->
                            val endValues = frame.getAttribute("endValue").numbers()
                            if (endValues.isNotEmpty()) frameObj["e"] = JsonArr(endValues.mapTo(mutableListOf()) { JsonNum(it) })
                            applyXmlKeyframeEasing(frameObj, frame)
                        }.also { frameObj ->
                            val endValues = frame.getAttribute("endValue").numbers()
                            if (endValues.isNotEmpty()) frameObj["e"] = JsonArr(endValues.mapTo(mutableListOf()) { JsonNum(it) })
                            applyXmlKeyframeEasing(frameObj, frame)
                        }
                    }
                    if (frames.isNotEmpty()) {
                        style.obj("g")!!["k"] = obj("a" to num(1), "k" to JsonArr(frames.mapTo(mutableListOf<JsonValue>()) { it }))
                    }
                }
                restoreGradientGeometry(style, gradient, items, ip, op)
                if (evenOddFill) style.putInt("r", 2)
                items += style
            } else if (fill != null || fillType == "color") {
                val style = Creator.fill(fill ?: Rgba(1.0, 1.0, 1.0, 1.0))
                animatedColorProperty(fillElement, ip, op)?.let { style["c"] = it }
                if (evenOddFill) style.putInt("r", 2)
                items += style
            }
        }
        if (strokeElement != null && strokeElement.getAttribute("enabled") != "false") {
            // Alight Motion exports stroke thickness as end-size, not width.
            val sizeElement = strokeElement.child("size")
            val strokeWidth = sizeElement?.getAttribute("value")?.toDoubleOrNull()
                ?: sizeElement?.elements()?.firstOrNull { it.localTag() == "kf" }?.doubleAttr("v", 2.0)
                ?: strokeElement.doubleAttr("width", strokeElement.doubleAttr("end-size", 2.0))
            val safeStrokeWidth = strokeWidth.coerceIn(0.1, 256.0)
            val strokeGradient = strokeElement.descendants(includeSelf = true).firstOrNull { it.localTag() == "gradient" }
            if (strokeGradient != null) {
                val stops = strokeGradient.getAttribute("stops").split(';').mapNotNull { entry ->
                    val parts = entry.split(':', limit = 2)
                    val position = parts.getOrNull(0)?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return@mapNotNull null
                    val color = parseColor(parts.getOrNull(1)) ?: return@mapNotNull null
                    position.coerceIn(0.0, 1.0) to color
                }.sortedBy { it.first }.take(32)
                val safeStops = if (stops.size >= 2) stops else listOf(
                    0.0 to (parseColor(strokeGradient.getAttribute("startColor")) ?: Rgba(0.1, 0.4, 1.0, 1.0)),
                    1.0 to (parseColor(strokeGradient.getAttribute("endColor")) ?: Rgba(0.7, 0.2, 0.9, 1.0)),
                )
                val style = Creator.gradientStroke(safeStops, safeStrokeWidth)
                val animatedStops = strokeGradient.child("animatedStops")?.elements()
                    ?.filter { it.localTag() == "kf" }.orEmpty()
                if (animatedStops.isNotEmpty()) {
                    val frames = animatedStops.mapNotNull { frame ->
                        val time = frame.doubleAttr("t", Double.NaN)
                        val values = frame.getAttribute("v").numbers()
                        if (!time.isFinite() || values.size < 8) null else obj(
                            "t" to num(ip + time.coerceIn(0.0, 1.0) * (op - ip)),
                            "s" to JsonArr(values.mapTo(mutableListOf()) { JsonNum(it) }),
                        ).also { frameObj -> applyXmlKeyframeEasing(frameObj, frame) }
                    }
                    if (frames.isNotEmpty()) {
                        style.obj("g")!!["k"] = obj("a" to num(1), "k" to JsonArr(frames.mapTo(mutableListOf<JsonValue>()) { it }))
                    }
                }
                restoreGradientGeometry(style, strokeGradient, items, ip, op)
                items += style
            } else {
                val color = strokeElement.descendants(includeSelf = true)
                    .firstOrNull { it.localTag() in setOf("color", "fillcolor") }
                    ?.let { parseColor(it.getAttribute("value").ifBlank { it.getAttribute("color") }) }
                    ?: parseColor(strokeElement.getAttribute("color")) ?: Rgba(0.0, 0.0, 0.0, 1.0)
                val style = Creator.stroke(color, safeStrokeWidth)
                val colorElement = strokeElement.descendants(includeSelf = true)
                    .firstOrNull { it.localTag() in setOf("color", "fillcolor") }
                animatedColorProperty(colorElement, ip, op)?.let { style["c"] = it }
                sizeElement?.let { animatedNumberProperty(it, ip, op) }?.let { style["w"] = it }
                items += style
            }
        }
        val group = Creator.group(label, *items.toTypedArray())
        val layer = baseLayer(index, 4, label, ip, op, ks)
        layer["shapes"] = JsonArr(mutableListOf(group))
        return layer
    }


    private fun restoreGradientGeometry(style: JsonObj, gradient: Element, items: List<JsonObj>, ip: Double, op: Double) {
        if (gradient.getAttribute("type").equals("radial", true)) style.putInt("t", 2)
        val geometry = items.filter { it.string("ty") in setOf("sh", "rc", "el", "sr") }
        if (geometry.isEmpty()) return
        val bounds = AlightMotionXmlExporter.geometryBounds(geometry)
        fun point(text: String): DoubleArray? {
            val values = text.numbers()
            if (values.size < 2 || !values[0].isFinite() || !values[1].isFinite()) return null
            return doubleArrayOf(bounds.left + values[0] * bounds.width, bounds.top + values[1] * bounds.height)
        }
        for ((tag, key) in listOf("start" to "s", "end" to "e")) {
            val frames = gradient.child(tag)?.elements()?.filter { it.localTag() == "kf" }.orEmpty()
                .mapNotNull { frame ->
                    val time = frame.doubleAttr("t", Double.NaN)
                    val value = point(frame.getAttribute("v"))
                    if (!time.isFinite() || value == null) null
                    else obj("t" to num(ip + time.coerceIn(0.0, 1.0) * (op - ip)), "s" to arr(value[0], value[1]))
                        .also { applyXmlKeyframeEasing(it, frame) }
                }
            if (frames.isNotEmpty()) {
                style[key] = obj("a" to num(1), "k" to JsonArr(frames.mapTo(mutableListOf<JsonValue>()) { it }))
            } else {
                point(gradient.getAttribute(tag))?.let { style[key] = staticProp(it[0], it[1]) }
            }
        }
    }

    private fun applyXmlKeyframeEasing(frame: JsonObj, element: Element) {
        val easing = element.getAttribute("e").trim()
        if (easing.equals("hold", ignoreCase = true)) {
            frame["h"] = num(1)
            return
        }
        val match = Regex("""cubicBezier\s+([-+0-9.eE]+)\s+([-+0-9.eE]+)\s+([-+0-9.eE]+)\s+([-+0-9.eE]+)""").find(easing)
        val values = match?.groupValues?.drop(1)?.mapNotNull { it.toDoubleOrNull() }.orEmpty()
        if (values.size == 4) {
            frame["o"] = obj("x" to arr(values[0]), "y" to arr(values[1]))
            frame["i"] = obj("x" to arr(values[2]), "y" to arr(values[3]))
        }
    }

    private fun animatedColorProperty(element: Element?, ip: Double, op: Double): JsonObj? {
        val keyframes = element?.elements()?.filter { it.localTag() == "kf" }.orEmpty()
        if (keyframes.isEmpty()) return null
        val frames = keyframes.mapNotNull { frame ->
            val t = frame.doubleAttr("t", Double.NaN)
            val color = parseColor(frame.getAttribute("v"))
            if (!t.isFinite() || color == null) null else obj(
                "t" to num(ip + t.coerceIn(0.0, 1.0) * (op - ip)),
                "s" to arr(color.r, color.g, color.b, color.a),
            ).also { frameObj ->
                parseColor(frame.getAttribute("endValue"))?.let { end ->
                    frameObj["e"] = arr(end.r, end.g, end.b, end.a)
                }
                applyXmlKeyframeEasing(frameObj, frame)
            }
        }
        return frames.takeIf { it.isNotEmpty() }?.let {
            obj("a" to num(1), "k" to JsonArr(it.mapTo(mutableListOf<JsonValue>()) { frame -> frame }))
        }
    }

    private fun animatedNumberProperty(element: Element, ip: Double, op: Double): JsonObj? {
        val keyframes = element.elements().filter { it.localTag() == "kf" }
        if (keyframes.isEmpty()) return null
        val frames = keyframes.mapNotNull { frame ->
            val t = frame.doubleAttr("t", Double.NaN)
            val value = frame.getAttribute("v").toDoubleOrNull()?.takeIf { it.isFinite() }
            if (!t.isFinite() || value == null) null else obj(
                "t" to num(ip + t.coerceIn(0.0, 1.0) * (op - ip)),
                "s" to arr(value),
            ).also { frameObj ->
                frame.getAttribute("endValue").toDoubleOrNull()?.takeIf { it.isFinite() }?.let { frameObj["e"] = arr(it) }
                applyXmlKeyframeEasing(frameObj, frame)
            }
        }
        return frames.takeIf { it.isNotEmpty() }?.let {
            obj("a" to num(1), "k" to JsonArr(it.mapTo(mutableListOf<JsonValue>()) { frame -> frame }))
        }
    }

    /**
     * Native Alight Motion primitives that do not have a standard Lottie equivalent.
     * Build real editable Bezier geometry instead of silently dropping their layer.
     */
    private fun primitivePath(shape: String, props: Map<String, Element>, width: Double, height: Double): JsonObj? {
        fun number(name: String, fallback: Double): Double =
            props[name]?.getAttribute("value")?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: fallback
        val w = width.coerceAtLeast(1.0)
        val h = height.coerceAtLeast(1.0)
        val d = when (shape) {
            "plus" -> {
                val stem = number("stemSize", minOf(w, h) * 0.32).coerceIn(1.0, minOf(w, h))
                val x = w / 2.0; val y = h / 2.0; val t = stem / 2.0
                "M ${-t} ${-y} L $t ${-y} L $t ${-t} L $x ${-t} L $x $t L $t $t L $t $y L ${-t} $y L ${-t} $t L ${-x} $t L ${-x} ${-t} L ${-t} ${-t} Z"
            }
            "arrow" -> {
                val line = number("lineWidth", h * 0.28).coerceIn(1.0, h)
                val headWidth = number("headWidth", h * 0.62).coerceIn(line, h)
                val headLength = number("headLength", w * 0.28).coerceIn(1.0, w)
                val x = w / 2.0; val y = line / 2.0; val hy = headWidth / 2.0
                val hx = x - headLength
                "M ${-x} ${-y} L $hx ${-y} L $hx ${-hy} L $x 0 L $hx $hy L $hx $y L ${-x} $y Z"
            }
            "multifoil" -> {
                val count = number("pointCount", 8.0).toInt().coerceIn(3, 64)
                val outer = number("outerRadius", minOf(w, h) / 2.0).coerceAtLeast(1.0)
                val inner = number("innerRadius", outer * 0.72).coerceIn(0.0, outer)
                val offset = Math.toRadians(number("offsetAngle", -90.0))
                buildString {
                    repeat(count * 2) { i ->
                        val radius = if (i % 2 == 0) outer else inner
                        val angle = offset + Math.PI * i / count
                        val x = kotlin.math.cos(angle) * radius
                        val y = kotlin.math.sin(angle) * radius
                        append(if (i == 0) "M " else " L ")
                        append(x).append(' ').append(y)
                    }
                    append(" Z")
                }
            }
            "teardrop" -> {
                val radius = number("radius", minOf(w, h) / 2.0).coerceAtLeast(1.0)
                "M 0 ${-radius} C ${radius * 0.58} ${-radius} ${radius} ${-radius * 0.42} ${radius} 0 C ${radius} ${radius * 0.58} ${radius * 0.48} $radius 0 $radius C ${-radius * 0.48} $radius ${-radius} ${radius * 0.58} ${-radius} 0 C ${-radius} ${-radius * 0.42} ${-radius * 0.58} ${-radius} 0 ${-radius} Z"
            }
            "arc" -> {
                val radius = number("radius", minOf(w, h) / 2.0).coerceAtLeast(1.0)
                val start = number("startAngle", 0.0)
                val end = number("endAngle", 90.0)
                val a = Math.toRadians(start); val b = Math.toRadians(end)
                val x0 = kotlin.math.cos(a) * radius; val y0 = kotlin.math.sin(a) * radius
                val x1 = kotlin.math.cos(b) * radius; val y1 = kotlin.math.sin(b) * radius
                val delta = kotlin.math.abs(end - start)
                val large = if (delta > 180.0) 1 else 0
                val sweep = if (end >= start) 1 else 0
                "M $x0 $y0 A $radius $radius 0 $large $sweep $x1 $y1"
            }
            else -> return null
        }
        return runCatching {
            SvgPath.parse(d).firstOrNull()?.let { PathOps.fromContour(it)?.let { path -> Creator.pathItem(path, "${shape.replaceFirstChar { ch -> ch.uppercase() }} Path") } }
        }.getOrNull()
    }

    private fun blendingMode(value: String): Int? = when (value.trim().lowercase()) {
        "normal", "source-over" -> 0
        "multiply" -> 1
        "screen" -> 2
        "overlay" -> 3
        "darken" -> 4
        "lighten" -> 5
        "color-dodge", "colordodge" -> 6
        "color-burn", "colorburn" -> 7
        "hard-light", "hardlight" -> 8
        "soft-light", "softlight" -> 9
        "difference" -> 10
        // Alight Motion calls the Exclusion blend mode "exclude"; Compose/Lottie call it "exclusion".
        "exclude", "exclusion" -> 11
        "hue" -> 12
        "saturation" -> 13
        "color" -> 14
        "luminosity" -> 15
        "add", "plus", "linear-dodge" -> 16
        else -> null
    }

    /**
     * Converts Alight Motion's native contour/knot representation into an editable
     * Lottie Bezier path. Each knot's p/in/out values are coordinates and relative
     * tangent vectors; keyframe times in XML are normalized to the layer duration.
     */
    private fun contourToPathItem(contour: Element, inPoint: Double, outPoint: Double): JsonObj? {
        val knots = contour.elements().filter { it.localTag() == "knot" }
        if (knots.size < 2) return null

        fun propertyTimes(property: Element?): List<Double> =
            property?.elements()?.filter { it.localTag() == "kf" }
                ?.mapNotNull { it.getAttribute("t").toDoubleOrNull()?.takeIf(Double::isFinite) }
                .orEmpty()

        val knotProperties = knots.flatMap { knot -> listOf("p", "in", "out").mapNotNull { name -> knot.child(name) } }
        fun keyframes(property: Element): List<Pair<Double, Element>> =
            property.elements().filter { it.localTag() == "kf" }
                .mapNotNull { frame ->
                    frame.getAttribute("t").toDoubleOrNull()?.takeIf(Double::isFinite)?.let { it to frame }
                }.sortedBy { it.first }

        // Every knot coordinate exported from a Lottie path carries the same segment easing.
        // When all animated p/in/out tracks share that timeline, Lottie can represent the
        // exact cubic easing on the path keyframe itself; sampling it 7 extra times per
        // segment only bloats TGS and needlessly increases export memory.
        val animatedTracks = knotProperties.map(::keyframes).filter { it.size > 1 }
        val referenceTrack = animatedTracks.firstOrNull()
        val sharedEasing = referenceTrack != null && animatedTracks.all { track ->
            track.size == referenceTrack.size && track.indices.all { index ->
                kotlin.math.abs(track[index].first - referenceTrack[index].first) < 1e-8 &&
                    track[index].second.getAttribute("e") == referenceTrack[index].second.getAttribute("e")
            }
        }
        val easingPattern = Regex("""cubicBezier\s+([-+0-9.eE]+)\s+([-+0-9.eE]+)\s+([-+0-9.eE]+)\s+([-+0-9.eE]+)""")
        fun addSharedEasing(frame: JsonObj, time: Double) {
            if (!sharedEasing) return
            val index = referenceTrack!!.indexOfFirst { kotlin.math.abs(it.first - time) < 1e-8 }
            if (index < 0) return
            val values = easingPattern.find(referenceTrack[index].second.getAttribute("e"))
                ?.groupValues?.drop(1)?.mapNotNull { it.toDoubleOrNull() }
                ?.takeIf { it.size == 4 && it.all(Double::isFinite) } ?: return
            frame["o"] = obj("x" to arr(values[0]), "y" to arr(values[1]))
            frame["i"] = obj("x" to arr(values[2]), "y" to arr(values[3]))
        }

        val times = knotProperties.flatMap(::propertyTimes).toMutableSet().apply {
            // Evaluate the full local window, even when endpoint keys are omitted.
            add(0.0)
            add(1.0)
            // If individual knot coordinates use different timing curves, retain the
            // conservative sampling path. A single Lottie path easing cannot represent
            // independently eased vertices and tangents.
            if (!sharedEasing) {
                knotProperties.forEach { property ->
                    val frames = keyframes(property)
                    frames.zipWithNext().forEach { (start, end) ->
                        if (!start.second.getAttribute("e").contains("cubicBezier")) return@forEach
                        val span = end.first - start.first
                        if (span <= 0.0) return@forEach
                        for (step in 1 until 8) add(start.first + span * step / 8.0)
                    }
                }
            }
        }.sorted()

        fun valueAt(property: Element?, t: Double): DoubleArray {
            if (property == null) return doubleArrayOf(0.0, 0.0)
            val frames = property.elements().filter { it.localTag() == "kf" }
                .mapNotNull { frame ->
                    val time = frame.getAttribute("t").toDoubleOrNull() ?: return@mapNotNull null
                    val value = frame.getAttribute("v").numbers()
                    if (value.size < 2 || !time.isFinite()) null else Triple(time, value, frame)
                }.sortedBy { it.first }
            if (frames.isEmpty()) {
                return property.getAttribute("value").numbers().takeIf { it.size >= 2 }
                    ?: doubleArrayOf(0.0, 0.0)
            }
            if (t <= frames.first().first) return frames.first().second
            if (t >= frames.last().first) return frames.last().second
            val index = frames.indexOfFirst { it.first >= t }.coerceAtLeast(1)
            val (t0, a, outgoingFrame) = frames[index - 1]
            val (t1, b) = frames[index]
            val fraction = if (t1 > t0) ((t - t0) / (t1 - t0)).coerceIn(0.0, 1.0) else 1.0
            val easing = Regex("""cubicBezier\s+([-+0-9.eE]+)\s+([-+0-9.eE]+)\s+([-+0-9.eE]+)\s+([-+0-9.eE]+)""")
                .find(outgoingFrame.getAttribute("e"))
            val progress = if (easing == null) fraction else {
                val (x1, y1, x2, y2) = easing.groupValues.drop(1).map { it.toDouble() }
                var lo = 0.0
                var hi = 1.0
                repeat(30) {
                    val u = (lo + hi) / 2.0
                    val oneMinus = 1.0 - u
                    val x = 3.0 * oneMinus * oneMinus * u * x1 +
                        3.0 * oneMinus * u * u * x2 + u * u * u
                    if (x < fraction) lo = u else hi = u
                }
                val u = (lo + hi) / 2.0
                val oneMinus = 1.0 - u
                3.0 * oneMinus * oneMinus * u * y1 +
                    3.0 * oneMinus * u * u * y2 + u * u * u
            }
            return DoubleArray(2) { axis ->
                a.getOrElse(axis) { 0.0 } + (b.getOrElse(axis) { 0.0 } - a.getOrElse(axis) { 0.0 }) * progress
            }
        }

        fun bezierAt(t: Double): Bezier {
            val vertices = DoubleArray(knots.size * 2)
            val incoming = DoubleArray(knots.size * 2)
            val outgoing = DoubleArray(knots.size * 2)
            knots.forEachIndexed { index, knot ->
                val point = valueAt(knot.child("p"), t)
                val input = valueAt(knot.child("in"), t)
                val output = valueAt(knot.child("out"), t)
                vertices[index * 2] = point[0]
                vertices[index * 2 + 1] = point[1]
                incoming[index * 2] = input[0]
                incoming[index * 2 + 1] = input[1]
                outgoing[index * 2] = output[0]
                outgoing[index * 2 + 1] = output[1]
            }
            val closed = contour.getAttribute("closed").let { it.equals("true", true) || it == "1" }
            return Bezier(closed, vertices, incoming, outgoing)
        }

        val samples = times.map { it to bezierAt(it) }
        val property = if (samples.size == 1) {
            staticPathProp(samples.first().second)
        } else {
            val frames = JsonArr()
            samples.forEachIndexed { index, (normalizedTime, path) ->
                val frame = obj(
                    "t" to num(inPoint + normalizedTime.coerceIn(0.0, 1.0) * (outPoint - inPoint)),
                    "s" to JsonArr(mutableListOf(bezierJson(path))),
                )
                addSharedEasing(frame, normalizedTime)
                samples.getOrNull(index + 1)?.second?.let { next ->
                    frame["e"] = JsonArr(mutableListOf(bezierJson(next)))
                }
                frames.items += frame
            }
            obj("a" to num(1), "k" to frames)
        }
        return obj("ty" to str("sh"), "ks" to property, "nm" to str("Path"))
    }

    private fun makeText(e: Element, index: Int, label: String, ip: Double, op: Double, ks: JsonObj, fonts: MutableMap<String, JsonObj>, fontWarnings: MutableSet<String>): JsonObj {
        val textNodes = e.descendants(includeSelf = true)
        // Prefer the actual text payload over unrelated <value> nodes used by other properties.
        // Some Alight Motion exports place font/style values before the <content> element.
        val contentElement = textNodes.firstOrNull { it.localTag() in setOf("content", "string") }
            ?: textNodes.firstOrNull { it.localTag() == "value" }
        // Preserve intentional spaces in text nodes (for example, "Friday ").
        // Only trim wrapper text when the XML has no explicit content element.
        val content = contentElement?.textContent.orEmpty().ifEmpty { e.textContent?.trim().orEmpty() }
        // Alight Motion XML text size is one third of the actual em size used on canvas.
        val size = (e.doubleAttr("size", e.doubleAttr("fontSize", 48.0)) * 3.0).coerceIn(1.0, 1536.0)
        val spec = e.getAttribute("font")
        val family = Regex("name=([^&]+)").find(spec)?.groupValues?.get(1)?.replace('+', ' ') ?: "Roboto"
        // XML references a family name but does not embed the TTF/OTF bytes; report this so the user can verify fallback typography.
        fontWarnings += family
        val weight = Regex("weight=(\\d+)").find(spec)?.groupValues?.get(1)?.toIntOrNull() ?: 400
        val style = if (weight >= 600) "Bold" else "Regular"
        val font = family.replace(Regex("[^A-Za-z0-9_-]"), "") + "-" + style
        fonts.putIfAbsent(font, obj("fName" to str(font), "fFamily" to str(family), "fStyle" to str(style), "ascent" to num(75.0)))
        val color = e.descendants().firstOrNull { it.localTag() in setOf("fillcolor", "fill", "color") }?.let { parseColor(it.getAttribute("value").ifBlank { it.getAttribute("color") }) } ?: Rgba(1.0, 1.0, 1.0, 1.0)
        val align = when (e.getAttribute("align").lowercase()) { "right" -> 1; "center" -> 2; else -> 0 }
        val textStyle = obj(
            "s" to num(size), "f" to str(font), "t" to str(content), "j" to num(align), "tr" to num(0),
            "lh" to num(size * 1.2), "ls" to num(0), "fc" to arr(color.r, color.g, color.b),
            "fa" to num(color.a), "sz" to arr(e.doubleAttr("wrapWidth", 512.0).coerceIn(1.0, 8192.0), 0.0),
            "ps" to arr(0.0, 0.0), "of" to JsonBool(false),
        )
        val text = obj("d" to obj("k" to JsonArr(mutableListOf(obj("s" to textStyle, "t" to num(0))))), "p" to obj())
        return baseLayer(index, 5, label, ip, op, ks).also { it["t"] = text }
    }

    private fun makeSolid(e: Element, index: Int, label: String, ip: Double, op: Double, ks: JsonObj, width: Int, height: Int): JsonObj {
        val color = e.descendants().firstOrNull { it.localTag() in setOf("fillcolor", "fill", "color") }?.let { parseColor(it.getAttribute("value").ifBlank { it.getAttribute("color") }) }
            ?: parseColor(e.getAttribute("color")) ?: Rgba(1.0, 1.0, 1.0, 1.0)
        return baseLayer(index, 1, label, ip, op, ks).also {
            it.putString("sc", "#%02X%02X%02X".format((color.r * 255).roundToInt(), (color.g * 255).roundToInt(), (color.b * 255).roundToInt()))
            it.putInt("sw", width); it.putInt("sh", height)
        }
    }

    private fun baseLayer(index: Int, type: Int, name: String, ip: Double, op: Double, ks: JsonObj) = obj(
        "ddd" to num(0), "ind" to num(index), "ty" to num(type), "nm" to str(name), "sr" to num(1),
        "ks" to ks, "ao" to num(0), "ip" to num(ip), "op" to num(op), "st" to num(0), "bm" to num(0),
    )

    private fun defaultTransform(w: Int, h: Int, pivotCenter: Pair<Double, Double>? = null) = transformObj(
        staticProp(pivotCenter?.first ?: 0.0, pivotCenter?.second ?: 0.0, 0.0), staticProp(w / 2.0, h / 2.0, 0.0),
        staticProp(100.0, 100.0, 100.0), staticProp(0.0), staticProp(100.0),
    )

    private fun Element.toTransform(
        ip: Double,
        op: Double,
        width: Int,
        height: Int,
        pivotCenter: Pair<Double, Double>? = null,
    ): JsonObj {
        fun prop(tag: String, fallback: DoubleArray, multiplier: Double = 1.0): JsonObj {
            // Alight Motion stores scale and opacity as unit values (1.0 = 100%),
            // while Lottie stores both as percentages. Apply the same conversion to
            // implicit defaults as to explicit XML values; otherwise a missing scale
            // or opacity node makes an ordinary shape render at only 1% size/opacity.
            val child = child(tag) ?: return staticProp(*fallback.map { it * multiplier }.toDoubleArray())
            val keyframes = child.elements().filter { it.tagName == "kf" }.sortedBy { it.doubleAttr("t", 0.0) }
            if (keyframes.isEmpty()) {
                val values = child.getAttribute("value").takeIf { it.isNotBlank() }?.numbers() ?: fallback
                return staticProp(*values.map { it * multiplier }.toDoubleArray())
            }
            val frames = JsonArr()
            keyframes.forEachIndexed { i, kf ->
                val values = kf.getAttribute("v").numbers().map { it * multiplier }.toDoubleArray()
                val frame = obj("t" to num(ip + kf.doubleAttr("t", 0.0).coerceIn(0.0, 1.0) * (op - ip)), "s" to arr(*values))
                val explicitEnd = kf.getAttribute("endValue").takeIf { it.isNotBlank() }?.numbers()?.map { it * multiplier }?.toDoubleArray()
                val next = explicitEnd ?: keyframes.getOrNull(i + 1)?.getAttribute("v")?.numbers()?.map { it * multiplier }?.toDoubleArray()
                if (next != null) frame["e"] = arr(*next)
                val spatialOut = kf.getAttribute("to").numbers().map { it * multiplier }.toDoubleArray()
                val spatialIn = kf.getAttribute("ti").numbers().map { it * multiplier }.toDoubleArray()
                if (spatialOut.isNotEmpty()) frame["to"] = arr(*spatialOut)
                if (spatialIn.isNotEmpty()) frame["ti"] = arr(*spatialIn)
                val easing = kf.getAttribute("e").trim()
                if (easing.equals("hold", ignoreCase = true)) frame["h"] = num(1)
                val match = Regex("""cubicBezier\s+([-+0-9.eE]+)\s+([-+0-9.eE]+)\s+([-+0-9.eE]+)\s+([-+0-9.eE]+)""").find(easing)
                if (match != null) {
                    val v = match.groupValues.drop(1).mapNotNull { it.toDoubleOrNull() }
                    if (v.size == 4) {
                        frame["o"] = obj("x" to arr(v[0]), "y" to arr(v[1]))
                        frame["i"] = obj("x" to arr(v[2]), "y" to arr(v[3]))
                    }
                }
                frames.items += frame
            }
            return obj("a" to num(1), "k" to frames)
        }
        val pivot = prop("pivot", doubleArrayOf(0.0, 0.0)).let { normalizeVector(it, 3) }
        // embedScene location already includes Alight Motion's pivot compensation.
        // Use the nested composition centre as the Lottie anchor to avoid double-offsetting it.
        val anchor = pivotCenter?.let { staticProp(it.first, it.second, 0.0) } ?: pivot
        return transformObj(
            anchor,
            prop("location", doubleArrayOf(width / 2.0, height / 2.0)).let { normalizeVector(it, 3) },
            prop("scale", doubleArrayOf(1.0, 1.0), 100.0).let { normalizeVector(it, 3, 100.0) },
            prop("rotation", doubleArrayOf(0.0)), prop("opacity", doubleArrayOf(1.0), 100.0),
        )
    }

    /** Adds a composition-centre offset to a vector property, including animated keyframes. */
    private fun offsetVector(prop: JsonObj, dx: Double, dy: Double): JsonObj {
        val result = JsonObj(LinkedHashMap(prop.fields))
        fun shifted(value: JsonValue?): JsonValue? {
            val source = value as? JsonArr ?: return value
            val values = source.items.toMutableList()
            if (values.isNotEmpty()) {
                val x = (values[0] as? JsonNum)?.value?.toDouble() ?: 0.0
                values[0] = num(x + dx)
            }
            if (values.size > 1) {
                val y = (values[1] as? JsonNum)?.value?.toDouble() ?: 0.0
                values[1] = num(y + dy)
            }
            return JsonArr(values)
        }
        val key = result["k"]
        if (key is JsonArr && key.items.firstOrNull() is JsonObj) {
            result["k"] = JsonArr(key.items.mapTo(mutableListOf()) { item ->
                val frame = item as JsonObj
                val copy = JsonObj(LinkedHashMap(frame.fields))
                frame["s"]?.let { shifted(it)?.let { v -> copy["s"] = v } }
                frame["e"]?.let { shifted(it)?.let { v -> copy["e"] = v } }
                copy
            })
        } else {
            shifted(key)?.let { result["k"] = it }
        }
        return result
    }

    private fun normalizeVector(prop: JsonObj, size: Int, z: Double = 0.0): JsonObj {
        fun fix(value: JsonValue?): JsonValue {
            val values = when (value) {
                is JsonArr -> value.items.mapNotNull { (it as? JsonNum)?.value?.toDouble() }.toMutableList()
                is JsonNum -> mutableListOf(value.value.toDouble())
                else -> mutableListOf()
            }
            while (values.size < size) values += if (values.size == 2) z else values.lastOrNull() ?: 0.0
            return if (size == 1) JsonNum(values.firstOrNull() ?: 0.0) else JsonArr(values.take(size).mapTo(mutableListOf()) { JsonNum(it) })
        }
        val result = obj("a" to (prop["a"] ?: num(0)))
        val key = prop["k"]
        if (key is JsonArr && key.items.firstOrNull() is JsonObj) {
            result["k"] = JsonArr(key.items.mapTo(mutableListOf()) { item ->
                val frame = item as JsonObj
                val out = JsonObj(LinkedHashMap(frame.fields))
                out["s"] = fix(frame["s"])
                if (frame["e"] != null) out["e"] = fix(frame["e"])
                out
            })
        } else result["k"] = fix(key)
        return result
    }

    private fun transformObj(a: JsonObj, p: JsonObj, s: JsonObj, r: JsonObj, o: JsonObj) =
        obj("a" to a, "p" to p, "s" to s, "r" to r, "o" to o)

    private fun staticProp(vararg values: Double) =
        obj("a" to num(0), "k" to if (values.size == 1) num(values[0]) else arr(*values))

    private fun parseColor(raw: String?): Rgba? {
        val hex = raw?.trim()?.removePrefix("#") ?: return null
        if (hex.length != 6 && hex.length != 8) return null
        val n = hex.toLongOrNull(16) ?: return null
        val a: Int; val r: Int; val g: Int; val b: Int
        if (hex.length == 8) {
            a = (n shr 24 and 255).toInt(); r = (n shr 16 and 255).toInt()
            g = (n shr 8 and 255).toInt(); b = (n and 255).toInt()
        } else {
            a = 255; r = (n shr 16 and 255).toInt(); g = (n shr 8 and 255).toInt(); b = (n and 255).toInt()
        }
        return Rgba(r / 255.0, g / 255.0, b / 255.0, a / 255.0)
    }

    private fun Element.toXml(): String = runCatching {
        val transformer = javax.xml.transform.TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(javax.xml.transform.OutputKeys.OMIT_XML_DECLARATION, "yes")
            setOutputProperty(javax.xml.transform.OutputKeys.INDENT, "no")
        }
        val writer = java.io.StringWriter()
        transformer.transform(javax.xml.transform.dom.DOMSource(this), javax.xml.transform.stream.StreamResult(writer))
        writer.toString()
    }.getOrDefault("")

    private fun String.numbers(): DoubleArray = split(',').mapNotNull { it.trim().toDoubleOrNull() }.toDoubleArray()
    private fun Element.intAttr(name: String, fallback: Int) = getAttribute(name).toIntOrNull() ?: fallback
    private fun Element.doubleAttr(name: String, fallback: Double) = getAttribute(name).toDoubleOrNull()?.takeIf { it.isFinite() } ?: fallback
    private fun Element.localTag(): String = (localName ?: tagName.substringAfter(':')).lowercase()
    private fun Element.child(name: String): Element? = elements().firstOrNull { it.localTag() == name.lowercase() }
    private fun Element.elements(): List<Element> = buildList {
        val nodes = childNodes
        for (i in 0 until nodes.length) (nodes.item(i) as? Element)?.let(::add)
    }
    private fun Element.descendants(includeSelf: Boolean = false): List<Element> = buildList {
        if (includeSelf) add(this@descendants)
        elements().forEach { child -> add(child); addAll(child.descendants()) }
    }

    private fun obj(vararg pairs: Pair<String, JsonValue>) = JsonObj(linkedMapOf(*pairs))
    private fun str(value: String): JsonValue = JsonStr(value)
    private fun num(value: Number): JsonValue = JsonNum(value)
    private fun arr(vararg values: Double): JsonArr = JsonArr(values.mapTo(mutableListOf()) { JsonNum(it) })
}

package ir.sina.tgsstudio.renderer

import ir.sina.tgsstudio.document.Layer
import ir.sina.tgsstudio.document.LayerRef
import ir.sina.tgsstudio.document.LayerType
import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.Precomp
import ir.sina.tgsstudio.document.ShapeItem
import ir.sina.tgsstudio.document.ShapeKind
import ir.sina.tgsstudio.document.json.JsonArr
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonNum
import kotlin.math.hypot

/**
 * Turns a [LottieDocument] into a [Scene] for one frame. Pure Kotlin, no drawing: the app maps the
 * scene onto a Canvas. Features that are not rendered yet are reported in [Scene.unsupported]
 * instead of being silently dropped.
 */
class SceneBuilder(private val doc: LottieDocument) {

    private val unsupported = linkedSetOf<String>()
    private var assets: Map<String?, Precomp> = emptyMap()

    fun build(frame: Double, soloLayers: Set<LayerRef> = emptySet()): Scene {
        unsupported.clear()
        assets = doc.precomps.associateBy { it.id }
        val layers = buildLayers(doc.layers, frame, depth = 0, scope = null, soloLayers = soloLayers)
        return Scene(doc.width, doc.height, layers, unsupported.toSet())
    }

    // ---- layers ------------------------------------------------------------------------------

    private fun buildLayers(
        layers: List<Layer>,
        frame: Double,
        depth: Int,
        scope: String?,
        soloLayers: Set<LayerRef> = emptySet(),
    ): List<SceneLayer> {
        if (depth > MAX_PRECOMP_DEPTH) { unsupported += "deeply nested precomps"; return emptyList() }
        fun matrixOf(l: Layer) = Transforms.layerFull(layers, l, frame)
        // Explicit source IDs keep a matte attached when either layer is reordered. Older
        // documents without the extension retain the standard adjacent td/tt fallback.
        val matteSourceIds = layers.mapIndexedNotNull { index, target ->
            if (target.raw.int("tt")?.let { it in 1..4 } == true) {
                target.raw.int("sinaMatteSourceInd") ?: layers.getOrNull(index - 1)?.raw?.int("ind")
            } else null
        }.toSet()

        val out = ArrayList<SceneLayer>()
        // Bottom layer first, so later entries paint on top.
        for (idx in layers.indices.reversed()) {
            val l = layers[idx]
            if (scope == null && soloLayers.isNotEmpty() && LayerRef(null, idx) !in soloLayers) continue
            val layerId = l.raw.int("ind")
            val isReferencedMatteSource = layerId?.let { it in matteSourceIds } == true
            if ((l.raw.int("td") == 1 && isReferencedMatteSource) || l.hidden || frame < l.inPoint || frame >= l.outPoint) continue
            try {
                val built = buildLayer(l, matrixOf(l), frame, depth, LayerRef(scope, idx))
                var matte: Matte? = null
                val tt = l.raw.int("tt")
                if (tt != null && tt != 0) {
                    val explicitSourceId = l.raw.int("sinaMatteSourceInd")
                    val sourceIndex = if (explicitSourceId != null) {
                        layers.indexOfFirst { it.raw.int("ind") == explicitSourceId }
                    } else idx - 1
                    val src = layers.getOrNull(sourceIndex)
                    if (src != null && src.raw.int("td") == 1 && tt in 1..4) {
                        val matteRef = LayerRef(scope, sourceIndex)
                            // A track-matte source is not emitted as a normal layer, so its
                            // visibility window must be applied here. Otherwise a matte whose
                            // ip/op excludes the current frame incorrectly masks its target.
                            val matteActive = !src.hidden && frame >= src.inPoint && frame < src.outPoint
                            val srcLayer = if (matteActive) {
                                buildLayer(src, matrixOf(src), frame, depth, matteRef)
                            } else {
                                SceneLayer(
                                    matteRef, src.name, matrixOf(src), 0.0,
                                    emptyList(), emptyList(), emptyList(), null,
                                    (src.raw.int("sinaBlend") ?: src.raw.int("bm") ?: 0).coerceIn(0, 16),
                                )
                            }
                            matte = Matte(inverted = tt == 2 || tt == 4, layer = srcLayer, luma = tt == 3 || tt == 4)
                    } else if (tt in 1..4) {
                        unsupported += "missing track matte source"
                    } else unsupported += "unknown matte type"
                }
                out += if (matte != null) SceneLayer(built.ref, built.name, built.matrix, built.opacity, built.items, built.children, built.masks, matte, built.blendMode, built.imageData, built.imageWidth, built.imageHeight, built.videoPath, built.videoTimeUs, built.text, built.imagePath) else built
            } catch (e: RuntimeException) {
                unsupported += "malformed layer \"${l.name}\""
            }
        }
        return out
    }

    private fun buildLayer(l: Layer, matrix: Affine, frame: Double, depth: Int, ref: LayerRef): SceneLayer {
        val ks = l.raw.obj("ks")
        val opacity = (PropEval.number(ks?.obj("o"), frame, 100.0) / 100.0).coerceIn(0.0, 1.0)
        if (l.raw.arr("ef")?.items?.isNotEmpty() == true) unsupported += "layer effects"
        if (l.raw.bool("ao") == true) unsupported += "auto-orient"

        val items = ArrayList<PaintItem>()
        val children = ArrayList<SceneLayer>()
        var imageData: String? = null
        var imagePath: String? = null
        var imageWidth = 0
        var imageHeight = 0
        var videoPath: String? = null
        var videoTimeUs = 0L
        var text: SceneText? = null
        when (l.type) {
            LayerType.SHAPE -> shapeContent(l.shapes, frame, Affine.IDENTITY, 1.0, items, emptyList())
            LayerType.SOLID -> solidItem(l)?.let(items::add)
            LayerType.PRECOMP -> {
                val asset = assets[l.refId]
                if (asset == null) unsupported += "missing precomp \"${l.refId}\""
                else {
                    if (l.raw.has("tm")) unsupported += "time remap"
                    val sr = l.raw.double("sr")?.takeIf { it != 0.0 } ?: 1.0
                    children += buildLayers(asset.layers, (frame - l.startTime) / sr, depth + 1, l.refId)
                }
            }
            LayerType.NULL -> Unit
            LayerType.IMAGE -> {
                val asset = doc.root.arr("assets")?.items?.filterIsInstance<JsonObj>()?.firstOrNull { it.string("id") == l.refId }
                imageData = asset?.string("p")?.takeIf { it.startsWith("data:image/") && it.contains(";base64,") }
                imagePath = asset?.string("sinaImagePath")?.takeIf { it.isNotBlank() }
                imageWidth = asset?.int("w") ?: l.raw.int("sw") ?: 0
                imageHeight = asset?.int("h") ?: l.raw.int("sh") ?: 0
                videoPath = asset?.string("sinaVideoPath")?.takeIf { it.isNotBlank() }
                if (videoPath != null) {
                    val speed = l.raw.double("sr")?.takeIf { it > 0.0 } ?: 1.0
                    val sourceStartUs = asset?.double("sinaSourceStartUs")?.toLong() ?: 0L
                    val sourceOffset = l.raw.double("sinaStartFrame") ?: (l.inPoint - l.startTime)
                    val elapsedUs = (((frame - l.startTime - sourceOffset).coerceAtLeast(0.0) / doc.frameRate.coerceAtLeast(1.0)) / speed * 1_000_000.0).toLong()
                    videoTimeUs = sourceStartUs + elapsedUs
                }
                if (imageData == null && imagePath == null && videoPath == null) unsupported += "image asset ${l.refId ?: "(missing)"}"
            }
            LayerType.AUDIO -> Unit
            LayerType.TEXT -> {
                text = textContent(l)
                if (text == null) unsupported += "text layer data"
            }
            else -> unsupported += "layer type ${l.typeCode}"
        }
        return SceneLayer(ref, l.name, matrix, opacity, items, children, masksOf(l, frame), null, (l.raw.int("sinaBlend") ?: l.raw.int("bm") ?: 0).coerceIn(0, 16), imageData, imageWidth, imageHeight, videoPath, videoTimeUs, text, imagePath)
    }

    private fun textContent(layer: Layer): SceneText? {
        val style = layer.raw.obj("t")?.obj("d")?.arr("k")?.items
            ?.firstOrNull()?.let { it as? JsonObj }?.obj("s") ?: return null
        val content = style.string("t") ?: return null
        if (content.isEmpty()) return null
        val fontName = style.string("f").orEmpty()
        val fontInfo = doc.root.obj("fonts")?.arr("list")?.items
            ?.filterIsInstance<JsonObj>()?.firstOrNull { it.string("fName") == fontName }
        val family = fontInfo?.string("fFamily")
            ?: fontName.substringBeforeLast('-', fontName).ifBlank { "sans-serif" }
        val fontStyle = fontInfo?.string("fStyle") ?: fontName.substringAfterLast('-', "")
        val normalizedStyle = fontStyle.lowercase().replace(" ", "").replace("-", "")
        val parsedWeight = when {
            "thin" in normalizedStyle -> 100
            "extralight" in normalizedStyle || "ultralight" in normalizedStyle -> 200
            "light" in normalizedStyle -> 300
            "medium" in normalizedStyle -> 500
            "semibold" in normalizedStyle || "demibold" in normalizedStyle -> 600
            "extrabold" in normalizedStyle || "ultrabold" in normalizedStyle -> 800
            "black" in normalizedStyle || "heavy" in normalizedStyle -> 900
            "bold" in normalizedStyle -> 700
            else -> 400
        }
        val weight = (fontInfo?.int("fWeight")?.takeIf { it in 100..900 } ?: parsedWeight).coerceIn(100, 900)
        val colorValues = style.arr("fc")?.items?.mapNotNull { (it as? JsonNum)?.value?.toDouble() }.orEmpty()
        val color = Rgba(
            colorValues.getOrElse(0) { 1.0 }.coerceIn(0.0, 1.0),
            colorValues.getOrElse(1) { 1.0 }.coerceIn(0.0, 1.0),
            colorValues.getOrElse(2) { 1.0 }.coerceIn(0.0, 1.0),
            (style.double("fa") ?: 1.0).coerceIn(0.0, 1.0),
        )
        val size = (style.double("s") ?: 48.0).coerceIn(1.0, 1536.0)
        val strokeValues = style.arr("sc")?.items?.mapNotNull { (it as? JsonNum)?.value?.toDouble() }.orEmpty()
        val strokeColor = if (strokeValues.size >= 3) Rgba(
            strokeValues[0].coerceIn(0.0, 1.0),
            strokeValues[1].coerceIn(0.0, 1.0),
            strokeValues[2].coerceIn(0.0, 1.0),
            (style.double("sa") ?: 1.0).coerceIn(0.0, 1.0),
        ) else null
        val strokeWidth = (style.double("sw") ?: 0.0).coerceIn(0.0, 256.0)
        val wrapWidth = style.arr("sz")?.items?.firstOrNull()
            ?.let { (it as? JsonNum)?.value?.toDouble() }?.takeIf { it > 0.0 } ?: 512.0
        return SceneText(
            text = content,
            fontFamily = family,
            fontWeight = weight,
            italic = fontStyle.contains("italic", ignoreCase = true),
            fontSize = size,
            color = color,
            alignment = (style.int("j") ?: 0).coerceIn(0, 2),
            lineHeight = (style.double("lh") ?: size * 1.2).coerceAtLeast(size),
            tracking = style.double("tr") ?: style.double("ls") ?: 0.0,
            wrapWidth = wrapWidth.coerceIn(1.0, 8192.0),
            strokeColor = strokeColor,
            strokeWidth = strokeWidth,
        )
    }

    private fun solidItem(l: Layer): PaintItem? {
        val hex = l.raw.string("sc")?.removePrefix("#") ?: return null
        val rgb = hex.toLongOrNull(16) ?: return null
        val w = l.raw.double("sw") ?: return null
        val h = l.raw.double("sh") ?: return null
        val color = Rgba(((rgb shr 16) and 255) / 255.0, ((rgb shr 8) and 255) / 255.0, (rgb and 255) / 255.0, 1.0)
        val c = Shapes.rect(w / 2, h / 2, w, h, 0.0)
        return PaintItem(listOf(c), Affine.IDENTITY, Paint(color, null, 1.0), null, false)
    }

    private fun masksOf(l: Layer, frame: Double): List<SceneMask> {
        val arr = l.raw.arr("masksProperties") ?: return emptyList()
        val out = ArrayList<SceneMask>()
        for (m in arr.items.filterIsInstance<JsonObj>()) {
            val mode = m.string("mode") ?: "a"
            if (mode !in setOf("n", "a", "s", "i", "f")) {
                unsupported += "unknown mask mode"
                continue
            }
            val b = PropEval.path(m.obj("pt"), frame) ?: continue
            val opacity = (PropEval.number(m.obj("o"), frame, 100.0) / 100.0).coerceIn(0.0, 1.0)
            val feather = PropEval.values(m.obj("f"), frame)
            val featherX = feather?.getOrNull(0)?.coerceIn(0.0, 4096.0) ?: 0.0
            val featherY = feather?.getOrNull(1)?.coerceIn(0.0, 4096.0) ?: featherX
            val expansion = PropEval.number(m.obj("x"), frame, 0.0).coerceIn(-4096.0, 4096.0)
            val enabled = mode != "n" && m.bool("sinaEnabled") != false
            if (enabled && mode == "f") unsupported += "mask difference"
            if (enabled && opacity < 0.999) unsupported += "mask opacity"
            if (enabled && (featherX > 0.0 || featherY > 0.0)) unsupported += "mask feather"
            if (enabled && expansion != 0.0) unsupported += "mask expansion"
            out += SceneMask(
                contours = listOf(b.toContour()),
                inverted = m.bool("inv") ?: false,
                mode = mode,
                opacity = opacity,
                featherX = featherX,
                featherY = featherY,
                expansion = expansion,
                enabled = enabled,
            )
        }
        return out
    }

    private fun transformOf(ks: JsonObj?, frame: Double) = Transforms.of(ks, frame)

    // ---- shapes ------------------------------------------------------------------------------

    /**
     * Lottie lists a group's items top to bottom. A fill/stroke applies to every path above it in the
     * same group (after any Trim Paths above it); the item listed first paints last (on top).
     *
     * Child-group contours are returned in the child's local coordinate space. This lets a paint
     * operator in the parent group consume nested geometry while preserving each group's transform.
     */
    private fun shapeContent(items: List<ShapeItem>, frame: Double, parent: Affine, parentOpacity: Double, out: MutableList<PaintItem>, prefix: List<Int>): List<Contour> {
        val tr = items.firstOrNull { it.kind == ShapeKind.TRANSFORM }
        val m = parent * (tr?.let { transformOf(it.raw, frame) } ?: Affine.IDENTITY)
        val groupOpacity = parentOpacity * (tr?.let { PropEval.number(it.raw.obj("o"), frame, 100.0) / 100.0 } ?: 1.0)

        var paths: List<Contour> = emptyList()
        var excludeIntersections = false
        val topToBottom = ArrayList<List<PaintItem>>()

        for ((idx, item) in items.withIndex()) {
            if (item.hidden) continue
            val raw = item.raw
            when (item.kind) {
                ShapeKind.TRANSFORM -> Unit
                ShapeKind.GROUP -> {
                    val sub = ArrayList<PaintItem>()
                    val childPaths = shapeContent(item.children, frame, m, groupOpacity, sub, prefix + idx)
                    topToBottom += sub
                    if (childPaths.isNotEmpty()) {
                        // Child contours exclude the child's group transform; bring them into
                        // this group's local space before applying this group's operators.
                        val childTr = item.children.firstOrNull { it.kind == ShapeKind.TRANSFORM }
                            ?.let { transformOf(it.raw, frame) } ?: Affine.IDENTITY
                        paths = paths + if (childTr == Affine.IDENTITY) childPaths
                            else childPaths.map { it.transformed(childTr) }
                    }
                }
                ShapeKind.PATH -> PropEval.path(raw.obj("ks"), frame)?.let { paths = paths + it.toContour() }
                ShapeKind.RECT -> {
                    val p = PropEval.values(raw.obj("p"), frame); val s = PropEval.values(raw.obj("s"), frame)
                    if (s != null && s.size >= 2) {
                        paths = paths + Shapes.rect(p?.getOrNull(0) ?: 0.0, p?.getOrNull(1) ?: 0.0, s[0], s[1], PropEval.number(raw.obj("r"), frame, 0.0))
                    }
                }
                ShapeKind.ELLIPSE -> {
                    val p = PropEval.values(raw.obj("p"), frame); val s = PropEval.values(raw.obj("s"), frame)
                    if (s != null && s.size >= 2) paths = paths + Shapes.ellipse(p?.getOrNull(0) ?: 0.0, p?.getOrNull(1) ?: 0.0, s[0], s[1])
                }
                ShapeKind.STAR -> {
                    val p = PropEval.values(raw.obj("p"), frame)
                    val polygon = raw.int("sy") == 2
                    if (raw.has("is") && PropEval.number(raw.obj("is"), frame, 0.0) != 0.0 || PropEval.number(raw.obj("os"), frame, 0.0) != 0.0) {
                        unsupported += "star/polygon roundness"
                    }
                    paths = paths + Shapes.star(
                        p?.getOrNull(0) ?: 0.0, p?.getOrNull(1) ?: 0.0,
                        PropEval.number(raw.obj("pt"), frame, 5.0).toInt(),
                        PropEval.number(raw.obj("or"), frame, 50.0),
                        if (polygon) null else PropEval.number(raw.obj("ir"), frame, 25.0),
                        PropEval.number(raw.obj("r"), frame, 0.0),
                    )
                }
                ShapeKind.TRIM -> {
                    paths = Trim.apply(
                        paths,
                        PropEval.number(raw.obj("s"), frame, 0.0), PropEval.number(raw.obj("e"), frame, 100.0),
                        PropEval.number(raw.obj("o"), frame, 0.0), (raw.int("m") ?: 1) == 1,
                    )
                }
                ShapeKind.FILL, ShapeKind.GRADIENT_FILL -> {
                    val paint = paintOf(raw, item.kind == ShapeKind.GRADIENT_FILL, frame, groupOpacity)
                    if (paint != null && paths.isNotEmpty()) {
                        topToBottom += listOf(PaintItem(
                            paths, m, paint, null,
                            (raw.int("r") ?: 1) == 2 || excludeIntersections,
                            prefix + idx,
                        ))
                    }
                }
                ShapeKind.STROKE, ShapeKind.GRADIENT_STROKE -> {
                    val paint = paintOf(raw, item.kind == ShapeKind.GRADIENT_STROKE, frame, groupOpacity)
                    if (paint != null && paths.isNotEmpty()) {
                        topToBottom += listOf(PaintItem(paths, m, paint, strokeOf(raw, frame), false, prefix + idx))
                    }
                }
                ShapeKind.ROUNDED_CORNERS -> {
                    val radius = PropEval.number(raw.obj("r"), frame, 0.0)
                    if (radius > 0.0) paths = paths.map { it.rounded(radius) }
                }
                ShapeKind.REPEATER -> unsupported += "repeater"
                ShapeKind.MERGE -> {
                    // Merge mode 5 is equivalent to even-odd fill for fill-only groups.
                    // A stroke needs the actual boolean boundary, so retain Lottie's renderer.
                    val mode = raw.int("mm") ?: 1
                    when (mode) {
                        1 -> Unit
                        5 -> {
                            excludeIntersections = true
                            if (items.drop(idx + 1).any {
                                    it.kind == ShapeKind.STROKE || it.kind == ShapeKind.GRADIENT_STROKE
                                }) {
                                unsupported += "exclude merge paths with stroke"
                            }
                        }
                        else -> unsupported += "merge paths mode $mode"
                    }
                }
                ShapeKind.UNKNOWN -> unsupported += "shape type \"${item.typeCode}\""
            }
        }
        for (entry in topToBottom.asReversed()) out += entry
        return paths
    }

    private fun paintOf(raw: JsonObj, gradient: Boolean, frame: Double, groupOpacity: Double): Paint? {
        val opacity = (PropEval.number(raw.obj("o"), frame, 100.0) / 100.0).coerceIn(0.0, 1.0) * groupOpacity
        if (!gradient) {
            val c = PropEval.values(raw.obj("c"), frame) ?: return null
            if (c.size < 3) return null
            return Paint(Rgba(c[0], c[1], c[2], c.getOrElse(3) { 1.0 }), null, opacity)
        }
        val g = raw.obj("g") ?: return null
        val count = g.int("p") ?: return null
        val vals = PropEval.values(g.obj("k"), frame) ?: return null
        if (vals.size < count * 4) return null
        val alphaStops = ArrayList<Pair<Double, Double>>()
        var i = count * 4
        while (i + 1 < vals.size) { alphaStops += vals[i] to vals[i + 1]; i += 2 }
        fun alphaAt(pos: Double): Double {
            if (alphaStops.isEmpty()) return 1.0
            if (pos <= alphaStops.first().first) return alphaStops.first().second
            for (k in 1 until alphaStops.size) {
                val (p1, a1) = alphaStops[k]; val (p0, a0) = alphaStops[k - 1]
                if (pos <= p1) return if (p1 > p0) a0 + (a1 - a0) * (pos - p0) / (p1 - p0) else a1
            }
            return alphaStops.last().second
        }
        val stops = List(count) { k -> val pos = vals[k * 4]; GradientStop(pos, Rgba(vals[k * 4 + 1], vals[k * 4 + 2], vals[k * 4 + 3], alphaAt(pos))) }
        val s = PropEval.values(raw.obj("s"), frame) ?: return null
        val e = PropEval.values(raw.obj("e"), frame) ?: return null
        if (s.size < 2 || e.size < 2) return null
        return Paint(null, Gradient((raw.int("t") ?: 1) == 2, s[0], s[1], e[0], e[1], stops), opacity)
    }

    private fun strokeOf(raw: JsonObj, frame: Double): StrokeStyle {
        val cap = when (raw.int("lc")) { 2 -> Cap.ROUND; 3 -> Cap.SQUARE; else -> Cap.BUTT }
        val join = when (raw.int("lj")) { 2 -> Join.ROUND; 3 -> Join.BEVEL; else -> Join.MITER }
        var dashes: DoubleArray? = null
        var phase = 0.0
        val d = raw.arr("d")
        if (d != null) {
            val lens = ArrayList<Double>()
            for (e in d.items.filterIsInstance<JsonObj>()) {
                val v = PropEval.number(e.obj("v"), frame, 0.0)
                when (e.string("n")) { "o" -> phase = v; "d", "g" -> lens += v }
            }
            if (lens.isNotEmpty()) {
                if (lens.size % 2 == 1) lens += lens.toList()
                if (lens.sum() > 0.0) dashes = lens.toDoubleArray()
            }
        }
        return StrokeStyle(PropEval.number(raw.obj("w"), frame, 1.0), cap, join, raw.double("ml") ?: 4.0, dashes, phase, raw.int("al")?.coerceIn(0, 2) ?: 0)
    }

    private companion object { const val MAX_PRECOMP_DEPTH = 8 }
}

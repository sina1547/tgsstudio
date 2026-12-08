package ir.sina.tgsstudio.renderer

import java.util.Locale

/**
 * Editable, source-preserving intermediate representation for Alight Motion XML.
 * SVG is a projection; source XML, animation, typography and unsupported attributes
 * remain attached to nodes and are never flattened into the SVG string.
 */
enum class VectorNodeKind { SCENE, LAYER, GROUP, SHAPE, TEXT, IMAGE, AUDIO, NULL, UNKNOWN }

data class VectorKeyframe<T>(
    val frame: Double,
    val value: T,
    val interpolation: String? = null,
    val outgoing: Pair<Double, Double>? = null,
    val incoming: Pair<Double, Double>? = null,
)

data class VectorTransform(
    val positionX: Double = 0.0,
    val positionY: Double = 0.0,
    val pivotX: Double = 0.0,
    val pivotY: Double = 0.0,
    val scaleX: Double = 1.0,
    val scaleY: Double = 1.0,
    val rotationDegrees: Double = 0.0,
    val opacity: Double = 1.0,
    val tracks: Map<String, List<VectorKeyframe<Double>>> = emptyMap(),
) {
    /** Pivot-aware matrix; rightmost operation is applied first. */
    fun matrix(): Affine =
        Affine.translate(positionX, positionY) *
            Affine.rotate(rotationDegrees) *
            Affine.scale(scaleX, scaleY) *
            Affine.translate(-pivotX, -pivotY)
}

data class VectorStyle(
    val fill: Rgba? = null,
    val stroke: Rgba? = null,
    val strokeWidth: Double = 0.0,
    val fillRule: String = "nonzero",
    val blendMode: String = "normal",
    val gradient: Gradient? = null,
)

data class VectorPath(val contours: List<Contour>, val style: VectorStyle = VectorStyle())

data class VectorSceneNode(
    val id: String,
    val name: String,
    val kind: VectorNodeKind,
    val transform: VectorTransform = VectorTransform(),
    val paths: List<VectorPath> = emptyList(),
    val children: List<VectorSceneNode> = emptyList(),
    val sourceXml: String? = null,
    val sourceAttributes: Map<String, String> = emptyMap(),
    val textContent: String? = null,
    val fontFamily: String? = null,
    val maskTargetId: String? = null,
    val matteMode: String? = null,
    val warnings: List<String> = emptyList(),
) {
    fun find(nodeId: String): VectorSceneNode? {
        if (id == nodeId) return this
        return children.firstNotNullOfOrNull { it.find(nodeId) }
    }

    fun descendants(): Sequence<VectorSceneNode> = sequence {
        yield(this@VectorSceneNode)
        children.forEach { yieldAll(it.descendants()) }
    }
}

data class VectorSceneGraph(
    val width: Int,
    val height: Int,
    val frameRate: Double,
    val durationFrames: Double,
    val root: VectorSceneNode,
    val sourceFormat: String = "alight-motion-xml",
) {
    init {
        require(width > 0 && height > 0)
        require(frameRate.isFinite() && frameRate > 0.0)
        require(durationFrames.isFinite() && durationFrames >= 0.0)
    }

    fun find(nodeId: String) = root.find(nodeId)
}

/**
 * Deterministic SVG geometry projection. It emits nested groups and paths, but
 * does not encode animation, audio, live typography or native compositing.
 * Those semantics remain in VectorSceneGraph for editing and native rendering.
 */
object VectorSceneSvg {
    fun toSvg(graph: VectorSceneGraph): String {
        val body = StringBuilder()
        fun n(value: Double): String =
            if (!value.isFinite()) "0" else String.format(Locale.ROOT, "%.5f", value)
                .trimEnd('0').trimEnd('.').ifEmpty { "0" }

        fun esc(value: String): String = buildString(value.length) {
            value.forEach { ch ->
                append(when (ch) {
                    '&' -> "&amp;"
                    '<' -> "&lt;"
                    '>' -> "&gt;"
                    '"' -> "&quot;"
                    '\'' -> "&apos;"
                    else -> ch.toString()
                })
            }
        }

        fun pathData(contours: List<Contour>): String = buildString {
            contours.forEach { contour ->
                val first = contour.segments.firstOrNull() ?: return@forEach
                append("M").append(n(first.x0)).append(' ').append(n(first.y0))
                contour.segments.forEach { segment ->
                    append(" C").append(n(segment.x1)).append(' ').append(n(segment.y1))
                        .append(' ').append(n(segment.x2)).append(' ').append(n(segment.y2))
                        .append(' ').append(n(segment.x3)).append(' ').append(n(segment.y3))
                }
                if (contour.closed) append(" Z")
            }
        }

        fun color(c: Rgba) = "#%02x%02x%02x".format(
            Locale.ROOT,
            (c.r.coerceIn(0.0, 1.0) * 255).toInt(),
            (c.g.coerceIn(0.0, 1.0) * 255).toInt(),
            (c.b.coerceIn(0.0, 1.0) * 255).toInt(),
        )

        fun matrix(m: Affine) =
            "matrix(${n(m.a)} ${n(m.b)} ${n(m.c)} ${n(m.d)} ${n(m.e)} ${n(m.f)})"

        fun emit(node: VectorSceneNode, parentOpacity: Double) {
            val t = node.transform
            val opacity = (parentOpacity * t.opacity.coerceIn(0.0, 1.0)).coerceIn(0.0, 1.0)
            body.append("<g data-node-id=\"${esc(node.id)}\" data-node-kind=\"${node.kind.name.lowercase()}\">")
            body.append("<g transform=\"${matrix(t.matrix())}\" opacity=\"${n(opacity)}\">")
            node.paths.forEach { path ->
                val d = pathData(path.contours)
                if (d.isEmpty()) return@forEach
                val style = path.style
                val fill = style.fill?.let(::color) ?: "none"
                val stroke = style.stroke?.let(::color) ?: "none"
                body.append("<path d=\"${d}\" fill=\"${fill}\" stroke=\"${stroke}\"")
                if (style.fill != null) body.append(" fill-opacity=\"${n(style.fill.a)}\"")
                if (style.stroke != null) {
                    body.append(" stroke-opacity=\"${n(style.stroke.a)}\"")
                    body.append(" stroke-width=\"${n(style.strokeWidth)}\"")
                }
                body.append(" fill-rule=\"${if (style.fillRule.equals("evenodd", true)) "evenodd" else "nonzero"}\"/>")
            }
            if (node.kind == VectorNodeKind.TEXT && node.textContent != null) {
                body.append("<text data-live-text=\"true\">${esc(node.textContent)}</text>")
            }
            node.children.forEach { emit(it, opacity) }
            body.append("</g></g>")
        }

        graph.root.children.forEach { emit(it, 1.0) }
        return "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"${graph.width}\" height=\"${graph.height}\" viewBox=\"0 0 ${graph.width} ${graph.height}\">$body</svg>"
    }
}

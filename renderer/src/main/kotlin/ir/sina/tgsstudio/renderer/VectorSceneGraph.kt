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
    /** Spatial tangent vectors retained separately from temporal easing handles. */
    val spatialOut: Pair<Double, Double>? = null,
    val spatialIn: Pair<Double, Double>? = null,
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
    /** Exact renderer matrix when parent/precomp transforms cannot be safely decomposed. */
    val matrixOverride: Affine? = null,
) {
    /** Pivot-aware matrix; rightmost operation is applied first. */
    fun matrix(): Affine = matrixOverride ?: (
        Affine.translate(positionX, positionY) *
            Affine.rotate(rotationDegrees) *
            Affine.scale(scaleX, scaleY) *
            Affine.translate(-pivotX, -pivotY)
        )
}

data class VectorStyle(
    val fill: Rgba? = null,
    val stroke: Rgba? = null,
    val strokeWidth: Double = 0.0,
    val fillRule: String = "nonzero",
    val blendMode: String = "normal",
    val gradient: Gradient? = null,
    val opacity: Double = 1.0,
    val strokeCap: String? = null,
    val strokeJoin: String? = null,
    val strokeMiterLimit: Double? = null,
    val strokeDashArray: List<Double>? = null,
    val strokeDashOffset: Double? = null,
)

data class VectorPath(
    val contours: List<Contour>,
    val style: VectorStyle = VectorStyle(),
    val matrix: Affine = Affine.IDENTITY,
)

data class VectorPathKeyframe(val frame: Double, val contours: List<Contour>, val interpolation: String = "linear")

data class VectorPathTrack(val sourcePath: List<Int>, val keyframes: List<VectorPathKeyframe>)

data class VectorMaskGeometry(val contours: List<Contour>, val inverted: Boolean, val mode: String)

data class VectorSceneNode(
    val id: String,
    val name: String,
    val kind: VectorNodeKind,
    val transform: VectorTransform = VectorTransform(),
    val paths: List<VectorPath> = emptyList(),
    /** Animated Bezier path source tracks, retained independently of the current-frame projection. */
    val pathTracks: List<VectorPathTrack> = emptyList(),
    val children: List<VectorSceneNode> = emptyList(),
    val sourceXml: String? = null,
    val sourceAttributes: Map<String, String> = emptyMap(),
    val textContent: String? = null,
    val fontFamily: String? = null,
    val fontSize: Double? = null,
    val fontWeight: Int? = null,
    val fontItalic: Boolean = false,
    val textColor: Rgba? = null,
    val textAlignment: Int = 0,
    val maskTargetId: String? = null,
    val matteMode: String? = null,
    val warnings: List<String> = emptyList(),
    val blendMode: String = "normal",
    val masks: List<VectorMaskGeometry> = emptyList(),
    val matteSourceId: String? = null,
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
        val defs = StringBuilder()
        var gradientIndex = 0
        var maskIndex = 0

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

        fun gradientPaint(gradient: Gradient): String {
            val id = "am-gradient-${gradientIndex++}"
            if (gradient.radial) {
                val radius = kotlin.math.hypot(gradient.x1 - gradient.x0, gradient.y1 - gradient.y0)
                defs.append("<radialGradient id=\"$id\" gradientUnits=\"userSpaceOnUse\" cx=\"${n(gradient.x0)}\" cy=\"${n(gradient.y0)}\" r=\"${n(radius)}\">")
            } else {
                defs.append("<linearGradient id=\"$id\" gradientUnits=\"userSpaceOnUse\" x1=\"${n(gradient.x0)}\" y1=\"${n(gradient.y0)}\" x2=\"${n(gradient.x1)}\" y2=\"${n(gradient.y1)}\">")
            }
            gradient.stops.forEach { stop ->
                defs.append("<stop offset=\"${n(stop.position.coerceIn(0.0, 1.0) * 100)}%\" stop-color=\"${color(stop.color)}\" stop-opacity=\"${n(stop.color.a)}\"/>")
            }
            defs.append(if (gradient.radial) "</radialGradient>" else "</linearGradient>")
            return "url(#$id)"
        }

        fun emit(node: VectorSceneNode) {
            val opacity = node.transform.opacity.coerceIn(0.0, 1.0)
            body.append("<g data-node-id=\"${esc(node.id)}\" data-node-kind=\"${node.kind.name.lowercase()}\" data-blend-mode=\"${esc(node.blendMode)}\"")
            if (node.masks.isNotEmpty()) body.append(" data-mask-count=\"${node.masks.size}\"")
            node.matteMode?.let { body.append(" data-matte-mode=\"${esc(it)}\"") }
            node.matteSourceId?.let { body.append(" data-matte-source=\"${esc(it)}\"") }
            body.append("><g transform=\"${matrix(node.transform.matrix())}\" opacity=\"${n(opacity)}\">")
            var maskGroups = 0
            val additiveMasks = node.masks.filter { it.mode == "a" && !it.inverted }
            if (additiveMasks.isNotEmpty()) {
                val id = "am-clip-${maskIndex++}"
                defs.append("<clipPath id=\"$id\" clipPathUnits=\"userSpaceOnUse\">")
                additiveMasks.forEach { mask ->
                    val d = pathData(mask.contours)
                    if (d.isNotEmpty()) defs.append("<path d=\"$d\" fill-rule=\"nonzero\"/>")
                }
                defs.append("</clipPath>")
                body.append("<g clip-path=\"url(#$id)\">")
                maskGroups++
            }
            node.masks.filterNot { it in additiveMasks }.forEach { mask ->
                val d = pathData(mask.contours)
                if (d.isEmpty()) return@forEach
                val includeShape = when {
                    mask.mode == "i" && !mask.inverted -> true
                    mask.mode in setOf("s", "f") && mask.inverted -> true
                    else -> false
                }
                val id = "am-mask-${maskIndex++}"
                defs.append("<mask id=\"$id\" maskUnits=\"userSpaceOnUse\" maskContentUnits=\"userSpaceOnUse\" x=\"-20000\" y=\"-20000\" width=\"40000\" height=\"40000\">")
                defs.append("<rect x=\"-20000\" y=\"-20000\" width=\"40000\" height=\"40000\" fill=\"${if (includeShape) "black" else "white"}\"/>")
                defs.append("<path d=\"$d\" fill=\"${if (includeShape) "white" else "black"}\" fill-rule=\"nonzero\"/>")
                defs.append("</mask>")
                body.append("<g mask=\"url(#$id)\">")
                maskGroups++
            }
            node.paths.forEach { path ->
                val d = pathData(path.contours)
                if (d.isEmpty()) return@forEach
                val style = path.style
                val fill = style.gradient?.let(::gradientPaint) ?: style.fill?.let(::color) ?: "none"
                val stroke = style.stroke?.let(::color) ?: "none"
                body.append("<g transform=\"${matrix(path.matrix)}\"><path d=\"${d}\" fill=\"${fill}\" stroke=\"${stroke}\"")
                if (style.fill != null) body.append(" fill-opacity=\"${n(style.fill.a)}\"")
                if (style.stroke != null) {
                    body.append(" stroke-opacity=\"${n(style.stroke.a)}\"")
                    body.append(" stroke-width=\"${n(style.strokeWidth)}\"")
                    style.strokeCap?.let { body.append(" stroke-linecap=\"${esc(it)}\"") }
                    style.strokeJoin?.let { body.append(" stroke-linejoin=\"${esc(it)}\"") }
                    style.strokeMiterLimit?.let { body.append(" stroke-miterlimit=\"${n(it)}\"") }
                    style.strokeDashArray?.takeIf { it.isNotEmpty() }?.let { values ->
                        body.append(" stroke-dasharray=\"${values.joinToString(" ") { n(it) }}\"")
                    }
                    style.strokeDashOffset?.let { body.append(" stroke-dashoffset=\"${n(it)}\"") }
                }
                body.append(" opacity=\"${n(style.opacity.coerceIn(0.0, 1.0))}\"")
                body.append(" fill-rule=\"${if (style.fillRule.equals("evenodd", true)) "evenodd" else "nonzero"}\"/></g>")
            }
            if (node.kind == VectorNodeKind.TEXT && node.textContent != null) {
                val size = node.fontSize ?: 48.0
                body.append("<text data-live-text=\"true\" x=\"0\" y=\"${n(size)}\"")
                body.append(" font-family=\"${esc(node.fontFamily ?: "sans-serif")}\"")
                body.append(" font-size=\"${n(size)}\" font-weight=\"${node.fontWeight ?: 400}\"")
                if (node.fontItalic) body.append(" font-style=\"italic\"")
                body.append(" text-anchor=\"${when (node.textAlignment) { 1 -> "end"; 2 -> "middle"; else -> "start" }}\"")
                body.append(" fill=\"${node.textColor?.let(::color) ?: "#ffffff"}\"")
                node.textColor?.let { body.append(" fill-opacity=\"${n(it.a)}\"") }
                body.append(">${esc(node.textContent)}</text>")
            }
            node.children.forEach(::emit)
            repeat(maskGroups) { body.append("</g>") }
            body.append("</g></g>")
        }

        graph.root.children.forEach(::emit)
        val defsBlock = if (defs.isEmpty()) "" else "<defs>$defs</defs>"
        return "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"${graph.width}\" height=\"${graph.height}\" viewBox=\"0 0 ${graph.width} ${graph.height}\">$defsBlock$body</svg>"
    }
}

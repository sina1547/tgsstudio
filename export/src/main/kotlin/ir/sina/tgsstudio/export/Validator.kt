package ir.sina.tgsstudio.export

import ir.sina.tgsstudio.document.Layer
import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.json.JsonArr
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonStr
import ir.sina.tgsstudio.document.json.JsonValue
import ir.sina.tgsstudio.editor.PropWrite
import ir.sina.tgsstudio.editor.TgsPrepare
import ir.sina.tgsstudio.parser.TgsCodec
import ir.sina.tgsstudio.renderer.SceneBuilder
import ir.sina.tgsstudio.renderer.SceneBoundsScanner
import kotlin.math.abs

enum class Severity { ERROR, WARNING }

/**
 * One finding. [code] is a stable id the UI translates; [detail] carries values or names.
 * Errors break Telegram's published TGS limits; warnings are features Telegram is known to reject or ignore.
 */
data class Issue(val severity: Severity, val code: String, val detail: String = "")

object Validator {
    const val MAX_BYTES = 64 * 1024
    const val MAX_SECONDS = 3.0
    const val SIZE = 512

    /**
     * Checks [source] against Telegram's published sticker rules plus the keyframe structure rlottie needs.
     * With [asExported] (the default) the document is prepared exactly as [Exporter] writes it.
     * Pass [encodedSize] when the caller already has the final compressed bytes to avoid compressing twice.
     */
    fun validate(source: LottieDocument, asExported: Boolean = true, encodedSize: Int? = null): List<Issue> {
        val doc = if (asExported) TgsPrepare.telegramExport(source).first else source
        val out = ArrayList<Issue>()
        fun error(code: String, detail: String = "") { out += Issue(Severity.ERROR, code, detail) }
        fun warn(code: String, detail: String = "") { out += Issue(Severity.WARNING, code, detail) }

        // canvas, timing
        if (doc.width != SIZE || doc.height != SIZE) error("canvas_size", "${doc.width}×${doc.height}")
        if (doc.outPoint <= doc.inPoint) error("empty_range", "${doc.inPoint}–${doc.outPoint}")
        // Telegram's page says all animations must run at 60 fps; 30 is not listed, so it is a warning, anything else an error
        if (doc.frameRate == 30.0) warn("frame_rate_30", "30")
        else if (doc.frameRate != 60.0) error("frame_rate", doc.frameRate.toString())
        if (doc.frameRate > 0 && doc.durationSeconds > MAX_SECONDS + 1e-6) error("duration", "%.2f".format(java.util.Locale.ROOT, doc.durationSeconds))
        val bounds = SceneBoundsScanner.scan(doc, doc.inPoint, doc.outPoint)
        if (bounds != null && !bounds.inside(SIZE.toDouble(), SIZE.toDouble())) {
            error(
                "canvas_bounds",
                "%.1f,%.1f–%.1f,%.1f".format(
                    java.util.Locale.ROOT, bounds.left, bounds.top, bounds.right, bounds.bottom,
                ),
            )
        }

        // structure
        for ((scope, layers) in compositions(doc)) {
            val tag = scope ?: "main"
            val seen = HashSet<Int>()
            val byInd = layers.mapNotNull { l -> l.index?.let { it to l } }.toMap()
            for (l in layers) {
                val ind = l.index
                if (ind == null) { warn("layer_without_index", "$tag/${l.name}"); continue }
                if (!seen.add(ind)) error("duplicate_layer_index", "$tag/$ind")
                l.parentIndex?.let { p -> if (p !in byInd) error("missing_parent", "$tag/${l.name}") }
                if (hasParentCycle(l, byInd)) error("parent_cycle", "$tag/${l.name}")
                if (l.inPoint > l.outPoint) error("layer_range", "$tag/${l.name}")
                if (l.raw.has("refId") && doc.precomps.none { it.id == l.refId }) error("missing_precomp", "${l.refId}")
            }
        }
        checkKeyframes(doc.root, "", out)
        PROHIBITED_SCAN(doc.root).forEach { error("prohibited", it) }

        // features Telegram does not support
        val scene = SceneBuilder(doc)
        for (f in scene.build(doc.inPoint).unsupported) if (f !in OFFICIAL_RENDERER_NAMES) warn("unsupported", f)
        // Track mattes remain supported; merge paths and gradient strokes are rejected above per Telegram's published requirements.

        // compressed size last (it is the slowest check); reuse the final size when already encoded.
        val bytes = encodedSize ?: TgsCodec.writeTgs(doc).size
        if (bytes > MAX_BYTES) error("file_size", "%.1f KB".format(java.util.Locale.ROOT, bytes / 1024.0))
        return out.sortedBy { it.severity }
    }

    fun hasErrors(issues: List<Issue>) = issues.any { it.severity == Severity.ERROR }

    private fun compositions(doc: LottieDocument): List<Pair<String?, List<Layer>>> =
        listOf<Pair<String?, List<Layer>>>(null to doc.layers) + doc.precomps.map { it.id to it.layers }

    private fun hasParentCycle(l: Layer, byInd: Map<Int, Layer>): Boolean {
        var cur: Layer? = l; var hops = 0
        while (cur != null && hops++ < 1000) {
            val p = cur.parentIndex ?: return false
            if (p == l.index) return true
            cur = byInd[p]
        }
        return hops >= 1000
    }

    /** Keyframes need a start value, ascending times, and the easing-handle structure rlottie requires. */
    private fun checkKeyframes(v: JsonValue, path: String, out: MutableList<Issue>) {
        when (v) {
            is JsonObj -> {
                val k = v["k"]
                if (k is JsonArr && k.items.isNotEmpty() && k.items.all { it is JsonObj && it.has("t") }) {
                    val kfs = k.items.map { it as JsonObj }
                    kfs.forEachIndexed { i, kf ->
                        val t = kf.double("t") ?: Double.NaN
                        if (!t.isFinite() || (kf["s"] == null && i != kfs.size - 1)) out += Issue(Severity.ERROR, "bad_keyframe", path)
                    }
                    for (viol in PropWrite.violations(kfs)) out += Issue(
                        Severity.ERROR,
                        when (viol.kind) {
                            PropWrite.Violation.Kind.NO_EASING -> "keyframe_no_easing"
                            PropWrite.Violation.Kind.LAST_HAS_EASING -> "keyframe_last_easing"
                            PropWrite.Violation.Kind.UNSORTED -> "keyframes_unsorted"
                        },
                        "$path #${viol.index}",
                    )
                } else v.fields.forEach { (key, child) -> checkKeyframes(child, "$path/$key", out) }
            }
            is JsonArr -> v.items.forEachIndexed { i, c -> checkKeyframes(c, "$path[$i]", out) }
            else -> Unit
        }
    }

    /** Names of renderer notices that [PROHIBITED_SCAN] already reports as errors. */
    private val OFFICIAL_RENDERER_NAMES = setOf("text layers", "image layers", "repeater", "merge paths", "gradient strokes", "layer effects", "auto-orient", "time remap")

    /**
     * The features Telegram's sticker page says must not be used (After Effects names in brackets):
     * masks, layer effects, expressions, images, solids, texts, 3D layers, star shapes,
     * repeaters, merge paths, gradient strokes, time stretching, time remapping, auto-oriented layers.
     * "Auto-bezier keys" cannot be told apart in the JSON and is not checked.
     */
    @Suppress("FunctionName")
    private fun PROHIBITED_SCAN(root: JsonObj): Set<String> {
        val found = linkedSetOf<String>()
        fun walk(v: JsonValue) {
            when (v) {
                is JsonObj -> {
                    if (v["x"] is JsonStr && v.has("k")) found += "expressions"
                    if (v.arr("ef")?.items?.isNotEmpty() == true) found += "layer effects"
                    if (v.arr("masksProperties")?.items?.isNotEmpty() == true) found += "masks"
                    when (v.string("ty")) {
                        "rp" -> found += "repeaters"
                        "sr" -> found += "star shapes"
                        "gs" -> found += "gradient strokes"
                        "mm" -> if ((v.int("mm") ?: 1) != 1) found += "merge paths"
                    }
                    if (v.int("ty") != null) { // a layer: layers have a numeric type, shape items a string one
                        when (v.int("ty")) { 1 -> found += "solids"; 2 -> found += "images"; 5 -> found += "texts" }
                        if (v.int("ddd") == 1) found += "3D layers"
                        if (v.bool("ao") == true) found += "auto-oriented layers"
                        v.double("sr")?.let { if (it != 1.0) found += "time stretching" }
                        if (v.has("tm") && v.int("ty") == 0) found += "time remapping"
                    }
                    v.fields.values.forEach(::walk)
                }
                is JsonArr -> v.items.forEach(::walk)
                else -> Unit
            }
        }
        walk(root)
        if (root.int("ddd") == 1) found += "3D layers"
        return found
    }

    /** Features the renderer might skip silently that Telegram's player does not support. */
    private fun scanFeatures(root: JsonObj): Set<String> {
        val found = linkedSetOf<String>()
        fun walk(v: JsonValue) {
            when (v) {
                is JsonObj -> { if (v.has("tt")) found += "track mattes"; v.fields.values.forEach(::walk) }
                is JsonArr -> v.items.forEach(::walk)
                else -> Unit
            }
        }
        walk(root)
        return found
    }

    private fun sceneBounds(scene: ir.sina.tgsstudio.renderer.Scene): List<Double>? {
        var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        fun visit(layers: List<ir.sina.tgsstudio.renderer.SceneLayer>, outer: ir.sina.tgsstudio.renderer.Affine) {
            for (l in layers) {
                val m = outer * l.matrix
                for (item in l.items) {
                    val im = m * item.matrix
                    for (c in item.contours) for (s in c.segments) {
                        val f = s.flatten(6)
                        for (i in 0 until f.size / 2) { val x = im.mapX(f[2 * i], f[2 * i + 1]); val y = im.mapY(f[2 * i], f[2 * i + 1]); minX = minOf(minX, x); maxX = maxOf(maxX, x); minY = minOf(minY, y); maxY = maxOf(maxY, y) }
                    }
                }
                visit(l.children, m)
            }
        }
        visit(scene.layers, ir.sina.tgsstudio.renderer.Affine.IDENTITY)
        return if (minX > maxX) null else listOf(minX, minY, maxX, maxY)
    }
}

private operator fun List<Double>.component1() = this[0]
private operator fun List<Double>.component2() = this[1]
private operator fun List<Double>.component3() = this[2]
private operator fun List<Double>.component4() = this[3]

package ir.sina.tgsstudio.renderer

import ir.sina.tgsstudio.document.LayerRef

/** Frame-independent output of the renderer: plain data the UI layer can draw with any canvas. */
class Rgba(val r: Double, val g: Double, val b: Double, val a: Double)

class GradientStop(val position: Double, val color: Rgba)

class Gradient(val radial: Boolean, val x0: Double, val y0: Double, val x1: Double, val y1: Double, val stops: List<GradientStop>)

/** Either [color] or [gradient]. [opacity] is 0..1 and already includes group opacities. */
class Paint(val color: Rgba?, val gradient: Gradient?, val opacity: Double)

enum class Cap { BUTT, ROUND, SQUARE }
enum class Join { MITER, ROUND, BEVEL }

class StrokeStyle(
    val width: Double, val cap: Cap, val join: Join, val miterLimit: Double,
    val dashes: DoubleArray?, val dashPhase: Double, val alignment: Int = 0,
)

/** One fill or one stroke over a set of contours. [matrix] maps contour space into the owning layer's space. */
class PaintItem(
    val contours: List<Contour>,
    val matrix: Affine,
    val paint: Paint,
    val stroke: StrokeStyle?,   // null = fill
    val evenOdd: Boolean,
    /** Index path of the fill/stroke item inside the layer's shapes (for hit testing); empty for solids. */
    val shapePath: List<Int> = emptyList(),
)

class SceneMask(
    val contours: List<Contour>,
    val inverted: Boolean,
    val mode: String = "a",
    val opacity: Double = 1.0,
    val featherX: Double = 0.0,
    val featherY: Double = 0.0,
    val expansion: Double = 0.0,
    val enabled: Boolean = true,
)

/** [inverted] flips an alpha matte (Lottie tt = 2). */
class Matte(val inverted: Boolean, val layer: SceneLayer, val luma: Boolean = false)

/** Live text payload retained by the native scene renderer. */
class SceneText(
    val text: String,
    val fontFamily: String,
    val fontWeight: Int,
    val italic: Boolean,
    val fontSize: Double,
    val color: Rgba,
    val alignment: Int,
    val lineHeight: Double,
    val tracking: Double,
    val wrapWidth: Double,
    val strokeColor: Rgba? = null,
    val strokeWidth: Double = 0.0,
)

class SceneLayer(
    val ref: LayerRef,
    val name: String,
    /** Full matrix into the parent space of the composition (own transform + layer parents). */
    val matrix: Affine,
    val opacity: Double,
    val items: List<PaintItem>,
    val children: List<SceneLayer>,
    val masks: List<SceneMask>,
    val matte: Matte?,
    /** Lottie layer blend mode code (0 = Normal). */
    val blendMode: Int = 0,
    /** Embedded Lottie image asset (data URI); decoded only by the Android drawing layer. */
    val imageData: String? = null,
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
    /** Optional app-owned video file and source timestamp for a native video media layer. */
    val videoPath: String? = null,
    val videoTimeUs: Long = 0L,
    /** Live text remains text; it is not destructively converted to a path. */
    val text: SceneText? = null,
    /** External still-image path retained from an Alight Motion media asset. */
    val imagePath: String? = null,
)

class Scene(val width: Int, val height: Int, val layers: List<SceneLayer>, val unsupported: Set<String>)


/**
 * True when a scene contains something the renderer can actually paint.
 * Empty precomposition wrappers and null-only scenes are not drawable content.
 */
fun Scene.hasDrawableContent(): Boolean {
    fun SceneLayer.hasContent(): Boolean =
        items.isNotEmpty() ||
            imageData != null ||
            imagePath != null ||
            videoPath != null ||
            text != null ||
            children.any { it.hasContent() } ||
            (matte?.layer?.hasContent() == true)

    return layers.any { it.hasContent() }
}

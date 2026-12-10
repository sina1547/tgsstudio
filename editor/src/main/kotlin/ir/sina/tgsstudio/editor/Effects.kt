package ir.sina.tgsstudio.editor

import ir.sina.tgsstudio.document.DocIndex
import ir.sina.tgsstudio.document.LayerRef
import ir.sina.tgsstudio.document.LayerType
import ir.sina.tgsstudio.document.ShapeKind
import ir.sina.tgsstudio.document.json.JsonArr
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonValue
import ir.sina.tgsstudio.document.json.deepCopy
import ir.sina.tgsstudio.renderer.PropEval
import ir.sina.tgsstudio.renderer.Rgba
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

enum class EffectWork { TRANSFORM, OPACITY, TRIM, GLOW, FAKE_3D, UNSUPPORTED }

/** The ready-made effects. [id] is stable (used in saved presets); the English [title] is what layers created by an effect are named after. */
enum class EffectKind(val id: String, val title: String, val work: EffectWork, val periodic: Boolean = false, val directional: Boolean = false) {
    FADE_IN("fade_in", "Fade In", EffectWork.OPACITY),
    FADE_OUT("fade_out", "Fade Out", EffectWork.OPACITY),
    ZOOM_IN("zoom_in", "Zoom In", EffectWork.TRANSFORM),
    ZOOM_OUT("zoom_out", "Zoom Out", EffectWork.TRANSFORM),
    SHAKE("shake", "Shake", EffectWork.TRANSFORM, periodic = true),
    BOUNCE("bounce", "Bounce", EffectWork.TRANSFORM),
    PULSE("pulse", "Pulse", EffectWork.TRANSFORM, periodic = true),
    ROTATE("rotate", "Rotation", EffectWork.TRANSFORM, periodic = true, directional = true),
    SCALE("scale", "Scale", EffectWork.TRANSFORM),
    SLIDE_IN("slide_in", "Slide In", EffectWork.TRANSFORM, directional = true),
    SLIDE_OUT("slide_out", "Slide Out", EffectWork.TRANSFORM, directional = true),
    OPACITY("opacity", "Opacity", EffectWork.OPACITY, periodic = true),
    FLOAT("float", "Float", EffectWork.TRANSFORM, periodic = true),
    WIGGLE("wiggle", "Wiggle", EffectWork.TRANSFORM, periodic = true),
    SWING("swing", "Swing", EffectWork.TRANSFORM, periodic = true, directional = true),
    BREATHE("breathe", "Breathe", EffectWork.TRANSFORM, periodic = true),
    JELLY("jelly", "Jelly", EffectWork.TRANSFORM, periodic = true),
    HEARTBEAT("heartbeat", "Heartbeat", EffectWork.TRANSFORM, periodic = true),
    WOBBLE("wobble", "Wobble", EffectWork.TRANSFORM, periodic = true),
    TADA("tada", "Tada", EffectWork.TRANSFORM),
    HOP("hop", "Hop", EffectWork.TRANSFORM, periodic = true),
    ORBIT("orbit", "Orbit", EffectWork.TRANSFORM, periodic = true),
    FLIP("flip", "Flip", EffectWork.TRANSFORM, periodic = true),
    ZOOM_POP("zoom_pop", "Zoom Pop", EffectWork.OPACITY),
    MOVE_ALONG_PATH("move_along_path", "Move Along Path", EffectWork.TRANSFORM, periodic = true, directional = true),
    DRAW_ON("draw_on", "Draw On", EffectWork.TRIM),
    SHAPE_DRAW("shape_draw", "Shape Draw", EffectWork.TRIM, directional = true),
    DRAW_OFF("draw_off", "Draw Off", EffectWork.TRIM),
    GLOW("glow", "Glow", EffectWork.GLOW, periodic = true),
    FAKE_3D("fake_3d", "Fake 3D", EffectWork.FAKE_3D),
    RASTER_EXTRUDE("raster_extrude", "Raster Extrude", EffectWork.FAKE_3D),
    /** Gaussian blur is an After Effects layer effect, which Telegram's TGS format forbids. Listed so users learn why it is missing. */
    BLUR("blur", "Blur", EffectWork.UNSUPPORTED);

    val supported: Boolean get() = work != EffectWork.UNSUPPORTED

    /** Sensible starting values for a document running at [fps]. */
    fun defaults(fps: Double, start: Double = 0.0): EffectParams {
        fun sec(s: Double) = Math.rint(s * fps)
        return when (this) {
            FADE_IN, FADE_OUT -> EffectParams(start, sec(0.5))
            ZOOM_IN, ZOOM_OUT, SCALE, SLIDE_IN, SLIDE_OUT -> EffectParams(start, sec(0.5))
            SHAKE -> EffectParams(start, sec(0.6))
            BOUNCE -> EffectParams(start, sec(1.0))
            PULSE -> EffectParams(start, sec(0.8), loop = true)
            ROTATE -> EffectParams(start, sec(1.5), loop = true, direction = 1, rotationDegrees = 360.0)
            OPACITY -> EffectParams(start, sec(1.0), loop = true)
            FLOAT, BREATHE -> EffectParams(start, sec(2.0), loop = true)
            WIGGLE -> EffectParams(start, sec(0.7), loop = true)
            SWING -> EffectParams(start, sec(1.2), loop = true)
            JELLY -> EffectParams(start, sec(0.9), loop = true)
            HEARTBEAT -> EffectParams(start, sec(0.9), loop = true)
            WOBBLE -> EffectParams(start, sec(1.0), loop = true)
            TADA -> EffectParams(start, sec(0.65))
            HOP -> EffectParams(start, sec(1.0), loop = true)
            ORBIT -> EffectParams(start, sec(1.6), loop = true)
            FLIP -> EffectParams(start, sec(1.0), loop = true)
            ZOOM_POP -> EffectParams(start, sec(0.8))
            MOVE_ALONG_PATH -> EffectParams(start, sec(2.0), direction = 1)
            DRAW_ON, DRAW_OFF, SHAPE_DRAW -> EffectParams(start, sec(1.0))
            GLOW -> EffectParams(start, sec(1.5), loop = false)
            FAKE_3D -> EffectParams(start, sec(0.8), depth = 28.0, perspective = 8.0, bevel = 2.0, lightAngle = 315.0, lightIntensity = 70.0, shadow = 32.0, depthLayers = 5.0)
            RASTER_EXTRUDE -> EffectParams(start, sec(1.0), depth = 34.0, perspective = 10.0, bevel = 2.0, lightAngle = 315.0, lightIntensity = 78.0, shadow = 38.0, depthLayers = 7.0)
            BLUR -> EffectParams(start, sec(1.0))
        }
    }

    companion object { fun byId(id: String) = entries.firstOrNull { it.id == id } }
}

/**
 * [durationFrames] is one cycle; [strength] 100 = the default intensity (0..300); [loop] repeats periodic effects until the
 * end of the timeline; [direction]: 0 left, 1 right, 2 up, 3 down (slides) or 0 anticlockwise / 1 clockwise (rotation).
 * [rotationDegrees] sets the exact rotation sweep for each rotation cycle (0..360 degrees).
 */
enum class RasterExtrudeMode(val id: String, val title: String) {
    STANDARD("standard", "Standard"),
    GENTLE_PERSPECTIVE("gentle_perspective", "Gentle Perspective"),
    PRINTER_3D("3d_printer", "3D Printer"),
    SPIN_360("spin_360", "Spin 360"),
    TRANSITION_IN_SPIN("transition_in_spin", "Transition In Spin"),
    TRANSITION_IN_TUMBLE("transition_in_tumble", "Transition In Tumble");
    companion object { fun byId(id: String) = entries.firstOrNull { it.id == id } }
}

enum class MotionPathPlacement(val id: String) {
    ALONG("along"), ON("on"), UNDER("under");
    companion object { fun byId(id: String) = entries.firstOrNull { it.id == id } ?: ALONG }
}

data class EffectParams(
    val startFrame: Double = 0.0,
    val durationFrames: Double = 30.0,
    val strength: Double = 100.0,
    val loop: Boolean = false,
    val direction: Int = 0,
    val depth: Double = 28.0,
    val perspective: Double = 8.0,
    val bevel: Double = 2.0,
    val lightAngle: Double = 315.0,
    val lightIntensity: Double = 70.0,
    val shadow: Double = 32.0,
    val depthLayers: Double = 5.0,
    /** Absolute rotation per cycle, in degrees (full 0..360 range). */
    val rotationDegrees: Double = 360.0,
    /** Fake 3D projected rotation angles, independently controlled on each axis. */
    val fake3dRotationX: Double = 0.0,
    val fake3dRotationY: Double = 0.0,
    val fake3dRotationZ: Double = 0.0,
    val fake3dJelly: Boolean = false,
    val fake3dJellyStrength: Double = 100.0,
    val fake3dTada: Boolean = false,
    val fake3dTadaStrength: Double = 100.0,
    /** Two real Lottie gradient stops used on the inset face overlay. */
    val fake3dInteriorColor: Rgba = Rgba(0.10, 0.72, 0.88, 1.0),
    val fake3dInteriorFade: Rgba = Rgba(0.28, 0.16, 0.62, 1.0),
    val fake3dWidth: Double = 100.0,
    val fake3dHeight: Double = 100.0,
    val fake3dPositionX: Double = 0.0,
    val fake3dPositionY: Double = 0.0,
    val fake3dPositionZ: Double = 0.0,
    val fake3dScaleX: Double = 100.0,
    val fake3dScaleY: Double = 100.0,
    val fake3dScaleZ: Double = 100.0,
    val fake3dLightSourceX: Double = -100.0,
    val fake3dLightSourceY: Double = 100.0,
    val fake3dLightSourceZ: Double = 200.0,
    val rasterExtrudeMode: RasterExtrudeMode = RasterExtrudeMode.STANDARD,
    /** Blend mode selected for the applied effect/source layer; -1 keeps the existing mode. */
    val effectBlendMode: Int = -1,
    val fake3dBackgroundEnabled: Boolean = false,
    val fake3dBackgroundColor: Rgba = Rgba(0.035, 0.055, 0.09, 1.0),
    val fake3dBackgroundFade: Rgba = Rgba(0.12, 0.28, 0.42, 1.0),
    val fake3dLightColor: Rgba = Rgba(1.0, 0.92, 0.76, 1.0),
    val fake3dShadowColor: Rgba = Rgba(0.015, 0.02, 0.035, 0.82),
    /** Position the moving object's centre on, above, or below the selected path. */
    val motionPathPlacement: MotionPathPlacement = MotionPathPlacement.ALONG,
    /** Perpendicular distance from the path in document units; used by ON and UNDER. */
    val pathOffset: Double = 24.0,
)

enum class EffectNote { BLUR_UNSUPPORTED, SHORTENED_TO_TIMELINE, NOT_ENOUGH_TIME, NO_STROKE, NOT_A_SHAPE_LAYER, GLOW_ADDS_LAYERS, FAKE_3D_ADDS_LAYERS, FAKE_3D_INTERIOR_SHAPE_ONLY, NO_PATH_SELECTED, NO_TARGET }

class EffectResult(val targets: List<LayerTarget>, val notes: Set<EffectNote>, val applied: Int)

/** A saved, named parameter set for an effect (the user's own presets). */
data class EffectPreset(val name: String, val kind: EffectKind, val params: EffectParams)

object EffectPresets {
    fun toJson(list: List<EffectPreset>): String = ir.sina.tgsstudio.document.json.JsonWriter.write(JsonArr(list.mapTo(mutableListOf<JsonValue>()) { p ->
        obj("name" to str(p.name), "kind" to str(p.kind.id), "start" to jn(p.params.startFrame), "duration" to jn(p.params.durationFrames), "strength" to jn(p.params.strength),
            "loop" to ir.sina.tgsstudio.document.json.JsonBool(p.params.loop), "direction" to int(p.params.direction),
            "motionPathPlacement" to str(p.params.motionPathPlacement.id), "pathOffset" to jn(p.params.pathOffset),
            "depth" to jn(p.params.depth), "perspective" to jn(p.params.perspective), "bevel" to jn(p.params.bevel),
            "lightAngle" to jn(p.params.lightAngle), "lightIntensity" to jn(p.params.lightIntensity), "shadow" to jn(p.params.shadow), "depthLayers" to jn(p.params.depthLayers),
            "rotationDegrees" to jn(p.params.rotationDegrees),
            "fake3dRotationX" to jn(p.params.fake3dRotationX), "fake3dRotationY" to jn(p.params.fake3dRotationY), "fake3dRotationZ" to jn(p.params.fake3dRotationZ),
            "fake3dJelly" to ir.sina.tgsstudio.document.json.JsonBool(p.params.fake3dJelly), "fake3dJellyStrength" to jn(p.params.fake3dJellyStrength),
            "fake3dTada" to ir.sina.tgsstudio.document.json.JsonBool(p.params.fake3dTada), "fake3dTadaStrength" to jn(p.params.fake3dTadaStrength),
            "fake3dInteriorColor" to obj("r" to jn(p.params.fake3dInteriorColor.r), "g" to jn(p.params.fake3dInteriorColor.g), "b" to jn(p.params.fake3dInteriorColor.b), "a" to jn(p.params.fake3dInteriorColor.a)),
            "fake3dInteriorFade" to obj("r" to jn(p.params.fake3dInteriorFade.r), "g" to jn(p.params.fake3dInteriorFade.g), "b" to jn(p.params.fake3dInteriorFade.b), "a" to jn(p.params.fake3dInteriorFade.a)),
            "fake3dWidth" to jn(p.params.fake3dWidth), "fake3dHeight" to jn(p.params.fake3dHeight),
            "fake3dPositionX" to jn(p.params.fake3dPositionX), "fake3dPositionY" to jn(p.params.fake3dPositionY), "fake3dPositionZ" to jn(p.params.fake3dPositionZ),
            "fake3dScaleX" to jn(p.params.fake3dScaleX), "fake3dScaleY" to jn(p.params.fake3dScaleY), "fake3dScaleZ" to jn(p.params.fake3dScaleZ),
            "fake3dLightSourceX" to jn(p.params.fake3dLightSourceX), "fake3dLightSourceY" to jn(p.params.fake3dLightSourceY), "fake3dLightSourceZ" to jn(p.params.fake3dLightSourceZ),
            "rasterExtrudeMode" to str(p.params.rasterExtrudeMode.id),
            "effectBlendMode" to int(p.params.effectBlendMode),
            "fake3dBackgroundEnabled" to ir.sina.tgsstudio.document.json.JsonBool(p.params.fake3dBackgroundEnabled),
            "fake3dBackgroundColor" to obj("r" to jn(p.params.fake3dBackgroundColor.r), "g" to jn(p.params.fake3dBackgroundColor.g), "b" to jn(p.params.fake3dBackgroundColor.b), "a" to jn(p.params.fake3dBackgroundColor.a)),
            "fake3dBackgroundFade" to obj("r" to jn(p.params.fake3dBackgroundFade.r), "g" to jn(p.params.fake3dBackgroundFade.g), "b" to jn(p.params.fake3dBackgroundFade.b), "a" to jn(p.params.fake3dBackgroundFade.a)),
            "fake3dLightColor" to obj("r" to jn(p.params.fake3dLightColor.r), "g" to jn(p.params.fake3dLightColor.g), "b" to jn(p.params.fake3dLightColor.b), "a" to jn(p.params.fake3dLightColor.a)),
            "fake3dShadowColor" to obj("r" to jn(p.params.fake3dShadowColor.r), "g" to jn(p.params.fake3dShadowColor.g), "b" to jn(p.params.fake3dShadowColor.b), "a" to jn(p.params.fake3dShadowColor.a)))
    }))

    fun fromJson(text: String): List<EffectPreset> = runCatching {
        (ir.sina.tgsstudio.document.json.JsonParser.parse(text) as JsonArr).items.mapNotNull { v ->
            val o = v as? JsonObj ?: return@mapNotNull null
            val kind = EffectKind.byId(o.string("kind") ?: return@mapNotNull null) ?: return@mapNotNull null
            val legacyLightAngle = o.double("lightAngle") ?: 315.0
            val legacyLightRadians = Math.toRadians((legacyLightAngle + 180.0) % 360.0)
            EffectPreset(o.string("name") ?: kind.title, kind, EffectParams(
                startFrame = o.double("start") ?: 0.0, durationFrames = o.double("duration") ?: 30.0, strength = o.double("strength") ?: 100.0,
                loop = o.bool("loop") ?: false, direction = o.int("direction") ?: 0,
                motionPathPlacement = MotionPathPlacement.byId(o.string("motionPathPlacement") ?: "along"),
                pathOffset = (o.double("pathOffset") ?: 24.0).coerceIn(0.0, 10000.0),
                depth = o.double("depth") ?: 28.0, perspective = o.double("perspective") ?: 8.0, bevel = o.double("bevel") ?: 2.0,
                lightAngle = legacyLightAngle, lightIntensity = o.double("lightIntensity") ?: 70.0,
                shadow = o.double("shadow") ?: 32.0, depthLayers = o.double("depthLayers") ?: 5.0,
                rotationDegrees = o.double("rotationDegrees") ?: 360.0,
                fake3dRotationX = o.double("fake3dRotationX") ?: 0.0,
                fake3dRotationY = o.double("fake3dRotationY") ?: 0.0,
                fake3dRotationZ = o.double("fake3dRotationZ") ?: 0.0,
                fake3dJelly = o.bool("fake3dJelly") ?: false,
                fake3dJellyStrength = o.double("fake3dJellyStrength") ?: 100.0,
                fake3dTada = o.bool("fake3dTada") ?: false,
                fake3dTadaStrength = o.double("fake3dTadaStrength") ?: 100.0,
                fake3dInteriorColor = o.obj("fake3dInteriorColor")?.let { Rgba(it.double("r") ?: 0.10, it.double("g") ?: 0.72, it.double("b") ?: 0.88, it.double("a") ?: 1.0) } ?: Rgba(0.10, 0.72, 0.88, 1.0),
                fake3dInteriorFade = o.obj("fake3dInteriorFade")?.let { Rgba(it.double("r") ?: 0.28, it.double("g") ?: 0.16, it.double("b") ?: 0.62, it.double("a") ?: 1.0) } ?: Rgba(0.28, 0.16, 0.62, 1.0),
                fake3dWidth = o.double("fake3dWidth") ?: 100.0, fake3dHeight = o.double("fake3dHeight") ?: 100.0,
                fake3dPositionX = o.double("fake3dPositionX") ?: 0.0, fake3dPositionY = o.double("fake3dPositionY") ?: 0.0, fake3dPositionZ = o.double("fake3dPositionZ") ?: 0.0,
                fake3dScaleX = o.double("fake3dScaleX") ?: 100.0, fake3dScaleY = o.double("fake3dScaleY") ?: 100.0, fake3dScaleZ = o.double("fake3dScaleZ") ?: 100.0,
                fake3dLightSourceX = o.double("fake3dLightSourceX") ?: kotlin.math.cos(legacyLightRadians) * 100.0,
                fake3dLightSourceY = o.double("fake3dLightSourceY") ?: kotlin.math.sin(legacyLightRadians) * 100.0,
                fake3dLightSourceZ = o.double("fake3dLightSourceZ") ?: 200.0,
                rasterExtrudeMode = RasterExtrudeMode.byId(o.string("rasterExtrudeMode") ?: "standard") ?: RasterExtrudeMode.STANDARD,
                effectBlendMode = (o.int("effectBlendMode") ?: -1).coerceIn(-1, 15),
                fake3dBackgroundEnabled = o.bool("fake3dBackgroundEnabled") ?: false,
                fake3dBackgroundColor = o.obj("fake3dBackgroundColor")?.let { Rgba(it.double("r") ?: 0.035, it.double("g") ?: 0.055, it.double("b") ?: 0.09, it.double("a") ?: 1.0) } ?: Rgba(0.035, 0.055, 0.09, 1.0),
                fake3dBackgroundFade = o.obj("fake3dBackgroundFade")?.let { Rgba(it.double("r") ?: 0.12, it.double("g") ?: 0.28, it.double("b") ?: 0.42, it.double("a") ?: 1.0) } ?: Rgba(0.12, 0.28, 0.42, 1.0),
                fake3dLightColor = o.obj("fake3dLightColor")?.let { Rgba(it.double("r") ?: 1.0, it.double("g") ?: 0.92, it.double("b") ?: 0.76, it.double("a") ?: 1.0) } ?: Rgba(1.0, 0.92, 0.76, 1.0),
                fake3dShadowColor = o.obj("fake3dShadowColor")?.let { Rgba(it.double("r") ?: 0.015, it.double("g") ?: 0.02, it.double("b") ?: 0.035, it.double("a") ?: 0.82) } ?: Rgba(0.015, 0.02, 0.035, 0.82)))
        }
    }.getOrDefault(emptyList())
}

/**
 * Applies effects as real, editable Lottie animation, never as a hidden recipe:
 *  - move/scale/rotate effects animate a Null parent ("Fx: …") that rests at the identity transform and pivots on the layer's
 *    centre, so any number of them stack by nesting and each can be removed or re-timed in the Timeline;
 *  - opacity effects keyframe the layer's own opacity, composed with whatever animation it already has;
 *  - Draw On/Off use Trim Paths; Glow adds translucent stroked copies. Blur is refused (TGS forbids layer effects).
 * Everything is ordinary keyframes with valid easing handles, so the exported file passes the Telegram checks.
 */
object EffectEngine {
    const val FX_PREFIX = "Fx: "

    private val easeOut = Easing.EASE_OUT
    private val easeIn = Easing.EASE_IN
    private val easeInOut = Easing.EASE_IN_OUT

    private class Key(val frame: Double, val v: DoubleArray, val ease: Easing = easeInOut)

    fun apply(s: EditorSession, targets: List<LayerTarget>, kind: EffectKind, p: EffectParams, pathTarget: ShapeTarget? = null): EffectResult {
        if (kind == EffectKind.MOVE_ALONG_PATH) return applyAlongPath(s, targets, p, pathTarget)
        if (!kind.supported) return EffectResult(targets, setOf(EffectNote.BLUR_UNSUPPORTED), 0)
        if (targets.isEmpty()) return EffectResult(targets, setOf(EffectNote.NO_TARGET), 0)
        val notes = LinkedHashSet<EffectNote>()
        val finished = ArrayList<LayerRef>(); var applied = 0
        // Process bottom-most first, so inserted effect layers never shift an unprocessed target.
        for (t in targets.sortedByDescending { it.layer.index }) {
            val ref = t.layer
            // Raster Extrude is an animation preset: derive its timing from the selected layer's own in/out points.
            val layerRaw = s.index.layerRaw(ref)
            val targetLayerId = layerRaw?.int("ind")
            val targetParams = if (kind == EffectKind.RASTER_EXTRUDE) {
                val layerIn = layerRaw?.double("ip") ?: s.doc.inPoint
                val layerOut = layerRaw?.double("op") ?: s.doc.outPoint
                p.copy(startFrame = layerIn, durationFrames = (layerOut - layerIn).coerceAtLeast(2.0))
            } else p
            val timeline = timelineFor(s.doc.inPoint, s.doc.outPoint, targetParams, kind, notes)
            if (timeline == null) { notes += EffectNote.NOT_ENOUGH_TIME; continue }
            var newRef: LayerRef = ref; var inserted = 0
            val ok = when (kind.work) {
                EffectWork.TRANSFORM -> {
                    val wrapped = wrapWithNull(s, ref, kind, targetParams, timeline, notes)
                    if (wrapped == null) false else { newRef = wrapped; inserted = 1; true }
                }
                EffectWork.OPACITY -> {
                    val sourceKs = s.index.layerRaw(ref)?.obj("ks")
                    val settings = obj("hadOpacity" to ir.sina.tgsstudio.document.json.JsonBool(sourceKs?.get("o") != null))
                    sourceKs?.get("o")?.let { settings["originalOpacity"] = it.deepCopy() }
                    opacity(s, ref, kind, targetParams, timeline)
                    val wrapped = wrapWithNull(s, ref, kind, targetParams, timeline, notes, effectSettings = settings)
                    if (wrapped == null) false else { newRef = wrapped; inserted = 1; true }
                }
                EffectWork.TRIM -> {
                    val originalShapes = s.index.layerRaw(ref)?.arr("shapes")?.deepCopy()
                    val settings = obj()
                    originalShapes?.let { settings["originalShapes"] = it }
                    val trimmed = trim(s, ref, kind, targetParams, timeline, notes)
                    if (!trimmed) false else {
                        val wrapped = wrapWithNull(s, ref, kind, p, timeline, notes, effectSettings = settings)
                        if (wrapped == null) false else { newRef = wrapped; inserted = 1; true }
                    }
                }
                EffectWork.GLOW -> glow(s, ref, targetParams, timeline, notes).also { if (it) inserted = 3 }
                EffectWork.FAKE_3D -> {
                    val hasShapeInterior = s.index.layer(ref)?.type == LayerType.SHAPE && Targets.styleItems(s.index, LayerTarget(ref)).any { it.string("ty") == "fl" || it.string("ty") == "gf" }
                    inserted = fake3d(s, ref, targetParams, timeline, notes, kind)
                    if (inserted > 0 && hasShapeInterior) newRef = LayerRef(ref.scope, ref.index + 4)
                    inserted > 0
                }
                EffectWork.UNSUPPORTED -> false
            }
            if (ok) {
                applied++
                if (targetParamsBlendEnabled(p) && targetLayerId != null) {
                    val current = s.index.layerArray(ref.scope)?.items?.indexOfFirst { (it as? JsonObj)?.int("ind") == targetLayerId } ?: -1
                    if (current >= 0) s.index.layerRaw(LayerRef(ref.scope, current))?.putInt("bm", p.effectBlendMode.coerceIn(0, 15))
                }
            }
            // everything already finished sits above this layer's old position in the array, so it moved down by what was inserted
            if (inserted > 0) for (i in finished.indices) if (finished[i].scope == ref.scope && finished[i].index > ref.index) finished[i] = LayerRef(ref.scope, finished[i].index + inserted)
            finished += newRef
        }
        val out = finished.map { LayerTarget(it) }
        return EffectResult(out, notes, applied)
    }

    private fun applyAlongPath(s: EditorSession, targets: List<LayerTarget>, p: EffectParams, pathTarget: ShapeTarget?): EffectResult {
        val pathRef = pathTarget?.ref ?: return EffectResult(targets, setOf(EffectNote.NO_PATH_SELECTED), 0)
        // The selected path may live several parent-linked layers below the selected path row.
        // Exclude the whole source branch so its parent Null/group is never animated as the target.
        val pathBranch = LinkedHashSet<LayerRef>()
        var pathAncestor: LayerRef? = pathRef.layer
        while (pathAncestor != null && pathBranch.add(pathAncestor)) {
            pathAncestor = ParentOps.parentOf(s.index, pathAncestor)
        }
        val objectTargets = targets.filter { it.layer !in pathBranch }
        if (objectTargets.isEmpty()) return EffectResult(targets, setOf(EffectNote.NO_TARGET), 0)
        val bezier = s.motionPathBezier(pathRef)
        if (bezier == null || PathOps.segmentCount(bezier) < 1) return EffectResult(targets, setOf(EffectNote.NO_TARGET), 0)
        val pathMatrix = s.pathToDoc(pathRef)
        val notes = LinkedHashSet<EffectNote>()
        val finished = ArrayList<LayerRef>()
        var applied = 0
        for (target in objectTargets.sortedByDescending { it.layer.index }) {
            val timeline = timelineFor(s.doc.inPoint, s.doc.outPoint, p, EffectKind.MOVE_ALONG_PATH, notes) ?: continue
            val parentInverse = Spaces.parentToDoc(s.index, target, timeline.start).inverse() ?: continue
            val bounds = Hit.bounds(s.scene(timeline.start), target.layer)
            val centerX = bounds?.centerX ?: 0.0
            val centerY = bounds?.centerY ?: 0.0
            val pathSamples = ArrayList<Pair<Double, Double>>()
            if (pathMatrix != null) {
                val segments = PathOps.segmentCount(bezier)
                for (seg in 0 until segments) {
                    val next = (seg + 1) % bezier.count
                    val x0 = bezier.v[2 * seg]; val y0 = bezier.v[2 * seg + 1]
                    val x1 = x0 + bezier.outT[2 * seg]; val y1 = y0 + bezier.outT[2 * seg + 1]
                    val x3 = bezier.v[2 * next]; val y3 = bezier.v[2 * next + 1]
                    val x2 = x3 + bezier.inT[2 * next]; val y2 = y3 + bezier.inT[2 * next + 1]
                    for (step in 0..10) {
                        if (seg > 0 && step == 0) continue
                        val t = step / 10.0; val u = 1.0 - t
                        val x = u*u*u*x0 + 3*u*u*t*x1 + 3*u*t*t*x2 + t*t*t*x3
                        val y = u*u*u*y0 + 3*u*u*t*y1 + 3*u*t*t*y2 + t*t*t*y3
                        pathSamples += pathMatrix.mapX(x, y) to pathMatrix.mapY(x, y)
                    }
                }
            }
            if (pathSamples.size < 2) { notes += EffectNote.NO_TARGET; continue }
            val offsetSign = when (p.motionPathPlacement) {
                MotionPathPlacement.ALONG -> 0.0
                MotionPathPlacement.ON -> 1.0
                MotionPathPlacement.UNDER -> -1.0
            }
            val offset = p.pathOffset.coerceIn(0.0, 10000.0) * offsetSign
            // Keep at most one position keyframe per timeline frame. Dense paths (notably a
            // 10-vertex star sampled at 10 steps per segment) otherwise produce sub-frame keys;
            // write() coalesces keys closer than half a frame and can collapse the whole motion.
            val motionSamples = resampleByArcLength(pathSamples, timeline.period.toInt().coerceAtLeast(2) + 1)
            val offsetSamples = motionSamples.mapIndexed { i, point ->
                if (offset == 0.0) point else {
                    val before = motionSamples[(i - 1).coerceAtLeast(0)]
                    val after = motionSamples[(i + 1).coerceAtMost(motionSamples.lastIndex)]
                    val dx = after.first - before.first
                    val dy = after.second - before.second
                    val length = kotlin.math.hypot(dx, dy)
                    if (length <= 1e-9) point else (point.first + dy / length * offset) to (point.second - dx / length * offset)
                }
            }
            val pivotX = parentInverse.mapX(centerX, centerY)
            val pivotY = parentInverse.mapY(centerX, centerY)
            val local = offsetSamples.map { (x, y) -> parentInverse.mapX(x, y) to parentInverse.mapY(x, y) }
            val motion = local.mapIndexed { i, point ->
                val before = local[(i - 1).coerceAtLeast(0)]
                val after = local[(i + 1).coerceAtMost(local.lastIndex)]
                Triple(point.first - pivotX, point.second - pivotY, Math.toDegrees(kotlin.math.atan2(after.second - before.second, after.first - before.first)))
            }
            val wrapped = wrapWithNull(s, target.layer, EffectKind.MOVE_ALONG_PATH, p, timeline, notes, motion) ?: continue
            applied++
            finished += wrapped
        }
        return EffectResult(finished.map { LayerTarget(it) }, notes, applied)
    }

    /** Resample a polyline at uniform arc-length intervals so its keyframes fit the available frames. */
    private fun resampleByArcLength(points: List<Pair<Double, Double>>, maxSamples: Int): List<Pair<Double, Double>> {
        val count = maxSamples.coerceAtLeast(2)
        if (points.size <= count) return points
        val distances = DoubleArray(points.size)
        for (i in 1 until points.size) {
            val dx = points[i].first - points[i - 1].first
            val dy = points[i].second - points[i - 1].second
            distances[i] = distances[i - 1] + kotlin.math.hypot(dx, dy)
        }
        val total = distances.last()
        if (total <= 1e-9) return listOf(points.first(), points.last())

        var segment = 0
        return List(count) { sample ->
            val target = total * sample / (count - 1).toDouble()
            while (segment < points.lastIndex - 1 && distances[segment + 1] < target) segment++
            val from = points[segment]
            val to = points[segment + 1]
            val span = distances[segment + 1] - distances[segment]
            val t = if (span <= 1e-9) 0.0 else ((target - distances[segment]) / span).coerceIn(0.0, 1.0)
            (from.first + (to.first - from.first) * t) to (from.second + (to.second - from.second) * t)
        }
    }

    /** First frame, one-cycle length and cycle count after fitting into the timeline. */
    private class Timeline(val start: Double, val period: Double, val cycles: Int, val end: Double)
    private fun targetParamsBlendEnabled(p: EffectParams) = p.effectBlendMode in 0..15

    private fun timelineFor(ip: Double, op: Double, p: EffectParams, kind: EffectKind, notes: MutableSet<EffectNote>): Timeline? {
        val last = op - 1
        val start = Math.rint(p.startFrame).coerceIn(ip, last)
        var period = max(2.0, Math.rint(p.durationFrames))
        val looping = kind.periodic && p.loop
        if (!looping && start + period > last) { period = Math.rint(last - start); notes += EffectNote.SHORTENED_TO_TIMELINE }
        if (period < 2.0) return null
        val available = last - start
        val cycles = if (looping) kotlin.math.ceil(available / period).toInt().coerceAtLeast(1) else 1
        return Timeline(start, period, cycles, if (looping) last else start + period)
    }

    // ---- transform effects: an identity-at-rest Null parent --------------------------------------------------

    private fun wrapWithNull(s: EditorSession, ref: LayerRef, kind: EffectKind, p: EffectParams, tl: Timeline, notes: MutableSet<EffectNote>, pathMotion: List<Triple<Double, Double, Double>>? = null, effectSettings: JsonObj? = null): LayerRef? {
        val idx = s.index
        val arr = idx.layerArray(ref.scope) ?: return null
        val frame = tl.start
        // pivot: the visual centre of the layer, expressed in the space the new null will live in (its parent's)
        val box = Hit.bounds(s.scene(frame), ref)
        val parentToDoc = Spaces.parentToDoc(idx, LayerTarget(ref), frame)
        val inv = parentToDoc.inverse() ?: return null
        val cxDoc: Double; val cyDoc: Double
        if (box != null) { cxDoc = box.centerX; cyDoc = box.centerY } else { cxDoc = parentToDoc.e; cyDoc = parentToDoc.f }
        val px = inv.mapX(cxDoc, cyDoc); val py = inv.mapY(cxDoc, cyDoc)

        val oldParent = ParentOps.parentOf(idx, ref)
        val nullLayer = Creator.nullLayer(s.doc, arr, FX_PREFIX + kind.title)
        val settings = effectSettings ?: obj()
        settings["preset"] = str(EffectPresets.toJson(listOf(EffectPreset(kind.title, kind, p))))
        nullLayer["tgsFxSettings"] = settings
        nullLayer.obj("ks")!!.also { it["p"] = staticProp(px, py, 0.0); it["a"] = staticProp(px, py, 0.0) }
        arr.items.add(ref.index, nullLayer)
        val nullRef = LayerRef(ref.scope, ref.index)
        val layerRef = LayerRef(ref.scope, ref.index + 1)
        oldParent?.let { op -> ParentOps.setParent(idx, listOf(nullRef), LayerRef(op.scope, if (op.index >= ref.index) op.index + 1 else op.index), frame, keepPosition = false) }
        ParentOps.setParent(idx, listOf(layerRef), nullRef, frame, keepPosition = true)

        val ks = nullLayer.obj("ks")!!
        val str = p.strength / 100.0
        when (kind) {
            EffectKind.ZOOM_IN -> scaleKeys(ks, listOf(Key(tl.start, scale(100 - 80 * min(str, 1.2)), easeOut), Key(tl.end, scale(100.0))))
            EffectKind.ZOOM_OUT -> scaleKeys(ks, listOf(Key(tl.start, scale(100.0), easeIn), Key(tl.end, scale(max(5.0, 100 - 80 * min(str, 1.2))))))
            EffectKind.SCALE -> scaleKeys(ks, listOf(Key(tl.start, scale(100.0), easeInOut), Key(tl.end, scale(max(5.0, 100 + 50 * str)))))
            EffectKind.PULSE -> scaleKeys(ks, cycles(tl) { t0, d -> listOf(Key(t0, scale(100.0)), Key(t0 + d / 2, scale(100 + 15 * str)), Key(t0 + d, scale(100.0))) })
            EffectKind.BREATHE -> scaleKeys(ks, cycles(tl) { t0, d ->
                listOf(Key(t0, scale(100.0)), Key(t0 + d * 0.5, scale(100 + 10 * str)), Key(t0 + d, scale(100.0)))
            })
            EffectKind.JELLY -> scaleKeys(ks, cycles(tl) { t0, d ->
                listOf(
                    Key(t0, scaleXY(100.0, 100.0)),
                    Key(t0 + d * 0.25, scaleXY(100 + 22 * str, 100 - 12 * str), easeOut),
                    Key(t0 + d * 0.5, scaleXY(100 - 8 * str, 100 + 8 * str), easeInOut),
                    Key(t0 + d * 0.75, scaleXY(100 + 5 * str, 100 - 5 * str), easeOut),
                    Key(t0 + d, scaleXY(100.0, 100.0)),
                )
            })
            EffectKind.WIGGLE, EffectKind.SWING -> rotationKeys(ks, cycles(tl) { t0, d ->
                val amplitude = (if (kind == EffectKind.WIGGLE) 11.0 else 20.0) * str
                val sign = if (kind == EffectKind.WIGGLE || p.direction == 0) 1.0 else -1.0
                listOf(
                    Key(t0, doubleArrayOf(0.0)),
                    Key(t0 + d * 0.25, doubleArrayOf(sign * amplitude), easeOut),
                    Key(t0 + d * 0.5, doubleArrayOf(0.0), easeInOut),
                    Key(t0 + d * 0.75, doubleArrayOf(-sign * amplitude * 0.7), easeOut),
                    Key(t0 + d, doubleArrayOf(0.0)),
                )
            })
            EffectKind.HEARTBEAT -> scaleKeys(ks, cycles(tl) { t0, d ->
                listOf(
                    Key(t0, scale(100.0)),
                    Key(t0 + d * 0.16, scale(116.0 + 8.0 * (str - 1.0)), easeOut),
                    Key(t0 + d * 0.30, scale(100.0), easeIn),
                    Key(t0 + d * 0.48, scale(110.0 + 6.0 * (str - 1.0)), easeOut),
                    Key(t0 + d, scale(100.0)),
                )
            })
            EffectKind.WOBBLE -> {
                rotationKeys(ks, cycles(tl) { t0, d ->
                    val a = 7.0 * str
                    listOf(Key(t0, doubleArrayOf(0.0)), Key(t0 + d * 0.25, doubleArrayOf(a)), Key(t0 + d * 0.5, doubleArrayOf(0.0)), Key(t0 + d * 0.75, doubleArrayOf(-a)), Key(t0 + d, doubleArrayOf(0.0)))
                })
                scaleKeys(ks, cycles(tl) { t0, d ->
                    val a = 4.0 * str
                    listOf(Key(t0, scaleXY(100.0, 100.0)), Key(t0 + d * 0.25, scaleXY(100.0 + a, 100.0 - a)), Key(t0 + d * 0.5, scaleXY(100.0, 100.0)), Key(t0 + d * 0.75, scaleXY(100.0 - a, 100.0 + a)), Key(t0 + d, scaleXY(100.0, 100.0)))
                })
            }
            EffectKind.TADA -> {
                val d = tl.period; val t0 = tl.start
                scaleKeys(ks, listOf(Key(t0, scale(100.0)), Key(t0 + d * 0.3, scale(100.0 + 10.0 * str), easeOut), Key(t0 + d * 0.6, scale(100.0))))
                rotationKeys(ks, listOf(Key(t0, doubleArrayOf(0.0)), Key(t0 + d * 0.15, doubleArrayOf(7.0 * str)), Key(t0 + d * 0.3, doubleArrayOf(-7.0 * str)), Key(t0 + d * 0.45, doubleArrayOf(5.0 * str)), Key(t0 + d * 0.6, doubleArrayOf(0.0))))
            }
            EffectKind.HOP -> {
                positionKeys(ks, px, py, cycles(tl) { t0, d -> listOf(Key(t0, off(0.0, 0.0)), Key(t0 + d * 0.25, off(0.0, -36.0 * str), easeOut), Key(t0 + d * 0.5, off(0.0, 0.0), easeIn), Key(t0 + d * 0.75, off(0.0, -18.0 * str), easeOut), Key(t0 + d, off(0.0, 0.0))) })
                scaleKeys(ks, cycles(tl) { t0, d -> listOf(Key(t0, scaleXY(107.0, 90.0)), Key(t0 + d * 0.25, scaleXY(94.0, 108.0)), Key(t0 + d * 0.5, scaleXY(107.0, 90.0)), Key(t0 + d * 0.75, scaleXY(94.0, 108.0)), Key(t0 + d, scaleXY(100.0, 100.0))) })
                rotationKeys(ks, cycles(tl) { t0, d -> listOf(Key(t0, doubleArrayOf(0.0)), Key(t0 + d * 0.25, doubleArrayOf(5.0 * str)), Key(t0 + d * 0.5, doubleArrayOf(0.0)), Key(t0 + d * 0.75, doubleArrayOf(-5.0 * str)), Key(t0 + d, doubleArrayOf(0.0))) })
            }
            EffectKind.ORBIT -> positionKeys(ks, px, py, cycles(tl) { t0, d ->
                val r = 22.0 * str
                listOf(Key(t0, off(0.0, 0.0)), Key(t0 + d * 0.25, off(r, 0.0)), Key(t0 + d * 0.5, off(0.0, r)), Key(t0 + d * 0.75, off(-r, 0.0)), Key(t0 + d, off(0.0, 0.0)))
            })
            EffectKind.FLIP -> scaleKeys(ks, cycles(tl) { t0, d ->
                listOf(Key(t0, scaleXY(100.0, 100.0)), Key(t0 + d * 0.25, scaleXY(3.0, 104.0)), Key(t0 + d * 0.5, scaleXY(100.0, 100.0)), Key(t0 + d * 0.75, scaleXY(3.0, 104.0)), Key(t0 + d, scaleXY(100.0, 100.0)))
            })
            EffectKind.MOVE_ALONG_PATH -> {
                val motion = pathMotion.orEmpty()
                if (motion.size >= 2) {
                    val frames = cycleWindows(tl).flatMapIndexed { cycle, (t0, duration) ->
                        motion.mapIndexed { i, point ->
                            Key(t0 + duration * i / (motion.size - 1), off(point.first, point.second), Easing.LINEAR)
                        }.let { if (cycle == 0) it else it.drop(1) }
                    }
                    positionKeys(ks, px, py, frames)
                    if (p.direction == 1) {
                        val rotations = cycleWindows(tl).flatMapIndexed { cycle, (t0, duration) ->
                            motion.mapIndexed { i, point ->
                                Key(t0 + duration * i / (motion.size - 1), doubleArrayOf(point.third), Easing.LINEAR)
                            }.let { if (cycle == 0) it else it.drop(1) }
                        }
                        rotationKeys(ks, rotations)
                    }
                }
            }
            EffectKind.ROTATE -> {
                val sign = if (p.direction == 0) -1.0 else 1.0
                val sweep = p.rotationDegrees.coerceIn(0.0, 360.0)
                val keys = ArrayList<Key>()
                cycleWindows(tl).forEachIndexed { k, (t0, duration) ->
                    if (k == 0) keys += Key(t0, doubleArrayOf(0.0), Easing.LINEAR)
                    keys += Key(t0 + duration, doubleArrayOf(sign * sweep * (k + duration / tl.period)), Easing.LINEAR)
                }
                rotationKeys(ks, keys)
            }
            EffectKind.SHAKE -> positionKeys(ks, px, py, shake(tl, str, s.doc.frameRate, kind.id.hashCode() + tl.start.toInt()))
            EffectKind.BOUNCE -> {
                val h = 120.0 * str; val d = tl.period; val t0 = tl.start
                positionKeys(ks, px, py, listOf(
                    Key(t0, off(0.0, -h), easeIn), Key(t0 + 0.4 * d, off(0.0, 0.0), easeOut), Key(t0 + 0.65 * d, off(0.0, -0.35 * h), easeIn),
                    Key(t0 + 0.8 * d, off(0.0, 0.0), easeOut), Key(t0 + 0.9 * d, off(0.0, -0.12 * h), easeIn), Key(t0 + d, off(0.0, 0.0))))
            }
            EffectKind.FLOAT -> positionKeys(ks, px, py, cycles(tl) { t0, d ->
                listOf(Key(t0, off(0.0, 0.0)), Key(t0 + d * 0.25, off(0.0, -10 * str)), Key(t0 + d * 0.5, off(0.0, 0.0)), Key(t0 + d * 0.75, off(0.0, 10 * str)), Key(t0 + d, off(0.0, 0.0))) })
            EffectKind.SLIDE_IN, EffectKind.SLIDE_OUT -> {
                val dist = 200.0 * str
                val (dx, dy) = when (p.direction) { 0 -> -dist to 0.0; 1 -> dist to 0.0; 2 -> 0.0 to -dist; else -> 0.0 to dist }
                positionKeys(ks, px, py, if (kind == EffectKind.SLIDE_IN) listOf(Key(tl.start, off(dx, dy), easeOut), Key(tl.end, off(0.0, 0.0)))
                    else listOf(Key(tl.start, off(0.0, 0.0), easeIn), Key(tl.end, off(dx, dy))))
            }
            else -> Unit
        }
        return layerRef
    }

    private fun scale(v: Double) = doubleArrayOf(v, v, 100.0)
    private fun scaleXY(x: Double, y: Double) = doubleArrayOf(x, y, 100.0)
    private fun off(dx: Double, dy: Double) = doubleArrayOf(dx, dy)

    private fun cycleWindows(tl: Timeline): List<Pair<Double, Double>> =
        (0 until tl.cycles).mapNotNull { k ->
            val start = tl.start + tl.period * k
            val duration = (tl.end - start).coerceAtMost(tl.period)
            if (duration < 1.0) null else start to duration
        }

    private fun cycles(tl: Timeline, one: (Double, Double) -> List<Key>): List<Key> {
        val keys = ArrayList<Key>()
        for ((k, window) in cycleWindows(tl).withIndex()) {
            val (start, duration) = window
            val c = one(start, duration)
            keys += if (k == 0) c else c.drop(1)
        }
        return keys
    }

    /** Alternating jolts that fade out, back to rest at the end. Deterministic so a re-applied preset looks the same. */
    private fun shake(tl: Timeline, str: Double, fps: Double, seed: Int): List<Key> {
        val rnd = java.util.Random(seed.toLong())
        val step = max(2.0, Math.rint(fps / 15.0))
        val keys = ArrayList<Key>()
        for ((t0, duration) in cycleWindows(tl)) {
            keys += Key(t0, off(0.0, 0.0), Easing.LINEAR)
            var t = t0 + step; var i = 1
            while (t < t0 + duration - 0.5) {
                val decay = 1.0 - (t - t0) / duration
                val amp = 14.0 * str * decay
                val sign = if (i % 2 == 0) 1.0 else -1.0
                keys += Key(t, off(sign * amp * (0.6 + 0.4 * rnd.nextDouble()), (rnd.nextDouble() - 0.5) * amp * 0.8), Easing.LINEAR)
                t += step; i++
            }
        }
        keys += Key(tl.end, off(0.0, 0.0))
        return keys
    }

    private fun write(prop: JsonObj, keys: List<Key>, vec: (Key) -> DoubleArray) {
        val sorted = keys.sortedBy { it.frame }.fold(ArrayList<Key>()) { acc, k -> if (acc.isNotEmpty() && Math.abs(acc.last().frame - k.frame) < 0.5) acc[acc.size - 1] = k else acc += k; acc }
        val list = sorted.map { k -> obj("t" to jn(k.frame), "s" to jarr(vec(k))) }
        prop["k"] = JsonArr(list.toMutableList<JsonValue>()); prop.putInt("a", 1)
        val kfs = PropWrite.keyframesOf(prop)!!
        PropWrite.normalize(kfs)
        sorted.forEachIndexed { i, k -> if (i < sorted.size - 1) KeyframeOps.setEasing(prop, i, k.ease) }
    }

    private fun scaleKeys(ks: JsonObj, keys: List<Key>) = write(ks.obj("s")!!, keys) { it.v }
    private fun rotationKeys(ks: JsonObj, keys: List<Key>) = write(ks.obj("r")!!, keys) { it.v }
    private fun positionKeys(ks: JsonObj, px: Double, py: Double, keys: List<Key>) = write(ks.obj("p")!!, keys) { doubleArrayOf(px + it.v[0], py + it.v[1], 0.0) }

    // ---- opacity effects: composed with the layer's existing opacity ------------------------------------------

    private fun opacity(s: EditorSession, ref: LayerRef, kind: EffectKind, p: EffectParams, tl: Timeline) {
        val layer = s.index.layerRaw(ref) ?: return
        val ks = layer.obj("ks") ?: Creator.defaultKs().also { layer["ks"] = it }
        val o = ks.obj("o") ?: staticProp(100.0).also { ks["o"] = it }
        val str = (p.strength / 100.0).coerceIn(0.0, 3.0)
        if (kind == EffectKind.ZOOM_POP) {
            val d = tl.period; val t0 = tl.start
            scaleKeys(ks, listOf(
                Key(t0, scale(max(5.0, 35.0 - 10.0 * (str - 1.0))), easeOut),
                Key(t0 + d * 0.28, scale(100.0 + 8.0 * str), easeOut),
                Key(t0 + d * 0.55, scale(100.0)),
                Key(tl.end, scale(100.0)),
            ))
            composeOpacity(o, listOf(t0 to 0.0, (t0 + d * 0.18) to 1.0, tl.end to 1.0), easeOut)
            return
        }
        val dip = (0.7 * str).coerceIn(0.0, 1.0)
        val f: List<Pair<Double, Double>> = when (kind) {
            EffectKind.FADE_IN -> listOf(tl.start to 0.0, tl.end to 1.0)
            EffectKind.FADE_OUT -> listOf(tl.start to 1.0, tl.end to 0.0)
            else -> cycleWindows(tl).flatMap { (t0, duration) -> listOf(t0 to 1.0, (t0 + duration / 2) to (1 - dip), (t0 + duration) to 1.0) }.distinctBy { it.first }
        }
        composeOpacity(o, f, if (kind == EffectKind.FADE_IN) easeOut else if (kind == EffectKind.FADE_OUT) easeIn else easeInOut)
    }

    /** Sets opacity(t) = existing(t) × factor(t), where factor interpolates [factorKeys] with [ease] and is flat outside them. */
    internal fun composeOpacity(o: JsonObj, factorKeys: List<Pair<Double, Double>>, ease: Easing) {
        val first = factorKeys.first().first; val last = factorKeys.last().first
        fun factor(t: Double): Double {
            if (t <= first) return factorKeys.first().second
            if (t >= last) return factorKeys.last().second
            for (i in 0 until factorKeys.size - 1) {
                val (t0, v0) = factorKeys[i]; val (t1, v1) = factorKeys[i + 1]
                if (t <= t1) return v0 + (v1 - v0) * Easer.y((t - t0) / (t1 - t0), ease)
            }
            return factorKeys.last().second
        }
        val oldTimes = KeyframeOps.times(o)
        val stride = max(2.0, Math.rint((last - first) / 12.0))
        val times = sortedSetOf<Double>()
        times += oldTimes; factorKeys.forEach { times += it.first }
        var t = first; while (t < last) { times += t; t += stride }
        times += last
        if (oldTimes.isEmpty()) times += first
        val base = o.deepCopy() as JsonObj                                         // evaluate the original curve while writing the new one
        val keys = times.map { tt -> Key(tt, doubleArrayOf((PropEval.number(base, tt, 100.0) * factor(tt)).coerceIn(0.0, 100.0)), Easing.LINEAR) }
        write(o, keys) { it.v }
    }

    // ---- trim and glow ------------------------------------------------------------------------------------------

    private fun trim(s: EditorSession, ref: LayerRef, kind: EffectKind, p: EffectParams, tl: Timeline, notes: MutableSet<EffectNote>): Boolean {
        val layer = s.index.layer(ref) ?: return false
        if (layer.type != LayerType.SHAPE) { notes += EffectNote.NOT_A_SHAPE_LAYER; return false }
        if (kind != EffectKind.SHAPE_DRAW && Targets.styleItems(s.index, LayerTarget(ref)).none { ShapeKind.fromCode(it.string("ty")) == ShapeKind.STROKE }) notes += EffectNote.NO_STROKE
        val lf = Spaces.localFrame(s.index, ref.scope, tl.start)
        var ok = false
        for (g in TrimOps.groupsOfLayer(layer.raw)) {
            val trim = TrimOps.ensure(g) ?: continue
            TrimOps.animate(trim, if (kind == EffectKind.DRAW_OFF) TrimAnim.DRAW_OFF else TrimAnim.DRAW_ON, lf, tl.period)
            if (kind == EffectKind.SHAPE_DRAW) {
                val edge = p.direction.coerceIn(0, 3)
                val offset = when (edge) { 0 -> 0.0; 1 -> 180.0; 2 -> 270.0; else -> 90.0 }
                trim["o"] = staticProp(offset)
                trim.putString("nm", "Shape Draw - " + listOf("Left", "Right", "Top", "Bottom")[edge])
            }
            ok = true
        }
        return ok
    }

    /** Glow = translucent, thicker, stroked copies nested under one effect controller. Follows the layer because it copies its transform. */
    private fun glow(s: EditorSession, ref: LayerRef, p: EffectParams, tl: Timeline, notes: MutableSet<EffectNote>): Boolean {
        val layer = s.index.layer(ref) ?: return false
        if (layer.type != LayerType.SHAPE) { notes += EffectNote.NOT_A_SHAPE_LAYER; return false }
        notes += EffectNote.GLOW_ADDS_LAYERS
        val arr = s.index.layerArray(ref.scope) ?: return false
        val str = (p.strength / 100.0).coerceIn(0.1, 3.0)
        val color = StyleOps.fillColor(s.index, LayerTarget(ref), s.frame) ?: StyleOps.strokeColor(s.index, LayerTarget(ref), s.frame) ?: Rgba(1.0, 1.0, 1.0, 1.0)
        val src = layer.raw
        val oldParent = src.int("parent")
        // A single identity controller owns the original artwork and both generated halo copies.
        // The Layers panel can therefore present Glow as one effect group instead of three peers.
        val controller = Creator.nullLayer(s.doc, arr, "${FX_PREFIX}Glow Controller")
        controller["tgsFxSettings"] = obj("preset" to str(EffectPresets.toJson(listOf(EffectPreset(EffectKind.GLOW.title, EffectKind.GLOW, p)))))
        val controllerId = controller.int("ind") ?: return false
        if (oldParent != null) controller.putInt("parent", oldParent)
        arr.items.add(ref.index + 1, controller)
        val controllerRef = LayerRef(ref.scope, ref.index + 1)
        if (ParentOps.setParent(s.index, listOf(ref), controllerRef, tl.start, keepPosition = true).linked != 1) {
            arr.items.removeAt(ref.index + 1)
            return false
        }
        // the tighter halo sits right under the shape, the wide faint one below it
        val copies = listOf(Triple(12.0 * str, 26.0, "Inner"), Triple(26.0 * str, 12.0, "Outer"))
        var at = ref.index + 2
        for ((width, opacityPct, label) in copies) {
            val g = src.deepCopy() as JsonObj
            g.putInt("ind", Creator.nextIndex(arr)); g.remove("td"); g.remove("tt")
            g.putInt("parent", controllerId)
            g.putString("nm", "${FX_PREFIX}Glow $label")
            if (p.effectBlendMode in 0..15) g.putInt("bm", p.effectBlendMode)
            for (group in TrimOps.groupsOfLayer(g)) {
                val items = group.arr("it") ?: continue
                items.items.removeAll { it is JsonObj && it.string("ty") == "st" }
                val stroke = Creator.stroke(color, width).also { StyleOps.setOpacity(it, 0.0, opacityPct) }
                val trAt = items.items.indexOfFirst { it is JsonObj && it.string("ty") == "tr" }
                items.items.add(if (trAt >= 0) trAt else items.items.size, stroke)
            }
            arr.items.add(at, g)
            at++
        }
        if (p.loop) {
            for (k in 0 until copies.size) {
                val raw = arr.items[ref.index + 2 + k] as JsonObj
                val ks = raw.obj("ks") ?: continue
                val o = ks.obj("o") ?: staticProp(100.0).also { ks["o"] = it }
                composeOpacity(o, cycleWindows(tl).flatMap { (t0, duration) -> listOf(t0 to 1.0, (t0 + duration / 2) to 0.4, (t0 + duration) to 1.0) }.distinctBy { it.first }, easeInOut)
            }
        }
        return true
    }


    /**
     * Hybrid Fake 3D is authored as ordinary Lottie layers: a short stack of offset copies,
     * each driven by an identity-at-rest Null. It therefore works for shape, solid, image,
     * precomp and text layer payloads without introducing forbidden TGS layer effects.
     */
    private fun fake3d(s: EditorSession, ref: LayerRef, p: EffectParams, tl: Timeline, notes: MutableSet<EffectNote>, kind: EffectKind): Int {
        val source = s.index.layer(ref) ?: return 0
        if (source.type == LayerType.NULL || source.type == LayerType.AUDIO ||
            source.raw.int("td") == 1 || source.raw.int("tt") != null) return 0
        val arr = s.index.layerArray(ref.scope) ?: return 0
        val parentToDoc = Spaces.parentToDoc(s.index, LayerTarget(ref), tl.start)
        val inverse = parentToDoc.inverse() ?: return 0
        val bounds = Hit.bounds(s.scene(tl.start), ref)
        val cxDoc = bounds?.centerX ?: parentToDoc.e
        val cyDoc = bounds?.centerY ?: parentToDoc.f
        val px = inverse.mapX(cxDoc, cyDoc)
        val py = inverse.mapY(cxDoc, cyDoc)
        val oldParent = source.raw.int("parent")
        val depth = (p.depth.coerceIn(1.0, 100.0) * p.fake3dScaleZ.coerceIn(10.0, 250.0) / 100.0).coerceIn(1.0, 180.0)
        val steps = p.depthLayers.toInt().coerceIn(2, 8)
        val perspective = p.perspective.coerceIn(0.0, 25.0)
        val lightX = p.fake3dLightSourceX.coerceIn(-500.0, 500.0)
        val lightY = p.fake3dLightSourceY.coerceIn(-500.0, 500.0)
        val lightZ = p.fake3dLightSourceZ.coerceIn(-500.0, 500.0)
        val angle = if (kotlin.math.hypot(lightX, lightY) < 0.001) Math.toRadians((p.lightAngle + 180.0) % 360.0) else kotlin.math.atan2(lightY, lightX)
        val lightDistance = kotlin.math.sqrt(lightX * lightX + lightY * lightY + lightZ * lightZ).coerceAtLeast(1.0)
        val lightFalloff = (250.0 / lightDistance).coerceIn(0.25, 2.0)
        val dx = kotlin.math.cos(angle) * depth
        val dy = kotlin.math.sin(angle) * depth
        val rx = Math.toRadians(p.fake3dRotationX.coerceIn(0.0, 360.0))
        val ry = Math.toRadians(p.fake3dRotationY.coerceIn(0.0, 360.0))
        val rz = p.fake3dRotationZ.coerceIn(0.0, 360.0)
        val projectedScaleX = kotlin.math.cos(ry) * 100.0
        val projectedScaleY = kotlin.math.cos(rx) * 100.0

        // A shared identity-at-rest controller rotates the original layer and every extrusion copy together.
        // X/Y are projected to signed 2D scale (Telegram-safe); Z uses native Lottie rotation.
        val controller = Creator.nullLayer(s.doc, arr, "${FX_PREFIX}Fake 3D Controller")
        controller["tgsFxSettings"] = obj("preset" to str(EffectPresets.toJson(listOf(EffectPreset(kind.title, kind, p)))))
        val controllerId = controller.int("ind") ?: return 0
        if (oldParent != null) controller.putInt("parent", oldParent)
        val controllerKs = controller.obj("ks") ?: return 0
        controllerKs["a"] = staticProp(px, py, 0.0)
        controllerKs["p"] = staticProp(px + p.fake3dPositionX.coerceIn(-1000.0, 1000.0), py + p.fake3dPositionY.coerceIn(-1000.0, 1000.0), 0.0)
        val cameraDepthScale = (1000.0 / (1000.0 + p.fake3dPositionZ.coerceIn(-500.0, 1000.0))).coerceIn(0.5, 2.0)
        controllerKs["s"] = staticProp(p.fake3dScaleX.coerceIn(10.0, 300.0), p.fake3dScaleY.coerceIn(10.0, 300.0), 100.0)
        arr.items.add(ref.index + 1, controller)
        val controllerRef = LayerRef(ref.scope, ref.index + 1)
        val parenting = ParentOps.setParent(s.index, listOf(ref), controllerRef, tl.start, keepPosition = false)
        if (parenting.linked != 1) {
            arr.items.removeAt(ref.index + 1)
            return 0
        }
        if (p.rasterExtrudeMode == RasterExtrudeMode.TRANSITION_IN_SPIN ||
            p.rasterExtrudeMode == RasterExtrudeMode.TRANSITION_IN_TUMBLE ||
            p.rasterExtrudeMode == RasterExtrudeMode.PRINTER_3D) {
            val sourceKs = source.raw.obj("ks") ?: Creator.defaultKs().also { source.raw["ks"] = it }
            val originalOpacity = sourceKs.obj("o")?.deepCopy()
            val metadata = obj(
                "sourceId" to int(source.raw.int("ind") ?: return 0),
                "hadOpacity" to ir.sina.tgsstudio.document.json.JsonBool(originalOpacity != null),
                "preset" to str(EffectPresets.toJson(listOf(EffectPreset(kind.title, kind, p)))),
            )
            originalOpacity?.let { metadata["originalOpacity"] = it }
            controller["tgsFxMeta"] = metadata
            val sourceOpacity = sourceKs.obj("o") ?: staticProp(100.0).also { sourceKs["o"] = it }
            val revealAt = if (p.rasterExtrudeMode == RasterExtrudeMode.PRINTER_3D) 0.86 else 0.0
            composeOpacity(sourceOpacity, listOf(tl.start to 0.0, (tl.start + tl.period * revealAt) to 0.0, tl.end to 1.0), easeOut)
        }
        var insertAt = ref.index + 2
        var inserted = 1

        val sampleProgress = when (p.rasterExtrudeMode) {
            RasterExtrudeMode.STANDARD -> if (p.fake3dJelly || p.fake3dTada) listOf(0.0, 0.22, 0.48, 0.72, 1.0) else listOf(0.0, 1.0)
            RasterExtrudeMode.GENTLE_PERSPECTIVE -> listOf(0.0, 0.25, 0.5, 0.75, 1.0)
            RasterExtrudeMode.PRINTER_3D -> listOf(0.0, 0.2, 0.4, 0.6, 0.8, 1.0)
            RasterExtrudeMode.SPIN_360, RasterExtrudeMode.TRANSITION_IN_SPIN, RasterExtrudeMode.TRANSITION_IN_TUMBLE -> (0..12).map { it / 12.0 }
        }
        val jellyWave = listOf(0.0, 1.0, -0.65, 0.28, 0.0)
        val tadaWave = listOf(0.0, 1.0, -0.72, 0.38, 0.0)
        fun waveAt(progress: Double, values: List<Double>): Double {
            val position = progress.coerceIn(0.0, 1.0) * (values.size - 1)
            val lower = kotlin.math.floor(position).toInt().coerceIn(0, values.lastIndex)
            val upper = (lower + 1).coerceAtMost(values.lastIndex)
            val fraction = position - lower
            return values[lower] + (values[upper] - values[lower]) * fraction
        }
        val scaleFrames = sampleProgress.mapIndexed { i, progress ->
            val modeAngle = when (p.rasterExtrudeMode) {
                RasterExtrudeMode.GENTLE_PERSPECTIVE -> Math.toRadians(12.0 * progress)
                RasterExtrudeMode.SPIN_360 -> Math.toRadians(360.0 * progress)
                RasterExtrudeMode.TRANSITION_IN_SPIN -> Math.toRadians(360.0 * (1.0 - progress))
                else -> ry * progress
            }
            // A tumble is an X-axis rotation from inverted (180°) to front-facing (0°).
            val tumbleX = if (p.rasterExtrudeMode == RasterExtrudeMode.TRANSITION_IN_TUMBLE) Math.PI * (1.0 - progress) else rx * progress
            val spinMode = p.rasterExtrudeMode == RasterExtrudeMode.SPIN_360 || p.rasterExtrudeMode == RasterExtrudeMode.TRANSITION_IN_SPIN
            val tumbleMode = p.rasterExtrudeMode == RasterExtrudeMode.TRANSITION_IN_TUMBLE
            fun visibleProjectedScale(value: Double): Double {
                val sign = if (value < 0.0) -1.0 else 1.0
                return sign * max(8.0, abs(value))
            }
            val rawX = when {
                p.rasterExtrudeMode == RasterExtrudeMode.STANDARD || p.rasterExtrudeMode == RasterExtrudeMode.PRINTER_3D -> 100.0 + (projectedScaleX - 100.0) * progress
                spinMode || p.rasterExtrudeMode == RasterExtrudeMode.GENTLE_PERSPECTIVE -> kotlin.math.cos(modeAngle) * 100.0
                else -> 100.0
            }
            val rawY = when {
                p.rasterExtrudeMode == RasterExtrudeMode.STANDARD || p.rasterExtrudeMode == RasterExtrudeMode.PRINTER_3D -> 100.0 + (projectedScaleY - 100.0) * progress
                tumbleMode -> kotlin.math.cos(tumbleX) * 100.0
                else -> 100.0
            }
            val baseX = (if (spinMode) visibleProjectedScale(rawX) else rawX) *
                p.fake3dScaleX.coerceIn(10.0, 300.0) / 100.0 * cameraDepthScale
            val baseY = (if (tumbleMode) visibleProjectedScale(rawY) else rawY) *
                p.fake3dScaleY.coerceIn(10.0, 300.0) / 100.0 * cameraDepthScale
            val jelly = if (p.fake3dJelly) waveAt(progress, jellyWave) * p.fake3dJellyStrength.coerceIn(0.0, 200.0) / 100.0 else 0.0
            val tada = if (p.fake3dTada) abs(waveAt(progress, tadaWave)) * p.fake3dTadaStrength.coerceIn(0.0, 200.0) / 100.0 * 0.10 else 0.0
            Key(tl.start + tl.period * progress, scaleXY(baseX * (1.0 + jelly * 0.20 + tada), baseY * (1.0 - jelly * 0.14 + tada)), Easing.LINEAR)
        }
        scaleKeys(controllerKs, scaleFrames)
        val rotationFrames = sampleProgress.mapIndexed { i, progress ->
            val tadaKick = if (p.fake3dTada) waveAt(progress, tadaWave) * 9.0 * p.fake3dTadaStrength.coerceIn(0.0, 200.0) / 100.0 else 0.0
            // Spin and tumble are projected around Y/X respectively; rotating Z here would turn them into flat 2D spins.
            val modeRotation = when (p.rasterExtrudeMode) {
                RasterExtrudeMode.SPIN_360, RasterExtrudeMode.TRANSITION_IN_SPIN, RasterExtrudeMode.TRANSITION_IN_TUMBLE -> 0.0
                else -> rz * progress
            }
            Key(tl.start + tl.period * progress, doubleArrayOf(modeRotation + tadaKick), Easing.LINEAR)
        }
        rotationKeys(controllerKs, rotationFrames)

        fun addCopy(label: String, offsetX: Double, offsetY: Double, alpha: Double, scalePercent: Double, revealFraction: Double = 1.0, depthFraction: Double = 0.0) {
            val parent = Creator.nullLayer(s.doc, arr, "${FX_PREFIX}Fake 3D $label")
            val parentId = parent.int("ind") ?: return
            parent.putInt("parent", controllerId)
            val pks = parent.obj("ks") ?: return
            pks["a"] = staticProp(px, py, 0.0)
            pks["p"] = staticProp(px, py, 0.0)
            pks["s"] = staticProp(100.0, 100.0, 100.0)
            arr.items.add(insertAt++, parent)

            val copy = source.raw.deepCopy() as JsonObj
            copy.putInt("ind", Creator.nextIndex(arr))
            copy.putString("nm", "${FX_PREFIX}Fake 3D $label Copy")
            copy.remove("td")
            copy.remove("tt")
            copy.putInt("parent", parentId)
            val materialBlend = when (label) { "Shadow" -> 1; "Bevel Light" -> 2; else -> p.effectBlendMode }
            if (materialBlend in 0..15) copy.putInt("bm", materialBlend)
            if (source.type == LayerType.SHAPE && label in setOf("Shadow", "Bevel Light", "Bevel Shade")) {
                for (group in TrimOps.groupsOfLayer(copy)) {
                    val items = group.arr("it") ?: continue
                    val styleTypes = if (label == "Shadow") setOf("fl", "gf", "st", "gs") else setOf("fl", "gf")
                    items.items.removeAll { it is JsonObj && it.string("ty") in styleTypes }
                    val style = if (label == "Shadow") Creator.fill(p.fake3dShadowColor)
                        else Creator.gradientFill(if (label == "Bevel Light") p.fake3dLightColor else p.fake3dShadowColor, p.fake3dInteriorFade)
                    val trAt = items.items.indexOfFirst { it is JsonObj && it.string("ty") == "tr" }
                    items.items.add(if (trAt >= 0) trAt else items.items.size, style)
                }
            }
            arr.items.add(insertAt++, copy)

            val positionMotion = if (depthFraction > 0.0 && p.rasterExtrudeMode in setOf(RasterExtrudeMode.SPIN_360, RasterExtrudeMode.TRANSITION_IN_SPIN, RasterExtrudeMode.TRANSITION_IN_TUMBLE)) {
                sampleProgress.map { progress ->
                    val theta = when (p.rasterExtrudeMode) {
                        RasterExtrudeMode.SPIN_360 -> Math.PI * 2.0 * progress
                        RasterExtrudeMode.TRANSITION_IN_SPIN -> Math.PI * 2.0 * (1.0 - progress)
                        RasterExtrudeMode.TRANSITION_IN_TUMBLE -> Math.PI * (1.0 - progress)
                        else -> 0.0
                    }
                    val axisProjection = max(0.08, abs(kotlin.math.cos(theta)))
                    // Counter the parent plane's edge-on scale for depth translation only. This
                    // keeps the extrusion thickness visible instead of collapsing all side faces.
                    val projectedX = if (p.rasterExtrudeMode == RasterExtrudeMode.TRANSITION_IN_TUMBLE)
                        offsetX * kotlin.math.cos(theta) / axisProjection
                    else (offsetX * kotlin.math.cos(theta) + depth * depthFraction * kotlin.math.sin(theta)) / axisProjection
                    val projectedY = if (p.rasterExtrudeMode == RasterExtrudeMode.TRANSITION_IN_TUMBLE)
                        (offsetY * kotlin.math.cos(theta) + depth * depthFraction * kotlin.math.sin(theta)) / axisProjection
                    else offsetY * kotlin.math.cos(theta)
                    Key(tl.start + tl.period * progress, off(projectedX, projectedY), Easing.LINEAR)
                }
            } else listOf(
                Key(tl.start, off(0.0, 0.0), easeOut),
                Key(tl.end, off(offsetX, offsetY), easeOut),
            )
            positionKeys(pks, px, py, positionMotion)
            scaleKeys(pks, listOf(
                Key(tl.start, scale(100.0)),
                Key(tl.end, scaleXY(scalePercent * p.fake3dWidth.coerceIn(10.0, 300.0) / 100.0, scalePercent * p.fake3dHeight.coerceIn(10.0, 300.0) / 100.0)),
            ))
            val opacity = pks.obj("o") ?: staticProp(100.0).also { pks["o"] = it }
            val finalAlpha = alpha.coerceIn(0.0, 100.0)
            val opacityKeys = if (p.rasterExtrudeMode == RasterExtrudeMode.PRINTER_3D) {
                val reveal = (revealFraction * 0.82).coerceIn(0.0, 0.82)
                listOf(Key(tl.start, doubleArrayOf(0.0), Easing.LINEAR),
                    Key(tl.start + tl.period * reveal, doubleArrayOf(0.0), Easing.LINEAR),
                    Key(tl.start + tl.period * (reveal + 0.16).coerceAtMost(1.0), doubleArrayOf(finalAlpha), Easing.LINEAR),
                    Key(tl.end, doubleArrayOf(finalAlpha), Easing.LINEAR))
            } else {
                val fadesIn = p.rasterExtrudeMode == RasterExtrudeMode.TRANSITION_IN_SPIN || p.rasterExtrudeMode == RasterExtrudeMode.TRANSITION_IN_TUMBLE
                listOf(Key(tl.start, doubleArrayOf(if (fadesIn) 0.0 else 0.0)), Key(tl.end, doubleArrayOf(finalAlpha)))
            }
            write(opacity, opacityKeys) { it.v }
            inserted += 2
        }

        // Extrusion stack: nearest copies are inserted first so the far end paints behind them.
        for (i in 1..steps) {
            val fraction = i.toDouble() / steps
            addCopy("Depth $i", dx * fraction, dy * fraction,
                62.0 + 14.0 * (1.0 - fraction), 100.0 - perspective * fraction, fraction, depthFraction = fraction)
        }
        // Soft cast shadow and two narrow bevel rims, all represented with normal Lottie layers.
        addCopy("Shadow", dx * 1.22, dy * 1.22, (p.shadow.coerceIn(0.0, 100.0) * lightFalloff).coerceIn(0.0, 100.0), 100.0 - perspective, depthFraction = 1.22)
        val bevel = p.bevel.coerceIn(0.0, 16.0)
        val nx = -kotlin.math.sin(angle) * bevel
        val ny = kotlin.math.cos(angle) * bevel
        addCopy("Bevel Light", -nx, -ny, (p.lightIntensity.coerceIn(0.0, 100.0) * lightFalloff * 0.28).coerceIn(0.0, 100.0), 100.0)
        addCopy("Bevel Shade", nx, ny, (p.lightIntensity.coerceIn(0.0, 100.0) * lightFalloff * 0.16).coerceIn(0.0, 100.0), 100.0)

        // Soft cast shadow and two-stop Lottie gradient faces inset over the original shape.
        if (p.fake3dBackgroundEnabled && bounds != null) {
            val bgWidth = (bounds.maxX - bounds.minX + depth * 2.0 + 48.0).coerceIn(16.0, s.doc.width * 2.0)
            val bgHeight = (bounds.maxY - bounds.minY + depth * 2.0 + 48.0).coerceIn(16.0, s.doc.height * 2.0)
            val background = Creator.shapeLayer(
                s.doc, arr, "${FX_PREFIX}Fake 3D Background",
                bounds.centerX, bounds.centerY,
                Creator.group("3D Backdrop", Creator.rectItem(bgWidth, bgHeight, 12.0), Creator.gradientFill(p.fake3dBackgroundColor, p.fake3dBackgroundFade)),
            )
            background.putInt("parent", controllerId)
            if (p.effectBlendMode in 0..15) background.putInt("bm", p.effectBlendMode)
            arr.items.add(insertAt++, background)
            inserted++
        }

        if (source.type == LayerType.SHAPE) {
            fun addInteriorFace(label: String, scalePercent: Double) {
                val faceParent = Creator.nullLayer(s.doc, arr, "${FX_PREFIX}Fake 3D Interior $label")
                val faceParentId = faceParent.int("ind") ?: return
                faceParent.putInt("parent", controllerId)
                val faceKs = faceParent.obj("ks") ?: return
                faceKs["a"] = staticProp(px, py, 0.0)
                faceKs["p"] = staticProp(px, py, 0.0)
                faceKs["s"] = staticProp(scalePercent, scalePercent, 100.0)
                arr.items.add(ref.index, faceParent)
                val face = source.raw.deepCopy() as JsonObj
                face.putInt("ind", Creator.nextIndex(arr))
                face.putString("nm", "${FX_PREFIX}Fake 3D Interior $label")
                face.remove("td")
                face.remove("tt")
                face.putInt("parent", faceParentId)
                var gradientGroups = 0
                for (group in TrimOps.groupsOfLayer(face)) {
                    val items = group.arr("it") ?: continue
                    val fillAt = items.items.indexOfFirst { item -> item is JsonObj && item.string("ty") in setOf("fl", "gf") }
                    if (fillAt < 0) continue
                    items.items.removeAll { item -> item is JsonObj && item.string("ty") in setOf("fl", "gf") }
                    items.items.add(fillAt.coerceAtMost(items.items.size), Creator.gradientFill(p.fake3dInteriorColor, p.fake3dInteriorFade))
                    gradientGroups++
                }
                if (gradientGroups == 0) {
                    arr.items.remove(faceParent)
                    return
                }
                arr.items.add(ref.index + 1, face)
                inserted += 2
            }
            addInteriorFace("Fade", 96.0)
            addInteriorFace("Color", 91.0)
        } else {
            notes += EffectNote.FAKE_3D_INTERIOR_SHAPE_ONLY
        }
        if (inserted > 1) notes += EffectNote.FAKE_3D_ADDS_LAYERS
        return inserted
    }

    // ---- removal ------------------------------------------------------------------------------------------------

    /** Stored, editable effect settings attached to the generated controller layer. */
    fun effectPresetOf(idx: DocIndex, ref: LayerRef): EffectPreset? {
        val raw = idx.layerRaw(ref) ?: return null
        val encoded = raw.obj("tgsFxSettings")?.string("preset") ?: raw.obj("tgsFxMeta")?.string("preset") ?: return null
        return EffectPresets.fromJson(encoded).firstOrNull()
    }

    /** Resolve the original artwork owned by an effect controller. */
    fun effectSourceOf(idx: DocIndex, ref: LayerRef): LayerRef? {
        val layer = idx.layer(ref) ?: return null
        if (layer.type != LayerType.NULL || !layer.name.startsWith(FX_PREFIX)) return null
        return ParentOps.childrenOf(idx, ref).firstOrNull { child ->
            val candidate = idx.layer(child)
            candidate != null && !candidate.name.startsWith(FX_PREFIX)
        }
    }

    /** Resolve a layer's current index after controller insertion/removal by its stable Lottie ind. */
    fun layerRefById(idx: DocIndex, scope: String?, layerId: Int): LayerRef? {
        val array = idx.layerArray(scope) ?: return null
        val current = array.items.indexOfFirst { (it as? JsonObj)?.int("ind") == layerId }
        return if (current >= 0) LayerRef(scope, current) else null
    }

    /** The effect Nulls a layer sits under, innermost first; include the selected controller itself. */
    fun effectNullsOf(idx: DocIndex, ref: LayerRef): List<LayerRef> {
        val out = ArrayList<LayerRef>()
        val self = idx.layer(ref)
        if (self?.type == LayerType.NULL && self.name.startsWith(FX_PREFIX)) out += ref
        var cur = ParentOps.parentOf(idx, ref)
        while (cur != null && out.size < 32) {
            val l = idx.layer(cur) ?: break
            if (l.type != LayerType.NULL || !l.name.startsWith(FX_PREFIX)) break
            out += cur; cur = ParentOps.parentOf(idx, cur)
        }
        return out
    }

    /** Removes an effect Null. Raster Extrude/Fake 3D controllers own a complete generated subtree. */
    fun removeEffectNull(s: EditorSession, nullRef: LayerRef): Boolean {
        val layer = s.index.layer(nullRef) ?: return false
        if (layer.type != LayerType.NULL || !layer.name.startsWith(FX_PREFIX)) return false

        if (layer.name == "${FX_PREFIX}Glow Controller") {
            val scope = nullRef.scope
            val arr = s.index.layerArray(scope) ?: return false
            val controllerId = layer.raw.int("ind") ?: return false
            val children = ParentOps.childrenOf(s.index, nullRef)
            val source = children.firstOrNull { child ->
                val childLayer = s.index.layer(child)
                childLayer != null && !childLayer.name.startsWith(FX_PREFIX)
            } ?: return false
            val sourceId = s.index.layer(source)?.raw?.int("ind") ?: return false
            val parent = ParentOps.parentOf(s.index, nullRef)
            val generatedIds = ParentOps.descendants(s.index, nullRef).mapNotNull { child ->
                val raw = s.index.layerRaw(child) ?: return@mapNotNull null
                val id = raw.int("ind") ?: return@mapNotNull null
                if (id != sourceId && raw.string("nm").orEmpty().startsWith("${FX_PREFIX}Glow ")) id else null
            }.distinct()
            if (ParentOps.setParent(s.index, listOf(source), parent, s.frame, keepPosition = false).linked != 1) return false
            for (id in generatedIds) {
                val current = arr.items.indexOfFirst { (it as? JsonObj)?.int("ind") == id }
                if (current >= 0) LayerOps.delete(s.index, LayerRef(scope, current))
            }
            val controllerIndex = arr.items.indexOfFirst { (it as? JsonObj)?.int("ind") == controllerId }
            if (controllerIndex < 0) return false
            LayerOps.delete(s.index, LayerRef(scope, controllerIndex))
            return true
        }

        if (layer.name == "${FX_PREFIX}Fake 3D Controller") {
            val scope = nullRef.scope
            val arr = s.index.layerArray(scope) ?: return false
            val controllerId = layer.raw.int("ind") ?: return false
            val directChildren = ParentOps.childrenOf(s.index, nullRef)
            val source = directChildren.firstOrNull { child ->
                val childLayer = s.index.layer(child)
                childLayer != null && !childLayer.name.startsWith("${FX_PREFIX}Fake 3D")
            } ?: return false
            val sourceId = s.index.layer(source)?.raw?.int("ind") ?: return false
            val parent = ParentOps.parentOf(s.index, nullRef)
            val metadata = layer.raw.obj("tgsFxMeta")
            if (metadata != null) {
                val savedSourceId = metadata.int("sourceId") ?: return false
                val sourceRaw = arr.items.firstOrNull { (it as? JsonObj)?.int("ind") == savedSourceId } as? JsonObj ?: return false
                val sourceKs = sourceRaw.obj("ks") ?: Creator.defaultKs().also { sourceRaw["ks"] = it }
                if (metadata.bool("hadOpacity") == true) {
                    val originalOpacity = metadata["originalOpacity"]?.deepCopy() ?: return false
                    sourceKs["o"] = originalOpacity
                } else {
                    sourceKs.remove("o")
                }
            }

            // The controller is identity at the effect's first frame. Detach the original artwork
            // before removing generated depth, shadow, bevel and interior-face layers.
            val detached = ParentOps.setParent(s.index, listOf(source), parent, s.frame, keepPosition = false)
            if (detached.linked != 1) return false

            val generatedIds = ParentOps.descendants(s.index, nullRef).mapNotNull { ref ->
                val raw = s.index.layerRaw(ref) ?: return@mapNotNull null
                val id = raw.int("ind") ?: return@mapNotNull null
                val name = raw.string("nm").orEmpty()
                if (id != sourceId && name.startsWith("${FX_PREFIX}Fake 3D")) id else null
            }.distinct()

            for (id in generatedIds) {
                val current = arr.items.indexOfFirst { (it as? JsonObj)?.int("ind") == id }
                if (current >= 0) LayerOps.delete(s.index, LayerRef(scope, current))
            }
            val controllerIndex = arr.items.indexOfFirst { (it as? JsonObj)?.int("ind") == controllerId }
            if (controllerIndex < 0) return false
            LayerOps.delete(s.index, LayerRef(scope, controllerIndex))
            return true
        }

        val kids = ParentOps.childrenOf(s.index, nullRef)
        val up = ParentOps.parentOf(s.index, nullRef)
        val source = kids.firstOrNull { child ->
            val childLayer = s.index.layer(child)
            childLayer != null && !childLayer.name.startsWith(FX_PREFIX)
        }
        val settings = layer.raw.obj("tgsFxSettings")
        if (source != null && settings != null) {
            val sourceRaw = s.index.layerRaw(source)
            if (settings["hadOpacity"] != null) {
                val sourceKs = sourceRaw?.obj("ks") ?: Creator.defaultKs().also { sourceRaw?.set("ks", it) }
                if (settings.bool("hadOpacity") == true) {
                    settings["originalOpacity"]?.deepCopy()?.let { sourceKs["o"] = it }
                } else sourceKs.remove("o")
            }
            settings["originalShapes"]?.deepCopy()?.let { sourceRaw?.set("shapes", it) }
        }
        if (kids.isNotEmpty()) ParentOps.setParent(s.index, kids, up, s.frame, keepPosition = false)
        LayerOps.delete(s.index, nullRef)
        return true
    }
}

/** cubic-bezier easing evaluated at progress [p] (the same maths the renderer uses). */
internal object Easer {
    fun y(p: Double, e: Easing): Double {
        if (e.isLinear) return p
        fun b(u: Double, a: Double, c: Double): Double { val w = 1 - u; return 3 * w * w * u * a + 3 * w * u * u * c + u * u * u }
        var lo = 0.0; var hi = 1.0
        repeat(30) { val m = (lo + hi) / 2; if (b(m, e.ox, e.ix) < p) lo = m else hi = m }
        return b((lo + hi) / 2, e.oy, e.iy)
    }
}

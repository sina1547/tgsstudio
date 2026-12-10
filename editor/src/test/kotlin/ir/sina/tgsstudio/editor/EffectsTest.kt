package ir.sina.tgsstudio.editor

import ir.sina.tgsstudio.document.LayerRef
import ir.sina.tgsstudio.document.ShapeRef
import ir.sina.tgsstudio.renderer.Bezier
import ir.sina.tgsstudio.document.LayerType
import ir.sina.tgsstudio.document.json.deepCopy
import ir.sina.tgsstudio.renderer.Affine
import ir.sina.tgsstudio.renderer.PropEval
import ir.sina.tgsstudio.renderer.Rgba
import ir.sina.tgsstudio.renderer.SceneBuilder
import ir.sina.tgsstudio.renderer.Transforms
import kotlin.test.*

class EffectsTest {
    private fun session(): Pair<EditorSession, LayerTarget> {
        val s = EditorSession(Creator.blankDocument("t")); val t = s.addRect(256.0, 256.0, 100.0, 60.0, Rgba(1.0, 1.0, 1.0, 1.0))!!
        s.rename(t, "box"); return s to t
    }
    private fun EditorSession.box(): LayerRef = LayerRef(null, doc.layers.indexOfFirst { it.name == "box" })
    private fun EditorSession.bounds(f: Double) = Hit.bounds(scene(f), box())
    private fun EditorSession.alpha(f: Double) = scene(f).layers.first { it.ref == box() }.opacity
    private fun clean(s: EditorSession) = assertEquals(0, TgsPrepare.repaired(s.doc).second.keyframeListsRepaired, "every keyframe list must already be valid")
    private fun apply(s: EditorSession, k: EffectKind, p: EffectParams = k.defaults(60.0)): EffectResult { s.select(listOf(LayerTarget(s.box()))); return s.applyEffect(k, p) }
    private fun nullsOf(s: EditorSession) = s.effectNullsOf(s.box())

    @Test fun everySupportedEffectProducesValidKeyframesAndEntranceEffectsEndAtRest() {
        val returnsToRest = setOf(EffectKind.ZOOM_IN, EffectKind.SHAKE, EffectKind.BOUNCE, EffectKind.PULSE, EffectKind.SLIDE_IN, EffectKind.FLOAT, EffectKind.WIGGLE, EffectKind.SWING, EffectKind.BREATHE, EffectKind.JELLY, EffectKind.HEARTBEAT, EffectKind.WOBBLE, EffectKind.TADA, EffectKind.HOP, EffectKind.ORBIT, EffectKind.FLIP, EffectKind.ZOOM_POP, EffectKind.FADE_IN, EffectKind.OPACITY, EffectKind.GLOW, EffectKind.FAKE_3D, EffectKind.RASTER_EXTRUDE)
        for (k in EffectKind.entries.filter { it.supported && it.work != EffectWork.TRIM && it != EffectKind.MOVE_ALONG_PATH }) {
            val (s, _) = session(); val rest = s.world("box", 0.0)
            val r = apply(s, k)
            assertEquals(1, r.applied, k.id); clean(s)
            assertEquals("box", s.doc.layers[s.selection.single().layer.index].name, "selection must follow the layer for ${k.id}")
            if (k in returnsToRest) { same(rest, s.world("box", 179.0), 1e-6); near(1.0, s.alpha(179.0), 1e-6, k.id) }
            else { val end = s.bounds(179.0)!!; assertTrue(end.width != 100.0 || end.centerX != 256.0 || s.alpha(179.0) < 1.0, "${k.id} should leave the layer changed") }
        }
    }
    private fun EditorSession.world(name: String, f: Double): Affine { val ls = doc.layers; return Transforms.layerFull(ls, ls.first { it.name == name }, f) }
    private fun same(a: Affine, b: Affine, eps: Double) { near(a.e, b.e, eps); near(a.f, b.f, eps); near(a.a, b.a, eps); near(a.d, b.d, eps) }

    @Test fun zoomInGrowsFromTheCentreAndEndsAtTheRestSize() {
        val (s, _) = session(); apply(s, EffectKind.ZOOM_IN, EffectParams(0.0, 30.0))
        val a = s.bounds(0.0)!!; val z = s.bounds(30.0)!!
        near(20.0, a.width, 0.1); near(256.0, a.centerX, 0.1); near(256.0, a.centerY, 0.1)
        near(100.0, z.width, 0.1); near(60.0, z.height, 0.1); near(256.0, z.centerX, 0.1)
        assertTrue(s.bounds(10.0)!!.width in 20.0..100.0)
        assertEquals(1, nullsOf(s).size); assertEquals("Fx: Zoom In", s.doc.layers[nullsOf(s).single().index].name)
    }

    @Test fun zoomOutShrinksAndSlidesMoveTheRightWay() {
        val (s, _) = session(); apply(s, EffectKind.ZOOM_OUT, EffectParams(0.0, 30.0)); near(100.0, s.bounds(0.0)!!.width, 0.1); near(20.0, s.bounds(30.0)!!.width, 0.1)
        for ((dir, ex, ey) in listOf(Triple(0, -200.0, 0.0), Triple(1, 200.0, 0.0), Triple(2, 0.0, -200.0), Triple(3, 0.0, 200.0))) {
            val (s2, _) = session(); apply(s2, EffectKind.SLIDE_IN, EffectParams(0.0, 30.0, direction = dir))
            near(256 + ex, s2.bounds(0.0)!!.centerX, 0.1, "dir $dir x"); near(256 + ey, s2.bounds(0.0)!!.centerY, 0.1, "dir $dir y")
            near(256.0, s2.bounds(30.0)!!.centerX, 0.1); near(256.0, s2.bounds(30.0)!!.centerY, 0.1)
        }
        val (s3, _) = session(); apply(s3, EffectKind.SLIDE_OUT, EffectParams(0.0, 30.0, direction = 1)); near(256.0, s3.bounds(0.0)!!.centerX, 0.1); near(456.0, s3.bounds(30.0)!!.centerX, 0.1)
    }

    @Test fun shakeStaysSmallAndReturnsToRest() {
        val (s, _) = session(); apply(s, EffectKind.SHAKE, EffectParams(10.0, 40.0))
        var maxd = 0.0
        for (f in 10..50) { val b = s.bounds(f.toDouble())!!; maxd = maxOf(maxd, kotlin.math.hypot(b.centerX - 256, b.centerY - 256)) }
        assertTrue(maxd in 3.0..20.0, "max displacement $maxd"); near(256.0, s.bounds(50.0)!!.centerX, 1e-3); near(256.0, s.bounds(5.0)!!.centerX, 1e-3)
        val (s2, _) = session(); apply(s2, EffectKind.SHAKE, EffectParams(10.0, 40.0))
        for (f in 10..50) near(s.bounds(f.toDouble())!!.centerX, s2.bounds(f.toDouble())!!.centerX, 1e-6, "deterministic")
    }

    @Test fun bounceDropsFromAboveAndNeverSinksBelowRest() {
        val (s, _) = session(); apply(s, EffectKind.BOUNCE, EffectParams(0.0, 60.0))
        near(256.0 - 120.0, s.bounds(0.0)!!.centerY, 0.1); near(256.0, s.bounds(24.0)!!.centerY, 0.2); near(256.0, s.bounds(60.0)!!.centerY, 0.1)
        for (f in 0..60) assertTrue(s.bounds(f.toDouble())!!.centerY <= 256.0 + 0.2, "frame $f")
        assertTrue(s.bounds(39.0)!!.centerY < 250.0)                       // second, smaller bounce
    }

    @Test fun pulseAndFloatLoopUntilTheEndOfTheTimeline() {
        val (s, _) = session(); apply(s, EffectKind.PULSE, EffectParams(0.0, 40.0, loop = true))
        near(115.0, s.bounds(20.0)!!.width, 0.2); near(115.0, s.bounds(60.0)!!.width, 0.2); near(100.0, s.bounds(40.0)!!.width, 0.2)
        near(100.0, s.bounds(160.0)!!.width, 0.2)                          // start of the final partial cycle
        near(115.0, s.bounds(169.5)!!.width, 0.3)                            // partial cycle still reaches its peak
        near(100.0, s.bounds(179.0)!!.width, 0.2)                            // and returns to rest at the work-area end
        assertEquals(179.0, KeyframeOps.times(s.animatedProps(LayerTarget(nullsOf(s).single())).first { it.key == "s" && it.depth == 0 }.prop).last(), 1e-6)
        val (f, _) = session(); apply(f, EffectKind.FLOAT, EffectParams(0.0, 60.0, loop = true))
        near(246.0, f.bounds(15.0)!!.centerY, 0.1); near(266.0, f.bounds(45.0)!!.centerY, 0.1); near(256.0, f.bounds(60.0)!!.centerY, 0.1); near(256.0, f.bounds(120.0)!!.centerY, 0.1)
    }

    @Test fun organicMotionEffectsAnimateAndReturnToRest() {
        val kinds = listOf(
            EffectKind.WIGGLE, EffectKind.SWING, EffectKind.BREATHE, EffectKind.JELLY,
            EffectKind.HEARTBEAT, EffectKind.WOBBLE, EffectKind.TADA, EffectKind.HOP,
            EffectKind.ORBIT, EffectKind.FLIP, EffectKind.ZOOM_POP,
        )
        for (kind in kinds) {
            val (s, _) = session()
            val rest = s.world("box", 0.0)
            apply(s, kind, EffectParams(0.0, 40.0, strength = 100.0, loop = kind.periodic))
            clean(s)
            val animated = s.world("box", 10.0)
            val changed = kotlin.math.abs(animated.a - rest.a) > 1e-4 ||
                kotlin.math.abs(animated.d - rest.d) > 1e-4 ||
                kotlin.math.abs(animated.e - rest.e) > 1e-4 ||
                kotlin.math.abs(animated.f - rest.f) > 1e-4
            assertTrue(changed, "${kind.id} should visibly animate")
            same(rest, s.world("box", 179.0), 1e-6)
        }
    }

    @Test fun rotationTurnsAboutTheCentreInTheChosenDirection() {
        val (s, _) = session(); apply(s, EffectKind.ROTATE, EffectParams(0.0, 40.0, direction = 1, rotationDegrees = 360.0))
        near(100.0, s.bounds(0.0)!!.width, 0.2)
        near(60.0, s.bounds(10.0)!!.width, 0.5); near(100.0, s.bounds(10.0)!!.height, 0.5)          // quarter turn: width and height swap
        near(100.0, s.bounds(20.0)!!.width, 0.5); near(256.0, s.bounds(20.0)!!.centerX, 0.2)
        val n = LayerTarget(nullsOf(s).single()); val r = s.animatedProps(n).first { it.key == "r" && it.depth == 0 }
        near(360.0, ir.sina.tgsstudio.renderer.PropEval.number(r.prop, 40.0, 0.0), 1e-6)
        val (a, _) = session(); apply(a, EffectKind.ROTATE, EffectParams(0.0, 40.0, direction = 0, rotationDegrees = 360.0))
        near(-360.0, ir.sina.tgsstudio.renderer.PropEval.number(a.animatedProps(LayerTarget(nullsOf(a).single())).first { it.key == "r" && it.depth == 0 }.prop, 40.0, 0.0), 1e-6)
    }


    @Test fun rotationSupportsEveryAngleAcrossTheFullCircleInBothDirections() {
        val angles = listOf(0.0, 1.0, 22.5, 45.0, 90.0, 135.0, 180.0, 225.0, 270.0, 315.0, 359.9, 360.0)
        for (angle in angles) for (direction in 0..1) {
            val (s, _) = session()
            apply(s, EffectKind.ROTATE, EffectParams(0.0, 40.0, direction = direction, rotationDegrees = angle))
            val rotation = s.animatedProps(LayerTarget(nullsOf(s).single())).first { it.key == "r" && it.depth == 0 }
            val expected = angle * if (direction == 0) -1.0 else 1.0
            near(expected, ir.sina.tgsstudio.renderer.PropEval.number(rotation.prop, 40.0, 0.0), 1e-5)
            clean(s)
        }
    }

    @Test fun jellyAndTadaRemainStackableAndReturnToRest() {
        for (kind in listOf(EffectKind.JELLY, EffectKind.TADA)) {
            val (s, _) = session()
            val rest = s.world("box", 0.0)
            val result = apply(s, kind, EffectParams(0.0, 40.0, strength = 135.0, loop = kind.periodic))
            assertEquals(1, result.applied)
            assertEquals(1, nullsOf(s).size)
            assertTrue(s.animatedProps(LayerTarget(nullsOf(s).single())).any { it.key == "s" || it.key == "r" })
            clean(s)
            same(rest, s.world("box", 179.0), 1e-6)
        }
    }

    @Test fun fadesAndOpacityAnimation() {
        val (s, _) = session(); apply(s, EffectKind.FADE_IN, EffectParams(20.0, 30.0))
        near(0.0, s.alpha(0.0), 1e-6); near(0.0, s.alpha(20.0), 1e-6); near(1.0, s.alpha(50.0), 1e-6); near(1.0, s.alpha(170.0), 1e-6); assertTrue(s.alpha(35.0) in 0.2..0.99)
        assertEquals(1, nullsOf(s).size, "fade effects keep an editable controller around the original layer")
        assertEquals("Fx: Fade In", s.doc.layers[nullsOf(s).single().index].name)
        val fadeController = nullsOf(s).single()
        assertTrue(s.removeEffectNull(fadeController))
        near(1.0, s.alpha(0.0), 1e-6, "removing a fade restores the original opacity")
        val (o, _) = session(); apply(o, EffectKind.FADE_OUT, EffectParams(20.0, 30.0))
        near(1.0, o.alpha(10.0), 1e-6); near(0.0, o.alpha(50.0), 1e-6); near(0.0, o.alpha(170.0), 1e-6)
        val (b, _) = session(); apply(b, EffectKind.OPACITY, EffectParams(0.0, 40.0, loop = true))
        near(0.3, b.alpha(20.0), 0.01); near(1.0, b.alpha(40.0), 0.01); near(0.3, b.alpha(60.0), 0.01)
    }

    @Test fun fadeComposesWithAnExistingOpacityAnimation() {
        val (s, t) = session()
        s.frame = 0.0; s.addKeyframe(s.animatedProps(t).first { it.key == "o" && it.depth == 0 }); s.frame = 60.0; s.setOpacity(t, 50.0); s.frame = 0.0
        apply(s, EffectKind.FADE_OUT, EffectParams(30.0, 30.0, 100.0))
        near(1.0, s.alpha(0.0), 1e-6)                                           // untouched before the fade
        val base30 = 0.75; near(base30, s.alpha(30.0), 0.02)                    // 100 -> 50 over 60 frames = 75% at frame 30, factor 1
        near(0.0, s.alpha(60.0), 1e-6); near(0.0, s.alpha(120.0), 1e-6)
        val mid = s.alpha(45.0); assertTrue(mid in 0.05..0.5, "frame 45: base 62.5% × eased factor, got $mid")
        clean(s)
    }

    @Test fun effectsStackAndEachCanBeRemoved() {
        val (s, _) = session(); val rest = s.world("box", 0.0)
        apply(s, EffectKind.ZOOM_IN, EffectParams(0.0, 30.0)); apply(s, EffectKind.ROTATE, EffectParams(0.0, 40.0))
        apply(s, EffectKind.FADE_IN, EffectParams(0.0, 20.0))
        val nulls = nullsOf(s); assertEquals(3, nulls.size)
        assertEquals(listOf("Fx: Fade In", "Fx: Rotation", "Fx: Zoom In"), nulls.map { s.doc.layers[it.index].name }) // innermost first
        near(20.0, s.bounds(0.0)!!.width, 0.5, "transform effects stack beneath the fade controller")
        near(0.0, s.alpha(0.0), 1e-6)
        clean(s)
        assertTrue(s.removeEffectNull(nulls[1]))                                // drop the rotation
        assertTrue(s.removeEffectNull(nullsOf(s).first()))                     // drop the fade
        assertEquals(1, nullsOf(s).size); s.select(listOf(LayerTarget(s.box())))
        near(20.0, s.bounds(0.0)!!.width, 0.5)                                  // zoom-in still there
        assertTrue(s.removeEffectNull(nullsOf(s).single()))
        assertTrue(nullsOf(s).isEmpty()); same(rest, s.world("box", 0.0), 1e-6); same(rest, s.world("box", 90.0), 1e-6)
        assertEquals(listOf("box"), s.doc.layers.map { it.name })
    }

    @Test fun effectsWorkOnSeveralLayersAndLayersThatHaveAParent() {
        val s = EditorSession(Creator.blankDocument("t"))
        val a = s.addRect(100.0, 100.0, 40.0, 40.0)!!; s.rename(a, "a"); val b = s.addRect(300.0, 120.0, 40.0, 40.0)!!; s.rename(b, "b"); val c = s.addRect(200.0, 300.0, 40.0, 40.0)!!; s.rename(c, "c")
        val par = s.addRect(256.0, 256.0, 10.0, 10.0)!!; s.rename(par, "par"); s.setRotation(par, 30.0)
        fun ref(n: String) = LayerRef(null, s.doc.layers.indexOfFirst { it.name == n })
        s.setParent(listOf(ref("c")), ref("par"))
        val before = listOf("a", "b", "c").map { n -> val ls = s.doc.layers; Transforms.layerFull(ls, ls.first { it.name == n }, 0.0) }
        s.select(listOf("a", "b", "c").map { LayerTarget(ref(it)) })
        val r = s.applyEffect(EffectKind.SHAKE, EffectParams(0.0, 30.0))
        assertEquals(3, r.applied)
        assertEquals(listOf("a", "b", "c"), s.selection.map { s.doc.layers[it.layer.index].name }.sorted())
        listOf("a", "b", "c").forEachIndexed { i, n -> same(before[i], s.world(n, 30.0), 1e-3) }          // rest again at the end of the shake
        assertEquals(3, s.doc.layers.count { it.name.startsWith("Fx: ") })
        assertEquals(ref("par"), ParentOps.parentOf(s.index, s.effectNullsOf(ref("c")).last()))               // the null of c rides along with its old parent
        clean(s)
    }

    @Test fun drawOnAndOffUseTrimPaths() {
        val s = EditorSession(Creator.blankDocument("t"))
        val t = s.addStroke(List(40) { (100.0 + it * 5) to 200.0 }, Rgba(1.0, 1.0, 1.0, 1.0), 8.0)!!
        s.select(listOf(t)); val r = s.applyEffect(EffectKind.DRAW_ON, EffectParams(0.0, 40.0)); assertEquals(1, r.applied)
        fun len(f: Double) = SceneBuilder(s.doc).build(f).layers.sumOf { l -> l.items.sumOf { i -> i.contours.sumOf { c -> c.length } } }
        near(0.0, len(0.0), 1e-6); assertTrue(len(20.0) in 60.0..140.0); near(len(100.0), len(40.0), 1.0)
        s.applyEffect(EffectKind.DRAW_OFF, EffectParams(0.0, 40.0)); near(0.0, len(60.0), 1e-6); assertTrue(len(0.0) > 150.0)
        val rect = EditorSession(Creator.blankDocument("t")); val rt = rect.addRect(256.0, 256.0, 50.0, 50.0)!!
        rect.select(listOf(rt)); assertTrue(EffectNote.NO_STROKE in rect.applyEffect(EffectKind.DRAW_ON, EffectParams(0.0, 30.0)).notes)
    }

    @Test fun shapeDrawKeepsShapeTransformFixedAndAddsDirectionalTrimPaths() {
        val s = EditorSession(Creator.blankDocument("shape draw"))
        val rect = s.addRect(180.0, 140.0, 120.0, 72.0, roundness = 14.0)!!
        val before = s.world("Rectangle", 0.0)
        s.select(listOf(rect))
        val result = s.applyEffect(EffectKind.SHAPE_DRAW, EffectParams(0.0, 30.0, direction = 1))
        assertEquals(1, result.applied)
        // Applying an effect inserts its identity controller and shifts the source layer's array index.
        // Resolve the original artwork by its stable document name instead of the pre-effect LayerRef index.
        val sourceLayer = s.doc.layers.first { it.name == "Rectangle" }
        val trims = TrimOps.groupsOfLayer(sourceLayer.raw).mapNotNull(TrimOps::find)
        assertTrue(trims.isNotEmpty(), "Shape Draw must add editable Lottie Trim Paths to the original shape")
        assertEquals(180.0, PropEval.number(trims.first().obj("o"), 0.0, 0.0), 1e-6)
        assertEquals(before, s.world("Rectangle", 30.0), "the shape transform must not move or scale")
    }

    @Test fun glowAddsTranslucentHaloLayersBelowTheShape() {
        val (s, _) = session(); val r = apply(s, EffectKind.GLOW, EffectParams(0.0, 60.0, 100.0, loop = true))
        assertTrue(EffectNote.GLOW_ADDS_LAYERS in r.notes)
        assertEquals(listOf("box", "Fx: Glow Controller", "Fx: Glow Inner", "Fx: Glow Outer"), s.doc.layers.map { it.name })
        val controller = nullsOf(s).single()
        assertEquals(controller, ParentOps.parentOf(s.index, s.box()), "the source and halo copies share one controller")
        near(12.0, s.strokeWidth(LayerTarget(LayerRef(null, 2)))!!); near(26.0, s.strokeWidth(LayerTarget(LayerRef(null, 3)))!!)
        near(1.0, s.alpha(0.0), 1e-6)                                            // the shape itself is untouched
        val inner = s.scene(30.0).layers.first { it.name == "Fx: Glow Inner" }.opacity; assertTrue(inner < 0.6, "pulses down mid-cycle: $inner")
        clean(s)
    }

    @Test fun glowControllerCanBeRemovedWithoutLeavingGeneratedLayers() {
        val (s, _) = session()
        val original = s.world("box", 0.0)
        apply(s, EffectKind.GLOW, EffectParams(0.0, 60.0, 100.0, loop = true))
        val controller = nullsOf(s).single()
        assertTrue(s.removeEffectNull(controller))
        assertEquals(listOf("box"), s.doc.layers.map { it.name })
        same(original, s.world("box", 0.0), 1e-6)
        assertTrue(nullsOf(s).isEmpty())
    }

    @Test fun blurIsRefusedBecauseTgsForbidsLayerEffects() {
        val (s, _) = session(); val before = s.doc.root.deepCopy()
        val r = apply(s, EffectKind.BLUR)
        assertEquals(0, r.applied); assertTrue(EffectNote.BLUR_UNSUPPORTED in r.notes); assertEquals(before, s.doc.root)
        assertFalse(EffectKind.BLUR.supported)
    }

    @Test fun effectsLongerThanTheTimelineAreShortenedAndEachApplyIsOneUndoStep() {
        val (s, _) = session(); val before = s.doc.root.deepCopy()
        val r = apply(s, EffectKind.ZOOM_IN, EffectParams(150.0, 120.0))
        assertTrue(EffectNote.SHORTENED_TO_TIMELINE in r.notes)
        val n = LayerTarget(nullsOf(s).single()); assertTrue(KeyframeOps.times(s.animatedProps(n).first { it.key == "s" && it.depth == 0 }.prop).last() <= 179.0)
        assertTrue(EffectNote.NOT_ENOUGH_TIME in apply(session().first, EffectKind.ZOOM_IN, EffectParams(179.0, 30.0)).notes)
        s.undo(); assertEquals(before, s.doc.root)
    }

    @Test fun customPresetsSurviveASaveAndLoad() {
        val list = listOf(EffectPreset("My shake", EffectKind.SHAKE, EffectParams(0.0, 24.0, 160.0, true, 0)), EffectPreset("Spin", EffectKind.ROTATE, EffectParams(0.0, 90.0, 100.0, true, 1, rotationDegrees = 270.0)), EffectPreset("3D combo", EffectKind.FAKE_3D, EffectParams(fake3dRotationX = 45.0, fake3dRotationY = 180.0, fake3dRotationZ = 270.0, fake3dJelly = true, fake3dTada = true, fake3dInteriorColor = Rgba(0.9, 0.1, 0.2, 1.0), fake3dInteriorFade = Rgba(0.1, 0.2, 0.9, 0.7), fake3dWidth = 135.0, fake3dHeight = 75.0, fake3dPositionX = 24.0, fake3dPositionY = -12.0, fake3dPositionZ = 180.0, fake3dScaleX = 125.0, fake3dScaleY = 80.0, fake3dScaleZ = 140.0, fake3dLightSourceX = 90.0, fake3dLightSourceY = -40.0, fake3dLightSourceZ = 220.0)))
        val encoded = EffectPresets.toJson(list)
        val decoded = EffectPresets.fromJson(encoded)
        assertEquals(encoded, EffectPresets.toJson(decoded), "preset serialization must preserve both interior gradient colors")
        assertEquals(emptyList(), EffectPresets.fromJson("not json")); assertEquals(1, EffectPresets.fromJson("""[{"kind":"zoom_in"},{"kind":"nope"},5]""").size)
        assertEquals(EffectKind.entries.size, EffectKind.entries.map { it.id }.toSet().size)
    }

    @Test fun fake3dCreatesEditableDepthShadowAndBevelCopiesWithoutChangingTheSourceLayer() {
        val (s, _) = session()
        val original = s.bounds(0.0)!!
        val result = apply(s, EffectKind.FAKE_3D, EffectParams(
            startFrame = 0.0, durationFrames = 30.0, depth = 36.0, perspective = 9.0,
            bevel = 3.0, lightAngle = 315.0, lightIntensity = 75.0, shadow = 40.0, depthLayers = 5.0,
        ))
        assertEquals(1, result.applied)
        assertEquals("box", s.doc.layers[s.selection.single().layer.index].name)
        val generated = s.doc.layers.filter { it.name.startsWith("Fx: Fake 3D") }
        assertEquals(21, generated.size) // controller, depth/shadow/bevel stack and two two-layer interior gradient faces
        assertEquals(11, generated.count { it.type == LayerType.NULL })
        assertEquals(10, generated.count { it.type == LayerType.SHAPE })
        assertEquals("box", s.doc.layers[s.selection.single().layer.index].name, "interior face insertion must keep selection on the source layer")
        val interiorFaces = s.doc.layers.withIndex().filter { it.value.name.startsWith("Fx: Fake 3D Interior ") }
        assertEquals(4, interiorFaces.size)
        val gradientFaceIndices = interiorFaces.filter { it.value.type == LayerType.SHAPE }.map { it.index }
        assertEquals(2, gradientFaceIndices.size)
        gradientFaceIndices.forEach { index ->
            assertTrue(Targets.styleItems(s.index, LayerTarget(LayerRef(null, index))).any { it.string("ty") == "gf" }, "interior face must contain an actual Lottie gradient fill")
        }
        val gradient = StyleOps.gradient(s.index, LayerTarget(LayerRef(null, gradientFaceIndices.first())), 0.0)!!
        near(0.10, gradient.startColor.r, 1e-6)
        near(0.72, gradient.startColor.g, 1e-6)
        near(0.28, gradient.endColor.r, 1e-6)
        near(0.16, gradient.endColor.g, 1e-6)
        near(original.width, s.bounds(30.0)!!.width, 0.1)
        near(original.height, s.bounds(30.0)!!.height, 0.1)
        assertTrue(generated.all { it.raw.arr("ef")?.items.isNullOrEmpty() }, "TGS layer effects must not be introduced")
        clean(s)
    }

    @Test fun fake3dWidthHeightPositionScaleAndWorldLightAffectGeneratedGeometry() {
        val (s, _) = session()
        val params = EffectParams(
            startFrame = 0.0, durationFrames = 30.0, depth = 20.0, perspective = 0.0, depthLayers = 2.0,
            fake3dWidth = 140.0, fake3dHeight = 70.0,
            fake3dPositionX = 20.0, fake3dPositionY = -15.0, fake3dPositionZ = 200.0,
            fake3dScaleX = 120.0, fake3dScaleY = 80.0, fake3dScaleZ = 150.0,
            fake3dLightSourceX = 100.0, fake3dLightSourceY = 0.0, fake3dLightSourceZ = 100.0,
        )
        assertEquals(1, apply(s, EffectKind.FAKE_3D, params).applied)
        val controller = s.doc.layers.first { it.name == "Fx: Fake 3D Controller" }
        val controllerKs = controller.raw.obj("ks")!!
        val position = ir.sina.tgsstudio.renderer.PropEval.values(controllerKs.obj("p"), 0.0)!!
        near(276.0, position[0], 1e-6)
        near(241.0, position[1], 1e-6)
        val controllerScale = ir.sina.tgsstudio.renderer.PropEval.values(controllerKs.obj("s"), 30.0)!!
        near(100.0, controllerScale[0], 1e-5)
        near(66.667, controllerScale[1], 1e-3)
        val depthParent = s.doc.layers.first { it.name == "Fx: Fake 3D Depth 1" }
        val depthScale = ir.sina.tgsstudio.renderer.PropEval.values(depthParent.raw.obj("ks")!!.obj("s"), 30.0)!!
        near(140.0, depthScale[0], 1e-5)
        near(70.0, depthScale[1], 1e-5)
        val depthPosition = ir.sina.tgsstudio.renderer.PropEval.values(depthParent.raw.obj("ks")!!.obj("p"), 30.0)!!
        near(271.0, depthPosition[0], 1e-5)
        near(256.0, depthPosition[1], 1e-5)
        clean(s)
    }

    @Test fun fake3dCombinesIndependentXYZRotationWithJellyAndTadaOnOneController() {
        val (s, _) = session()
        val params = EffectParams(
            startFrame = 0.0, durationFrames = 40.0, depth = 24.0, depthLayers = 4.0,
            fake3dRotationX = 90.0, fake3dRotationY = 180.0, fake3dRotationZ = 270.0,
            fake3dJelly = true, fake3dJellyStrength = 140.0,
            fake3dTada = true, fake3dTadaStrength = 125.0,
        )
        val result = apply(s, EffectKind.FAKE_3D, params)
        assertEquals(1, result.applied)
        val controllerIndex = s.doc.layers.indexOfFirst { it.name == "Fx: Fake 3D Controller" }
        assertTrue(controllerIndex >= 0)
        val controller = LayerRef(null, controllerIndex)
        assertEquals(controller, ParentOps.parentOf(s.index, s.box()), "the original artwork and extrusion must share one controller")
        val props = s.animatedProps(LayerTarget(controller))
        val scaleProp = props.first { it.key == "s" && it.depth == 0 }
        val rotationProp = props.first { it.key == "r" && it.depth == 0 }
        val endScale = ir.sina.tgsstudio.renderer.PropEval.values(scaleProp.prop, 40.0)!!
        near(-100.0, endScale[0], 1e-4, "Y-axis half-turn projects to a horizontal flip")
        near(0.0, endScale[1], 1e-4, "X-axis quarter-turn projects edge-on")
        near(270.0, ir.sina.tgsstudio.renderer.PropEval.number(rotationProp.prop, 40.0, 0.0), 1e-5)
        assertTrue(KeyframeOps.times(scaleProp.prop).size >= 5, "Jelly/Tada should add intermediate squash-stretch keys")
        assertTrue(KeyframeOps.times(rotationProp.prop).size >= 5, "Tada should layer impact rotation over the Z sweep")
        clean(s)
    }


    @Test fun rasterExtrudeControllerCanBeRemovedAndRestoresTheOriginalLayer() {
        val (s, _) = session()
        val original = s.world("box", 0.0)
        assertEquals(1, apply(s, EffectKind.RASTER_EXTRUDE, EffectParams(rasterExtrudeMode = RasterExtrudeMode.SPIN_360)).applied)
        assertTrue(s.doc.layers.any { it.name == "Fx: Fake 3D Controller" })
        val controller = s.effectNullsOf(s.box()).single()
        assertTrue(s.removeEffectNull(controller))
        assertEquals(listOf("box"), s.doc.layers.map { it.name })
        same(original, s.world("box", 0.0), 1e-6)
        assertEquals("box", s.doc.layers[s.selection.single().layer.index].name)
    }

    @Test fun rasterExtrudeModesCreateEditableLottieKeyframesAndRespectLayerDuration() {
        for (mode in RasterExtrudeMode.entries) {
            val (s, _) = session()
            val p = EffectParams(startFrame = 70.0, durationFrames = 12.0, depth = 32.0, depthLayers = 4.0, fake3dJelly = true, fake3dTada = true, rasterExtrudeMode = mode)
            val result = apply(s, EffectKind.RASTER_EXTRUDE, p)
            assertEquals(1, result.applied, mode.id)
            val controller = s.doc.layers.first { it.name == "Fx: Fake 3D Controller" }
            val scale = controller.raw.obj("ks")!!.obj("s")!!
            val rotation = controller.raw.obj("ks")!!.obj("r")!!
            assertTrue(KeyframeOps.times(scale).size >= 2, "${mode.id} scale keys")
            assertTrue(KeyframeOps.times(rotation).size >= 2, "${mode.id} rotation keys")
            assertEquals(0.0, KeyframeOps.times(scale).first(), 1e-6, "${mode.id} starts at layer in-point")
            assertTrue(KeyframeOps.times(scale).last() >= 178.0, "${mode.id} fills layer duration")
            when (mode) {
                RasterExtrudeMode.GENTLE_PERSPECTIVE ->
                    near(kotlin.math.cos(Math.toRadians(12.0)) * 100.0, PropEval.values(scale, 179.0)!![0], 1e-3)
                RasterExtrudeMode.PRINTER_3D -> {
                    val sourceOpacity = s.index.layerRaw(s.box())!!.obj("ks")!!.obj("o")!!
                    near(0.0, PropEval.number(sourceOpacity, 0.0, 100.0), 1e-6)
                    near(100.0, PropEval.number(sourceOpacity, 179.0, 100.0), 1e-6)
                }
                RasterExtrudeMode.SPIN_360 -> {
                    assertTrue(PropEval.values(scale, 89.5)!![0] < 0.0, "Spin 360 must pass through its back-facing phase")
                    val depthParent = s.doc.layers.first { it.name == "Fx: Fake 3D Depth 1" }
                    val depthPosition = depthParent.raw.obj("ks")!!.obj("p")!!
                    val frontX = PropEval.values(depthPosition, 0.0)!![0]
                    val edgeOnX = PropEval.values(depthPosition, 44.75)!![0]
                    assertTrue(kotlin.math.abs(edgeOnX - frontX) > 30.0, "depth offset must remain visible at the edge-on angle")
                }
                RasterExtrudeMode.TRANSITION_IN_SPIN -> {
                    near(0.0, PropEval.number(rotation, 0.0, 0.0), 1e-6, "Y-axis spin is projected, not a flat Z rotation")
                    near(0.0, PropEval.number(rotation, 179.0, 0.0), 1e-6)
                    assertTrue(PropEval.values(scale, 89.5)!![0] < 0.0, "transition spin passes through its back-facing phase")
                }
                RasterExtrudeMode.TRANSITION_IN_TUMBLE -> {
                    near(0.0, PropEval.number(rotation, 0.0, 0.0), 1e-6, "X-axis tumble is projected, not a flat Z rotation")
                    near(0.0, PropEval.number(rotation, 179.0, 0.0), 1e-6)
                    assertTrue(PropEval.values(scale, 0.0)!![1] < 0.0, "tumble starts inverted")
                    assertTrue(PropEval.values(scale, 179.0)!![1] > 0.0, "tumble ends front-facing")
                }
                RasterExtrudeMode.STANDARD -> near(100.0, PropEval.values(scale, 179.0)!![0], 1e-3)
            }
            assertTrue(s.doc.layers.any { it.name == "Fx: Fake 3D Depth 1" })
            clean(s)
        }
    }

    @Test fun rasterExtrudeModeIdsAndPresetRoundTripAreStable() {
        assertEquals(6, RasterExtrudeMode.entries.size)
        assertEquals(6, RasterExtrudeMode.entries.map { it.id }.toSet().size)
        for (mode in RasterExtrudeMode.entries) {
            val preset = EffectPreset("Raster ${mode.title}", EffectKind.RASTER_EXTRUDE, EffectParams(rasterExtrudeMode = mode))
            val restored = EffectPresets.fromJson(EffectPresets.toJson(listOf(preset))).single()
            assertEquals(mode, restored.params.rasterExtrudeMode)
        }
    }


    @Test fun rasterExtrudeWritesMaterialBackdropAndEffectBlendMode() {
        val (s, _) = session()
        val params = EffectParams(
            startFrame = 0.0, durationFrames = 30.0,
            rasterExtrudeMode = RasterExtrudeMode.SPIN_360,
            depth = 36.0, depthLayers = 4.0,
            effectBlendMode = 3,
            fake3dBackgroundEnabled = true,
            fake3dBackgroundColor = Rgba(0.02, 0.04, 0.08, 1.0),
            fake3dBackgroundFade = Rgba(0.08, 0.25, 0.42, 1.0),
            fake3dLightColor = Rgba(1.0, 0.8, 0.5, 1.0),
            fake3dShadowColor = Rgba(0.01, 0.02, 0.03, 0.9),
        )
        val result = apply(s, EffectKind.RASTER_EXTRUDE, params)
        assertEquals(1, result.applied)
        val source = s.doc.layers.first { it.name == "box" }
        assertEquals(3, source.raw.int("bm"))
        val background = s.doc.layers.first { it.name == "Fx: Fake 3D Background" }
        assertEquals(3, background.raw.int("bm"))
        assertTrue(background.shapes.isNotEmpty())
        val shadow = s.doc.layers.first { it.name == "Fx: Fake 3D Shadow Copy" }
        assertEquals(1, shadow.raw.int("bm"), "cast shadow uses multiply compositing")
        val bevel = s.doc.layers.first { it.name == "Fx: Fake 3D Bevel Light Copy" }
        assertEquals(2, bevel.raw.int("bm"), "bevel highlight uses screen compositing")
        val controller = s.doc.layers.first { it.name == "Fx: Fake 3D Controller" }
        assertTrue(s.doc.layers.filter { it.name.startsWith("Fx: Fake 3D") && it.name != "Fx: Fake 3D Controller" }.all { it.parentIndex != null })
        val controllerRow = s.doc.layers.indexOfFirst { it.name == "Fx: Fake 3D Controller" }
        s.select(listOf(LayerTarget(LayerRef(null, controllerRow))))
        assertNotNull(s.selectionBox(), "selecting an effect group outlines its rendered descendants")
        val depthRow = s.doc.layers.indexOfFirst { it.name == "Fx: Fake 3D Depth 1" }
        s.select(listOf(LayerTarget(LayerRef(null, depthRow))))
        assertNotNull(s.selectionBox(), "selecting a nested depth subgroup outlines its copy")
        clean(s)
    }

    @Test fun effectPresetRoundTripKeepsMaterialAndBlendSettings() {
        val params = EffectParams(
            effectBlendMode = 14,
            fake3dBackgroundEnabled = true,
            fake3dBackgroundColor = Rgba(0.1, 0.2, 0.3, 0.8),
            fake3dBackgroundFade = Rgba(0.4, 0.5, 0.6, 0.9),
            fake3dLightColor = Rgba(0.7, 0.8, 0.9, 1.0),
            fake3dShadowColor = Rgba(0.01, 0.02, 0.03, 0.7),
        )
        val restored = EffectPresets.fromJson(EffectPresets.toJson(listOf(EffectPreset("Materials", EffectKind.FAKE_3D, params)))).single().params
        assertEquals(14, restored.effectBlendMode)
        assertTrue(restored.fake3dBackgroundEnabled)
        near(0.3, restored.fake3dBackgroundColor.b, 1e-9)
        near(0.7, restored.fake3dLightColor.r, 1e-9)
        near(0.7, restored.fake3dShadowColor.a, 1e-9)
    }

    @Test fun rasterExtrudeRemovalDeletesItsGeneratedSubtreeAndRestoresSourceOpacity() {
        val (s, _) = session()
        val result = apply(s, EffectKind.RASTER_EXTRUDE, EffectParams(
            startFrame = 0.0, durationFrames = 30.0, rasterExtrudeMode = RasterExtrudeMode.TRANSITION_IN_SPIN,
            depth = 28.0, depthLayers = 3.0,
        ))
        assertEquals(1, result.applied)
        assertTrue(s.doc.layers.any { it.name.startsWith("Fx: Fake 3D Depth") })
        assertTrue(s.alpha(0.0) < 0.01, "the transition should fade the shared controller in")
        val controller = s.effectNullsOf(s.box()).single()
        assertTrue(s.removeEffectNull(controller))
        assertEquals(listOf("box"), s.doc.layers.map { it.name })
        near(1.0, s.alpha(0.0), 1e-6, "removal restores original source opacity")
        near(1.0, s.alpha(90.0), 1e-6)
        s.undo()
        assertTrue(s.doc.layers.any { it.name == "Fx: Fake 3D Controller" })
        clean(s)
    }


    @Test fun moveAlongPathRequiresAnExplicitPathInsteadOfInventingAnOrbit() {
        val (s, _) = session()
        s.select(listOf(LayerTarget(s.box())))
        val before = s.world("box", 0.0)
        val result = s.applyEffect(EffectKind.MOVE_ALONG_PATH, EffectParams(0.0, 30.0))
        assertEquals(0, result.applied)
        assertTrue(EffectNote.NO_PATH_SELECTED in result.notes)
        assertEquals(0, s.effectNullsOf(s.box()).size)
        same(before, s.world("box", 0.0), 1e-6)
    }

    @Test fun moveAlongPathFollowsTheExplicitBezierPathFromItsFirstToLastPoint() {
        val (s, _) = session()
        val path = s.addFreeform(Bezier(false, doubleArrayOf(100.0, 100.0, 400.0, 100.0), DoubleArray(4), DoubleArray(4)), filled = false)!!
        s.select(listOf(ShapeTarget(ShapeRef(path.layer, listOf(0, 0))), LayerTarget(s.box())))
        val result = s.applyEffect(EffectKind.MOVE_ALONG_PATH, EffectParams(0.0, 30.0))
        assertEquals(1, result.applied)
        near(100.0, s.bounds(0.0)!!.centerX, 0.2)
        near(100.0, s.bounds(0.0)!!.centerY, 0.2)
        near(400.0, s.bounds(30.0)!!.centerX, 0.2)
        near(100.0, s.bounds(30.0)!!.centerY, 0.2)
        clean(s)
    }

    @Test fun moveAlongPathResolvesLowerPathLayerWhenTargetIsAboveIt() {
        val s = EditorSession(Creator.blankDocument("t"))
        // New layers are inserted at the top: create the path first, then the target,
        // so the target is visually above the path exactly as in the Layers panel workflow.
        val pathLayer = s.addFreeform(Bezier(false, doubleArrayOf(100.0, 100.0, 400.0, 100.0), DoubleArray(4), DoubleArray(4)), filled = false)!!
        val pathId = s.index.layerRaw(pathLayer.layer)?.int("ind") ?: error("missing path layer id")
        val target = s.addRect(256.0, 256.0, 100.0, 60.0, Rgba(1.0, 1.0, 1.0, 1.0))!!
        s.rename(target, "box")
        val livePathBefore = EffectEngine.layerRefById(s.index, pathLayer.layer.scope, pathId) ?: error("motion path layer disappeared")
        assertTrue(target.layer.index < livePathBefore.index, "target must be stacked above the motion path")
        val pathWorldBefore = s.world("Path", 0.0)
        // The Layers panel selects whole layers; selection order is top target, then lower path.
        s.select(listOf(target, LayerTarget(livePathBefore)))
        val result = s.applyEffect(EffectKind.MOVE_ALONG_PATH, EffectParams(0.0, 30.0))
        assertEquals(1, result.applied)
        near(100.0, s.bounds(0.0)!!.centerX, 0.2)
        near(100.0, s.bounds(0.0)!!.centerY, 0.2)
        near(400.0, s.bounds(30.0)!!.centerX, 0.2)
        near(100.0, s.bounds(30.0)!!.centerY, 0.2)
        val livePath = EffectEngine.layerRefById(s.index, pathLayer.layer.scope, pathId) ?: error("motion path layer disappeared")
        assertEquals("Path", s.doc.layers[livePath.index].name)
        same(pathWorldBefore, s.world("Path", 30.0), 1e-6)
        assertTrue(s.effectNullsOf(livePath).isEmpty(), "the motion path itself must not receive the effect")
        clean(s)
    }

    @Test fun moveAlongPathAcceptsRectangleEllipseAndStarWhenTargetIsAbovePath() {
        for (shape in listOf("rectangle", "ellipse", "star")) {
            val s = EditorSession(Creator.blankDocument("t"))
            // Create the path first and the target second: the target is above the path
            // in the Layers panel, matching the required production stacking order.
            val pathLayer = when (shape) {
                "rectangle" -> s.addRect(250.0, 100.0, 300.0, 120.0)!!
                "ellipse" -> s.addEllipse(250.0, 100.0, 300.0, 120.0)!!
                else -> s.addStar(250.0, 100.0, 90.0)!!
            }
            val pathLayerId = s.index.layerRaw(pathLayer.layer)?.int("ind") ?: error("missing path layer id")
            val pathRef = ShapeRef(pathLayer.layer, listOf(0, 0))
            val originalType = s.index.shapeRaw(pathRef)?.string("ty")
            assertEquals(when (shape) { "rectangle" -> "rc"; "ellipse" -> "el"; else -> "sh" }, originalType)
            val target = s.addRect(256.0, 256.0, 100.0, 60.0, Rgba(1.0, 1.0, 1.0, 1.0))!!
            s.rename(target, "box")
            val pathLayerNow = EffectEngine.layerRefById(s.index, pathLayer.layer.scope, pathLayerId) ?: error("path layer disappeared after target insertion")
            assertTrue(target.layer.index < pathLayerNow.index, "target must be stacked above path")
            // Select target first, then the lower motion path, as in the layer panel.
            s.select(listOf(target, LayerTarget(pathLayerNow)))
            val result = s.applyEffect(EffectKind.MOVE_ALONG_PATH, EffectParams(0.0, 30.0))
            assertEquals(1, result.applied, "$shape path should be accepted")
            val livePathLayer = EffectEngine.layerRefById(s.index, pathLayer.layer.scope, pathLayerId) ?: error("path layer moved or disappeared")
            assertEquals(originalType, s.index.shapeRaw(ShapeRef(livePathLayer, listOf(0, 0)))?.string("ty"), "$shape artwork must remain native and editable")
            assertTrue(s.effectNullsOf(s.box()).isNotEmpty(), "$shape motion must attach to the target, not the path")
            val controller = s.effectNullsOf(s.box()).single()
            val position = s.animatedProps(LayerTarget(controller)).first { it.key == "p" && it.depth == 0 }.prop
            val keyTimes = KeyframeOps.times(position)
            assertTrue(keyTimes.size >= 2, "$shape motion must create position keyframes")
            assertTrue(keyTimes.zipWithNext().all { (a, b) -> b - a >= 1.0 - 1e-6 }, "$shape motion keyframes must not collapse at sub-frame intervals")
            near(0.0, keyTimes.first(), 1e-6)
            near(30.0, keyTimes.last(), 1e-6)
            clean(s)
        }
    }

    @Test fun moveAlongPathFindsNestedChildLayerPathAndLeavesItsParentBranchUntouched() {
        val s = EditorSession(Creator.blankDocument("t"))
        val path = s.addFreeform(Bezier(false, doubleArrayOf(100.0, 100.0, 400.0, 100.0), DoubleArray(4), DoubleArray(4)), filled = false)!!
        s.rename(path, "Nested Path")
        val pathId = s.index.layerRaw(path.layer)?.int("ind") ?: error("missing path id")
        val pathWorldBefore = s.world("Nested Path", 30.0)
        val parentResult = ParentOps.createNullParent(s.index, listOf(path.layer), 0.0, "Path Group") ?: error("could not create nested path parent")
        val pathParentId = s.index.layerRaw(parentResult.first)?.int("ind") ?: error("missing path parent id")
        val target = s.addRect(256.0, 256.0, 100.0, 60.0, Rgba(1.0, 1.0, 1.0, 1.0))!!
        s.rename(target, "box")
        val livePathParent = EffectEngine.layerRefById(s.index, null, pathParentId) ?: error("path parent disappeared")
        val livePath = EffectEngine.layerRefById(s.index, null, pathId) ?: error("nested path disappeared")
        assertEquals(livePathParent, ParentOps.parentOf(s.index, livePath))
        s.select(listOf(target, LayerTarget(livePathParent)))
        val result = s.applyEffect(EffectKind.MOVE_ALONG_PATH, EffectParams(0.0, 30.0))
        assertEquals(1, result.applied, "nested child-layer path must resolve as the source")
        near(100.0, s.bounds(0.0)!!.centerX, 0.2)
        near(400.0, s.bounds(30.0)!!.centerX, 0.2)
        val pathParentAfter = EffectEngine.layerRefById(s.index, null, pathParentId) ?: error("path parent was altered")
        val pathAfter = EffectEngine.layerRefById(s.index, null, pathId) ?: error("path layer was altered")
        assertEquals(pathParentAfter, ParentOps.parentOf(s.index, pathAfter), "path subtree hierarchy must remain intact")
        assertTrue(s.effectNullsOf(pathAfter).isEmpty(), "path branch must not receive the effect")
        assertTrue(s.effectNullsOf(s.box()).isNotEmpty(), "only the independent target gets the effect controller")
        same(pathWorldBefore, s.world("Nested Path", 30.0), 1e-6)
        clean(s)
    }
    @Test fun moveOnAndUnderPathUseTheLocalNormalAndConfigurableOffset() {
        for ((placement, expectedY) in listOf(MotionPathPlacement.ON to 80.0, MotionPathPlacement.UNDER to 120.0)) {
            val (s, _) = session()
            val path = s.addFreeform(Bezier(false, doubleArrayOf(100.0, 100.0, 400.0, 100.0), DoubleArray(4), DoubleArray(4)), filled = false)!!
            s.select(listOf(ShapeTarget(ShapeRef(path.layer, listOf(0, 0))), LayerTarget(s.box())))
            val result = s.applyEffect(EffectKind.MOVE_ALONG_PATH, EffectParams(0.0, 30.0, motionPathPlacement = placement, pathOffset = 20.0))
            assertEquals(1, result.applied, placement.id)
            near(100.0, s.bounds(0.0)!!.centerX, 0.2, placement.id)
            near(expectedY, s.bounds(0.0)!!.centerY, 0.2, placement.id)
            near(400.0, s.bounds(30.0)!!.centerX, 0.2, placement.id)
            near(expectedY, s.bounds(30.0)!!.centerY, 0.2, placement.id)
            clean(s)
        }
    }

    @Test fun motionPathPlacementSettingsRoundTripThroughEffectPresets() {
        val params = EffectParams(motionPathPlacement = MotionPathPlacement.UNDER, pathOffset = 37.5)
        val decoded = EffectPresets.fromJson(EffectPresets.toJson(listOf(EffectPreset("Path", EffectKind.MOVE_ALONG_PATH, params)))).single().params
        assertEquals(MotionPathPlacement.UNDER, decoded.motionPathPlacement)
        near(37.5, decoded.pathOffset, 1e-9)
    }
}

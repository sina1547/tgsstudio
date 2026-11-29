package ir.sina.tgsstudio.editor

import ir.sina.tgsstudio.document.LayerRef
import ir.sina.tgsstudio.document.ShapeRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GradientFillTest {
    @Test fun createsEditsAndUndoesGradientFill() {
        val doc = docOf("[${layerJson(1, "Shape", ks(), groupJson(rectJson(), fillJson))}]")
        val session = EditorSession(doc)
        val target = LayerTarget(LayerRef(null, 0))

        assertTrue(session.addGradientFill(target))
        val initial = assertNotNull(session.gradientOf(target))
        assertEquals(false, initial.radial)
        val animatedTracks = session.animatedProps(target).map { it.key }
        assertTrue("gradient" in animatedTracks)
        assertTrue("start" in animatedTracks)
        assertTrue("end" in animatedTracks)

        session.setGradient(target, initial.copy(
            radial = true,
            startX = -40.0,
            startY = 12.0,
            endX = 70.0,
            endY = 90.0,
        ))
        val edited = assertNotNull(session.gradientOf(target))
        assertEquals(true, edited.radial)
        near(-40.0, edited.startX)
        near(12.0, edited.startY)
        near(70.0, edited.endX)
        near(90.0, edited.endY)

        session.undo()
        assertEquals(false, assertNotNull(session.gradientOf(target)).radial)
    }
    @Test fun shapePrimitiveResolvesParentGroupTransformAndStyles() {
        val doc = docOf("[${layerJson(1, "Shape", ks(), groupJson(rectJson(), fillJson, strokeJson, trJson))}]")
        val session = EditorSession(doc)
        val target = ShapeTarget(ShapeRef(LayerRef(null, 0), listOf(0, 0)))

        assertNotNull(session.transformOf(target))
        assertNotNull(session.fillColor(target))
        assertNotNull(session.strokeColor(target))
        near(10.0, session.strokeWidth(target)!!)
        session.setStrokeWidth(target, 14.0)
        near(14.0, session.strokeWidth(target)!!)
    }

    @Test fun strokeCapJoinMiterAndDashControlsPersist() {
        val doc = docOf("[${layerJson(1, "Shape", ks(), groupJson(rectJson(), strokeJson))}]")
        val session = EditorSession(doc)
        val target = LayerTarget(LayerRef(null, 0))

        session.setStrokeCap(target, 3)
        session.setStrokeJoin(target, 1)
        session.setStrokeMiterLimit(target, 7.5)
        session.setStrokeDashPattern(target, 12.0, 5.0, 2.5)

        assertEquals(3, session.strokeCap(target))
        assertEquals(1, session.strokeJoin(target))
        near(7.5, session.strokeMiterLimit(target))
        assertEquals(listOf(12.0, 5.0), session.strokeDashPattern(target))
        near(2.5, session.strokeDashOffset(target))
        session.setStrokeDashPattern(target, 0.0, 0.0, 0.0)
        assertTrue(session.strokeDashPattern(target).isEmpty())
    }

    @Test fun keepsColorAndOpacityStopsIndependent() {
        val doc = docOf("[${layerJson(1, "Shape", ks(), groupJson(rectJson(), fillJson))}]")
        val session = EditorSession(doc)
        val target = LayerTarget(LayerRef(null, 0))
        assertTrue(session.addGradientFill(target))
        val initial = assertNotNull(session.gradientOf(target))
        val edited = initial.copy(
            stops = listOf(
                GradientColorStop(0.0, ir.sina.tgsstudio.renderer.Rgba(1.0, 0.0, 0.0, 1.0)),
                GradientColorStop(0.5, ir.sina.tgsstudio.renderer.Rgba(0.0, 1.0, 0.0, 1.0)),
                GradientColorStop(1.0, ir.sina.tgsstudio.renderer.Rgba(0.0, 0.0, 1.0, 1.0)),
            ),
            opacityStops = listOf(GradientOpacityStop(0.0, 1.0), GradientOpacityStop(0.35, 0.25), GradientOpacityStop(1.0, 0.8)),
        )
        session.setGradient(target, edited)
        val restored = assertNotNull(session.gradientOf(target))
        assertEquals(3, restored.stops.size)
        assertEquals(3, restored.opacityStops.size)
        near(0.35, restored.opacityStops[1].position)
        near(0.25, restored.opacityStops[1].opacity)
    }

}

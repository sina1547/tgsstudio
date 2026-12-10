package ir.sina.tgsstudio.editor

import ir.sina.tgsstudio.document.LayerRef
import ir.sina.tgsstudio.document.json.JsonParser
import ir.sina.tgsstudio.document.ShapeRef
import ir.sina.tgsstudio.renderer.Bezier
import ir.sina.tgsstudio.renderer.Rgba
import ir.sina.tgsstudio.renderer.SceneBuilder
import kotlin.test.*

class SessionTest {
    private fun session() = EditorSession(Creator.blankDocument("t"))
    private fun EditorSession.boxRefForDeleteTest() = LayerRef(null, doc.layers.indexOfFirst { it.name == "box" })

    @Test fun copyPasteLayerPropertiesPreservesAllMatchedKeyframesAndArtworkProperties() {
        val s = session()
        val source = s.addRect(100.0, 100.0, 80.0, 60.0)!!
        val target = s.addEllipse(300.0, 300.0, 40.0, 40.0)!!
        val sourceLayer = LayerTarget(source.layer)
        val targetLayer = LayerTarget(target.layer)

        s.frame = 0.0
        s.addKeyframe(s.animatedProps(sourceLayer).first { it.key == "p" && it.depth == 0 })
        s.frame = 30.0
        s.setPosition(sourceLayer, 220.0, 180.0)
        val sourcePosition = s.animatedProps(sourceLayer).first { it.key == "p" && it.depth == 0 }.prop.toString()

        val targetName = s.index.layerRaw(target.layer)!!.string("nm")
        assertTrue(s.copyLayerProperties(source.layer) > 0)
        assertTrue(s.canPasteLayerProperties(target.layer))
        assertTrue(s.pasteLayerProperties(target.layer) > 0)

        val pastedPosition = s.animatedProps(targetLayer).first { it.key == "p" && it.depth == 0 }.prop
        assertEquals(sourcePosition, pastedPosition.toString(), "the complete transform curve and easing must be copied")
        assertEquals(targetName, s.index.layerRaw(target.layer)!!.string("nm"), "target layer identity must remain intact")
        assertTrue(s.animatedProps(targetLayer).any { it.key == "c" }, "matching shape appearance properties are copied too")
        s.undo()
        assertNotEquals(sourcePosition, s.animatedProps(targetLayer).first { it.key == "p" && it.depth == 0 }.prop.toString())
    }

    @Test fun deletingAnimatedPropertyKeepsItsCurrentValueAndUndoRestoresKeyframes() {
        val s = session()
        val layer = s.addRect(100.0, 100.0, 80.0, 60.0)!!
        val target = LayerTarget(layer.layer)
        s.frame = 0.0
        s.addKeyframe(s.animatedProps(target).first { it.key == "p" && it.depth == 0 })
        s.frame = 30.0
        s.setPosition(target, 220.0, 180.0)
        s.frame = 15.0
        val entry = s.animatedProps(target).first { it.key == "p" && it.depth == 0 }
        val valueBefore = s.valueAt(entry)!!
        assertTrue(s.clearPropertyAnimation(entry, s.frame))
        val cleared = s.animatedProps(target).first { it.key == "p" && it.depth == 0 }
        assertFalse(cleared.isAnimated)
        val valueAfter = s.valueAt(cleared)!!
        assertEquals(valueBefore.toList(), valueAfter.toList())
        s.undo()
        assertTrue(s.animatedProps(target).first { it.key == "p" && it.depth == 0 }.isAnimated)
    }

    @Test fun addDragUndoRedoCycle() {
        val s = session()
        val t = s.addRect(256.0, 256.0, 100.0, 100.0)!!
        assertEquals(1, s.doc.layers.size); assertEquals(listOf<Target>(t), s.selection)
        val v = s.transformOf(t)!!; near(256.0, v.x); near(100.0, v.scaleX)
        s.beginGesture("Move"); repeat(10) { s.dragBy(5.0, 0.0) }; s.endGesture()
        near(306.0, s.transformOf(t)!!.x, 0.01)
        s.undo(); near(256.0, s.transformOf(t)!!.x); s.redo(); near(306.0, s.transformOf(t)!!.x, 0.01)
        s.undo(); s.undo()                                   // undo the move, then the add
        assertEquals(0, s.doc.layers.size); assertTrue(s.selection.isEmpty(), "selection must not point at removed layers")
    }

    @Test fun tapSelectsEditableShapeOnFirstTapAndSupportsAdditiveSelection() {
        val s = session()
        s.addEllipse(150.0, 150.0, 80.0, 80.0); s.addRect(350.0, 350.0, 100.0, 100.0)
        s.clearSelection()
        s.tap(150.0, 150.0, 4.0, additive = false)
        assertEquals(ShapeTarget(ShapeRef(LayerRef(null, 1), listOf(0))), s.selection.single())
        s.tap(150.0, 150.0, 4.0, additive = false)
        assertEquals(ShapeTarget(ShapeRef(LayerRef(null, 1), listOf(0))), s.selection.single())
        s.tap(350.0, 350.0, 4.0, additive = true); assertEquals(2, s.selection.size)
        s.tap(20.0, 20.0, 4.0, additive = false); assertTrue(s.selection.isEmpty())
        val box = (s.select(listOf(LayerTarget(LayerRef(null, 0)))).let { s.selectionBox() })!!
        near(100.0, box.width, 0.5)
    }

    @Test fun lockedLayersIgnoreTapsAndDrags() {
        val s = session(); val t = s.addRect(256.0, 256.0, 100.0, 100.0)!!
        s.toggleLock(t.layer)
        s.clearSelection(); s.tap(256.0, 256.0, 4.0, false); assertTrue(s.selection.isEmpty())
        s.select(listOf(t)); s.dragBy(50.0, 0.0); near(256.0, s.transformOf(t)!!.x)
    }

    @Test fun colorsStrokesAndDeletion() {
        val s = session(); val t = s.addRect(100.0, 100.0, 50.0, 50.0)!!
        s.setFillColor(t, Rgba(0.0, 1.0, 0.0, 1.0)); near(1.0, s.fillColor(t)!!.g)
        s.setStrokeWidth(t, 8.0); near(8.0, s.strokeWidth(t)!!)
        s.removeStroke(t); assertNull(s.strokeWidth(t))
        s.duplicateSelection(); assertEquals(2, s.doc.layers.size)
        s.deleteSelection(); assertEquals(1, s.doc.layers.size)
    }

    @Test fun deletingMultipleSelectedLayersUsesStableIdsAndIsUndoable() {
        val s = session()
        val a = s.addRect(80.0, 100.0, 30.0, 30.0)!!
        val b = s.addRect(160.0, 100.0, 30.0, 30.0)!!
        val c = s.addRect(240.0, 100.0, 30.0, 30.0)!!
        s.select(s.doc.layers.indices.map { LayerTarget(LayerRef(null, it)) })
        assertTrue(s.deleteSelection())
        assertTrue(s.doc.layers.isEmpty(), "every selected layer must be deleted, not only the first selected row")
        s.undo()
        assertEquals(3, s.doc.layers.size, "undo restores the full selection")
    }

    @Test fun deletingAnEffectSourceAlsoRemovesItsGeneratedGroupButKeepsOtherLayers() {
        val s = session()
        val source = s.addRect(240.0, 160.0, 60.0, 40.0)!!
        s.rename(source, "box")
        s.addRect(80.0, 100.0, 30.0, 30.0)
        val keepName = s.doc.layers.first().name
        s.select(listOf(LayerTarget(s.boxRefForDeleteTest())))
        val effect = s.applyEffect(EffectKind.RASTER_EXTRUDE, EffectParams(depthLayers = 3.0))
        assertEquals(1, effect.applied)
        s.select(listOf(LayerTarget(s.boxRefForDeleteTest())))
        assertTrue(s.deleteSelection())
        assertEquals(listOf(keepName), s.doc.layers.map { it.name }, "deleting the source removes its controller and generated children")
        s.undo()
        assertTrue(s.doc.layers.any { it.name == "Fx: Fake 3D Controller" })
        assertTrue(s.doc.layers.any { it.name == "box" })
    }

    @Test fun nodeEditingFlowOnConvertedRectangle() {
        val s = session(); val t = s.addRect(256.0, 256.0, 100.0, 60.0)!!
        s.select(listOf(ShapeTarget(ShapeRef(t.layer, listOf(0)))))
        assertNull(s.pathShape()); assertNotNull(s.convertibleShape())
        assertTrue(s.convertToPath())
        val ref = s.pathShape()!!
        val b = s.pathBezier(ref)!!; assertEquals(4, b.count)   // four straight sides, no rounding
        assertTrue(s.structuralPathEdit(ref, "Insert") { PathOps.insert(it, 0, 0.5) })
        assertEquals(5, s.pathBezier(ref)!!.count)
        s.edit("Move node") { s.writePath(ref, PathOps.moveVertex(s.pathBezier(ref)!!, 0, 400.0, 0.0)) }
        near(400.0, s.pathBezier(ref)!!.v[0])
        s.undo(); assertNotEquals(400.0, s.pathBezier(ref)!!.v[0])
    }

    @Test fun starAndPolygonPointSettingsRebuildArtworkImmediatelyAndAreUndoable() {
        val s = session()
        val star = s.addStar(256.0, 256.0, 60.0, points = 5)!!
        val starPath = ShapeRef(star.layer, listOf(0, 0))
        assertEquals(10, s.pathBezier(starPath)!!.count)
        assertTrue(s.setRegularShapePoints(LayerTarget(star.layer), 9, star = true))
        assertEquals(18, s.pathBezier(starPath)!!.count, "star point changes must rebuild the existing artwork immediately")
        s.undo()
        assertEquals(10, s.pathBezier(starPath)!!.count, "undo restores the original star contour")
        s.redo()
        assertEquals(18, s.pathBezier(starPath)!!.count, "redo restores the updated star contour")

        val polygon = s.addPolygon(400.0, 256.0, 50.0, points = 6)!!
        val polygonPath = ShapeRef(polygon.layer, listOf(0, 0))
        assertEquals(6, s.pathBezier(polygonPath)!!.count)
        assertTrue(s.setRegularShapePoints(LayerTarget(polygon.layer), 11, star = false))
        assertEquals(11, s.pathBezier(polygonPath)!!.count, "polygon side changes must rebuild the existing artwork immediately")
    }

    @Test fun keyframeWorkflow() {
        val s = session(); val t = s.addStar(256.0, 256.0, 60.0)!!
        s.frame = 0.0
        val pos = s.animatedProps(t).first { it.key == "p" && it.depth == 0 }
        s.addKeyframe(pos)
        s.frame = 60.0; s.setPosition(t, 400.0, 100.0)       // auto-key at frame 60
        assertEquals(listOf(0.0, 60.0), KeyframeOps.times(pos.prop))
        s.frame = 30.0; near(328.0, s.transformOf(t)!!.x, 0.01)
        s.setInterpolation(pos, 0, Interp.HOLD); near(256.0, s.transformOf(t)!!.x, 0.01)
        s.removeKeyframe(pos, 1); s.removeKeyframe(pos, 0)
        assertFalse(pos.isAnimated)
        assertTrue(s.animatedProps(t).any { it.key == "c" && it.kind == PropKind.COLOR })
    }

    @Test fun batchKeyframeDeletionIsUndoableAndKeepsRemainingFrames() {
        val s = session(); val t = s.addStar(256.0, 256.0, 60.0)!!
        val pos = s.animatedProps(t).first { it.key == "p" && it.depth == 0 }
        listOf(0.0, 10.0, 20.0).forEach { frame -> s.frame = frame; s.addKeyframe(pos) }
        assertEquals(listOf(0.0, 10.0, 20.0), KeyframeOps.times(pos.prop))
        s.beginGesture("Batch delete")
        s.removeKeyframes(pos, listOf(0, 2))
        s.endGesture()
        assertEquals(listOf(10.0), KeyframeOps.times(pos.prop))
        s.undo()
        val restored = s.animatedProps(t).first { it.key == "p" && it.depth == 0 }
        assertEquals(listOf(0.0, 10.0, 20.0), KeyframeOps.times(restored.prop))
        s.redo()
        val redone = s.animatedProps(t).first { it.key == "p" && it.depth == 0 }
        assertEquals(listOf(10.0), KeyframeOps.times(redone.prop))
    }

    @Test fun svgAndFreeformAndGrouping() {
        val s = session()
        val r = s.addSvg("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 10 10"><rect width="10" height="10" fill="red"/><circle cx="5" cy="5" r="3" fill="blue"/></svg>""")!!
        assertEquals(2, r.groups.size); assertEquals(1, s.doc.layers.size)
        val path = ir.sina.tgsstudio.renderer.Bezier(false, doubleArrayOf(10.0, 10.0, 80.0, 40.0, 150.0, 20.0), DoubleArray(6), DoubleArray(6))
        assertNotNull(s.addFreeform(path, filled = false)); assertEquals(2, s.doc.layers.size)
        val ref = LayerRef(null, s.doc.layers.indexOfFirst { it.name == "SVG" })
        s.select(listOf(ShapeTarget(ShapeRef(ref, listOf(0))), ShapeTarget(ShapeRef(ref, listOf(1)))))
        assertTrue(s.groupSelection() is OpResult.Ok)
        assertEquals(1, s.index.layerRaw(ref)!!.arr("shapes")!!.items.size)
        s.undo(); assertEquals(2, s.index.layerRaw(ref)!!.arr("shapes")!!.items.size)
    }

    @Test fun importsTgsAsEditablePrecomposition() {
        val imported = Creator.blankDocument("Sticker")
        val artwork = Creator.group(
            "Artwork",
            Creator.pathItem(
                ir.sina.tgsstudio.renderer.Bezier(
                    true,
                    doubleArrayOf(0.0, 0.0, 20.0, 0.0, 20.0, 20.0),
                    DoubleArray(6),
                    DoubleArray(6),
                ),
            ),
        )
        val stickerLayer = Creator.shapeLayer(imported, imported.root.arr("layers"), "Sticker artwork", 256.0, 256.0, artwork)
        imported.root.arr("layers")!!.items.add(stickerLayer)

        val host = session()
        val layer = host.addTgsComposition(imported)!!
        assertEquals(1, host.doc.precomps.size)
        assertEquals(0, host.doc.layers.single().type.code)
        assertEquals(layer.layer, LayerRef(null, 0))
        assertEquals(1, host.doc.precomps.single().layers.size)
        assertTrue(host.doc.precomps.single().id!!.startsWith("import_"))
    }

    @Test fun importedTgsPrecompUsesSourceCenterAsAnchor() {
        val imported = Creator.blankDocument("Non-square sticker")
        imported.root.putInt("w", 400)
        imported.root.putInt("h", 200)

        val host = session() // 512 x 512 host composition
        val target = host.addTgsComposition(imported)!!
        val transform = host.index.layerRaw(target.layer)!!.obj("ks")!!

        // Keep the source composition centered in the host instead of shifting its
        // top-left origin to the host center (which can make the preview fully transparent).
        assertEquals(staticProp(200.0, 100.0, 0.0), transform.obj("a"))
        assertEquals(staticProp(256.0, 256.0, 0.0), transform.obj("p"))
        assertEquals(staticProp(128.0, 128.0, 100.0), transform.obj("s"))
    }

    @Test fun importedTgsMapsSourceFpsAndNonZeroInPointToHostTimeline() {
        val imported = Creator.blankDocument("Timed sticker", frameRate = 30.0)
        imported.root.putInt("ip", 12)
        imported.root.putInt("op", 72)
        val sourceLayer = Creator.shapeLayer(
            imported, imported.root.arr("layers"), "Source artwork", 256.0, 256.0,
            Creator.group("Artwork", Creator.rectItem(40.0, 40.0)),
        ).also { it.putInt("ip", 12); it.putInt("op", 72) }
        imported.root.arr("layers")!!.items.add(sourceLayer)

        val host = session() // 60 FPS, in=0, out=180
        val target = host.addTgsComposition(imported)!!
        val layer = host.index.layerRaw(target.layer)!!

        // 30 source frames per second in a 60 FPS host means 2 host frames per source frame.
        assertEquals(2.0, layer.double("sr"))
        assertEquals(-24.0, layer.double("st"))
        assertEquals(0.0, layer.double("ip"))
        assertEquals(120.0, layer.double("op"))

        val precomp = host.doc.precomps.single()
        assertEquals(12.0, precomp.layers.single().inPoint)
        assertEquals(72.0, precomp.layers.single().outPoint)

        // The native export scene must render the imported layer at host frame 0,
        // then stop drawing it exactly at its mapped host out-point.
        assertTrue(SceneBuilder(host.doc).build(0.0).layers.single().children.isNotEmpty())
        assertTrue(SceneBuilder(host.doc).build(120.0).layers.isEmpty())
    }

    @Test fun reusesIdenticalEmbeddedImagesAcrossImportedTgsCompositions() {
        fun importedSticker(name: String): ir.sina.tgsstudio.document.LottieDocument {
            val d = Creator.blankDocument(name)
            d.root["assets"] = ir.sina.tgsstudio.document.json.JsonParser.parse(
                """[{"id":"image_0","w":1,"h":1,"u":"","p":"data:image/png;base64,AAAA","e":1}]"""
            ) as ir.sina.tgsstudio.document.json.JsonArr
            return d
        }
        val host = session()
        host.addTgsComposition(importedSticker("A"))
        host.addTgsComposition(importedSticker("B"))
        val assets = host.doc.root.arr("assets")!!.items.filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>()
        assertEquals(1, assets.count { it.arr("layers") == null && it.string("p") == "data:image/png;base64,AAAA" })
        assertEquals(2, assets.count { it.arr("layers") != null })
    }

    @Test fun replacesPathGeometryAcrossProjectScopesAndKeepsDestinationStyling() {
        val doc = Creator.blankDocument("Paths")
        val first = ir.sina.tgsstudio.renderer.Bezier(false, doubleArrayOf(0.0, 0.0, 10.0, 0.0), DoubleArray(4), DoubleArray(4))
        val second = ir.sina.tgsstudio.renderer.Bezier(true, doubleArrayOf(0.0, 0.0, 30.0, 0.0, 30.0, 30.0), DoubleArray(6), DoubleArray(6))
        val destination = Creator.shapeLayer(doc, doc.root.arr("layers"), "Destination", 100.0, 100.0,
            Creator.group("Destination group", Creator.pathItem(first, "Destination path"), Creator.fill(ir.sina.tgsstudio.renderer.Rgba(1.0, 0.0, 0.0, 1.0))))
        val source = Creator.shapeLayer(doc, doc.root.arr("layers"), "Source", 200.0, 200.0,
            Creator.group("Source group", Creator.pathItem(second, "Source path"), Creator.fill(ir.sina.tgsstudio.renderer.Rgba(0.0, 0.0, 1.0, 1.0))))
        Creator.insertLayer(doc, null, destination)
        Creator.insertLayer(doc, null, source)
        val session = EditorSession(doc)
        val targetRef = ShapeRef(LayerRef(null, 1), listOf(0, 0))
        val sourceRef = ShapeRef(LayerRef(null, 0), listOf(0, 0))
        val destinationFillBefore = session.index.shapeRaw(ShapeRef(targetRef.layer, listOf(0, 1)))!!.obj("c")!!.toString()

        assertTrue(session.replacePathGeometry(targetRef, sourceRef))
        assertEquals("Destination path", session.index.shapeRaw(targetRef)!!.string("nm"))
        assertEquals(session.index.shapeRaw(sourceRef)!!.obj("ks"), session.index.shapeRaw(targetRef)!!.obj("ks"))
        assertEquals(destinationFillBefore, session.index.shapeRaw(ShapeRef(targetRef.layer, listOf(0, 1)))!!.obj("c")!!.toString())
        session.undo()
        assertNotEquals(session.index.shapeRaw(sourceRef)!!.obj("ks"), session.index.shapeRaw(targetRef)!!.obj("ks"))
    }

    @Test fun replacesOnePathWithMultipleSvgPathsAndKeepsDestinationPaint() {
        val doc = Creator.blankDocument("Multiple SVG paths")
        val original = ir.sina.tgsstudio.renderer.Bezier(false, doubleArrayOf(0.0, 0.0, 12.0, 0.0), DoubleArray(4), DoubleArray(4))
        val first = ir.sina.tgsstudio.renderer.Bezier(true, doubleArrayOf(0.0, 0.0, 20.0, 0.0, 20.0, 20.0), DoubleArray(6), DoubleArray(6))
        val second = ir.sina.tgsstudio.renderer.Bezier(true, doubleArrayOf(30.0, 30.0, 50.0, 30.0, 50.0, 50.0), DoubleArray(6), DoubleArray(6))
        val layer = Creator.shapeLayer(doc, doc.root.arr("layers"), "Destination", 128.0, 128.0,
            Creator.group("Destination group", Creator.pathItem(original, "Keep this name"), Creator.fill(Rgba(1.0, 0.0, 0.0, 1.0))))
        Creator.insertLayer(doc, null, layer)
        val session = EditorSession(doc)
        val target = ShapeRef(LayerRef(null, 0), listOf(0, 0))
        val firstGeometry = Creator.pathItem(first, "SVG first").obj("ks")!!
        val secondGeometry = Creator.pathItem(second, "SVG second").obj("ks")!!
        val fillBefore = session.index.shapeRaw(ShapeRef(target.layer, listOf(0, 1)))!!.obj("c")!!.toString()

        assertTrue(session.replacePathGeometries(target, listOf("SVG first" to firstGeometry, "SVG second" to secondGeometry)))
        assertEquals(4, session.index.shapeArray(target)!!.items.size)
        assertEquals("Keep this name", session.index.shapeRaw(target)!!.string("nm"))
        assertEquals("SVG second", session.index.shapeRaw(ShapeRef(target.layer, listOf(0, 1)))!!.string("nm"))
        assertEquals(fillBefore, session.index.shapeRaw(ShapeRef(target.layer, listOf(0, 2)))!!.obj("c")!!.toString())
        session.undo()
        assertEquals(3, session.index.shapeArray(target)!!.items.size)
    }

    @Test fun copyAndPasteLayerIncludesNestedChildrenAndRemapsParentIds() {
        val doc = Creator.blankDocument("Layer clipboard")
        val root = Creator.shapeLayer(doc, doc.root.arr("layers"), "Root", 100.0, 100.0, Creator.group("Root group", Creator.rectItem(40.0, 40.0)))
        val child = Creator.shapeLayer(doc, doc.root.arr("layers"), "Child", 160.0, 160.0, Creator.group("Child group", Creator.ellipseItem(20.0, 20.0)))
        Creator.insertLayer(doc, null, root)
        Creator.insertLayer(doc, null, child)
        val session = EditorSession(doc)
        val rootRef = LayerRef(null, 0)
        val childRef = LayerRef(null, 1)
        assertTrue(session.setParent(listOf(childRef), rootRef).refused == null)

        assertTrue(session.copyLayer(rootRef))
        assertTrue(session.canPasteLayer(rootRef))
        val pasted = session.pasteLayerAbove(rootRef)!!
        assertEquals(4, session.doc.layers.size)
        val pastedChild = LayerRef(null, pasted.index + 1)
        assertEquals(pasted, session.parentOf(pastedChild))
        assertNotEquals(session.index.layerRaw(LayerRef(null, 2))!!.int("ind"), session.index.layerRaw(pasted)!!.int("ind"))
        assertNotEquals(session.index.layerRaw(LayerRef(null, 3))!!.int("ind"), session.index.layerRaw(pastedChild)!!.int("ind"))
        session.undo()
        assertEquals(2, session.doc.layers.size)
    }

    @Test fun copyAndPasteNestedLayerAsChildUsesNewParentAndKeepsDescendants() {
        val doc = Creator.blankDocument("Nested layer clipboard")
        val layers = doc.root.arr("layers")
        val parentA = Creator.shapeLayer(doc, layers, "Parent A", 100.0, 100.0, Creator.group("A", Creator.rectItem(20.0, 20.0)))
        Creator.insertLayer(doc, null, parentA)
        val parentB = Creator.shapeLayer(doc, layers, "Parent B", 140.0, 140.0, Creator.group("B", Creator.ellipseItem(20.0, 20.0)))
        Creator.insertLayer(doc, null, parentB)
        val child = Creator.shapeLayer(doc, layers, "Child", 160.0, 160.0, Creator.group("Child", Creator.ellipseItem(12.0, 12.0)))
        Creator.insertLayer(doc, null, child)
        val grandchild = Creator.shapeLayer(doc, layers, "Grandchild", 180.0, 180.0, Creator.group("Grandchild", Creator.rectItem(8.0, 8.0)))
        Creator.insertLayer(doc, null, grandchild)
        val session = EditorSession(doc)
        // insertLayer inserts at the top, so document order is the reverse of insertion order.
        val parentARef = LayerRef(null, 3)
        val parentBRef = LayerRef(null, 2)
        val childRef = LayerRef(null, 1)
        val grandchildRef = LayerRef(null, 0)
        assertTrue(session.setParent(listOf(childRef), parentARef).refused == null)
        assertTrue(session.setParent(listOf(grandchildRef), childRef).refused == null)

        assertTrue(session.copyLayer(childRef))
        val pasted = session.pasteLayerAsChild(parentBRef)!!
        val pastedGrandchild = LayerRef(null, pasted.index - 1)
        assertEquals(parentBRef, session.parentOf(pasted))
        assertEquals(pasted, session.parentOf(pastedGrandchild))
        assertEquals("Child copy", session.index.layerRaw(pasted)!!.string("nm"))
        assertEquals("Grandchild", session.index.layerRaw(pastedGrandchild)!!.string("nm"))
        assertEquals(6, session.doc.layers.size)
        session.undo()
        assertEquals(4, session.doc.layers.size)
    }

    @Test fun replacesPathGeometryFromExternalSvgAndKeepsDestinationAppearance() {
        val doc = Creator.blankDocument("External SVG path")
        val original = ir.sina.tgsstudio.renderer.Bezier(false, doubleArrayOf(0.0, 0.0, 12.0, 0.0), DoubleArray(4), DoubleArray(4))
        val imported = ir.sina.tgsstudio.renderer.Bezier(true, doubleArrayOf(0.0, 0.0, 24.0, 0.0, 24.0, 24.0), DoubleArray(6), DoubleArray(6))
        val layer = Creator.shapeLayer(doc, doc.root.arr("layers"), "Destination", 128.0, 128.0,
            Creator.group("Destination group", Creator.pathItem(original, "Keep this name"), Creator.fill(Rgba(1.0, 0.0, 0.0, 1.0))))
        Creator.insertLayer(doc, null, layer)
        val session = EditorSession(doc)
        val target = ShapeRef(LayerRef(null, 0), listOf(0, 0))
        val incomingGeometry = Creator.pathItem(imported, "Imported SVG path").obj("ks")!!
        val fillBefore = session.index.shapeRaw(ShapeRef(target.layer, listOf(0, 1)))!!.obj("c")!!.toString()

        assertTrue(session.replacePathGeometry(target, incomingGeometry))
        assertEquals("Keep this name", session.index.shapeRaw(target)!!.string("nm"))
        assertEquals(incomingGeometry, session.index.shapeRaw(target)!!.obj("ks"))
        assertEquals(fillBefore, session.index.shapeRaw(ShapeRef(target.layer, listOf(0, 1)))!!.obj("c")!!.toString())
        session.undo()
        assertNotEquals(incomingGeometry, session.index.shapeRaw(target)!!.obj("ks"))
    }

    @Test fun everythingSurvivesTgsRoundTrip() {
        val s = session(); s.addRect(100.0, 100.0, 40.0, 40.0); s.addStar(300.0, 300.0, 50.0)
        val bytes = ir.sina.tgsstudio.parser.TgsCodec.writeTgs(s.doc)
        val back = ir.sina.tgsstudio.parser.TgsCodec.read(bytes)
        assertEquals(s.doc.root, back.root)
    }

    @Test fun rectangleCornerRadiiConvertToEditableStandardBezierPath() {
        val s = session()
        val ref = s.addRect(120.0, 100.0, 100.0, 60.0)!!
        val target = LayerTarget(ref.layer)
        val radii = doubleArrayOf(5.0, 10.0, 15.0, 20.0)
        s.setRectangleCornerRadii(target, radii)
        assertContentEquals(radii, s.rectangleCornerRadii(target)!!)
        val group = s.index.layerRaw(ref.layer)!!.arr("shapes")!!.items.filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>().first()
        val path = group.arr("it")!!.items.filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>().first { it.string("appCornerRect") == "1" }
        assertEquals("sh", path.string("ty"))
        assertTrue(path.obj("ks") != null)
    }

    @Test fun polygonRoundnessUsesNativeLottieRoundCornersModifier() {
        val s = session()
        val ref = s.addPolygon(120.0, 100.0, 50.0, points = 6)!!
        val target = LayerTarget(ref.layer)
        s.setShapeRoundness(target, 12.0)
        assertEquals(12.0, s.shapeRoundness(target), 1e-6)
        val group = s.index.layerRaw(ref.layer)!!.arr("shapes")!!.items.filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>().first()
        assertTrue(group.arr("it")!!.items.filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>().any { it.string("ty") == "rd" })
    }

    @Test fun strokeAlignmentIsPersistedAndPassedToRenderer() {
        val s = session()
        val ref = s.addRect(100.0, 100.0, 80.0, 60.0)!!
        val target = LayerTarget(ref.layer)
        s.setStrokeWidth(target, 8.0)
        s.setStrokeAlignment(target, 2)
        assertEquals(2, s.strokeAlignment(target))
        val rendered = s.scene().layers.flatMap { it.items }.first { it.stroke != null }.stroke!!
        assertEquals(2, rendered.alignment)
    }

    @Test fun selectingParentAndChildMovesTheHierarchyOnlyOnce() {
        val s = session()
        val child = s.addRect(80.0, 80.0, 30.0, 30.0)!!
        s.rename(child, "child")
        val parent = s.addRect(140.0, 140.0, 40.0, 40.0)!!
        s.rename(parent, "parent")
        fun ref(name: String) = LayerRef(null, s.doc.layers.indexOfFirst { it.name == name })
        val childRef = ref("child")
        val parentRef = ref("parent")
        assertNull(s.setParent(listOf(childRef), parentRef, keepPosition = false).refused)
        s.select(listOf(LayerTarget(parentRef), LayerTarget(childRef)))
        val before = Hit.bounds(s.scene(), parentRef)!!
        val beforeChild = Hit.bounds(s.scene(), childRef)!!
        s.beginGesture("Move selected hierarchy")
        s.dragBy(12.0, 0.0)
        s.endGesture()
        val after = Hit.bounds(s.scene(), parentRef)!!
        val afterChild = Hit.bounds(s.scene(), childRef)!!
        assertEquals(12.0, after.centerX - before.centerX, 0.001)
        assertEquals(12.0, afterChild.centerX - beforeChild.centerX, 0.001)
    }

    @Test fun editableTextSourceCanBeReopenedUpdatedAndConvertedToShapes() {
        val s = session()
        val path = Bezier(true, doubleArrayOf(0.0, 0.0, 20.0, 0.0, 20.0, 20.0, 0.0, 20.0), DoubleArray(8), DoubleArray(8))
        val layer = s.addOutlinedText(
            listOf(path), 1.0, Rgba(1.0, 1.0, 1.0, 1.0), "Hello",
            sourceText = "Hello", fontSize = 48.0, lineSpacing = 1.2, bold = true,
            fontWeight = 500, tracking = 2.5, alignment = 1,
        )!!
        val target = ShapeTarget(ShapeRef(layer.layer, listOf(0)))
        assertEquals("Hello", s.index.shapeRaw(target.ref)?.string("sinaText"))
        assertEquals(500, s.index.shapeRaw(target.ref)?.int("sinaTextWeight"))
        assertEquals(2.5, s.index.shapeRaw(target.ref)?.double("sinaTextTracking") ?: 0.0, 0.001)
        assertEquals(1, s.index.shapeRaw(target.ref)?.int("sinaTextAlignment"))
        assertTrue(s.replaceOutlinedText(
            target, listOf(path), 1.2, Rgba(0.2, 0.8, 1.0, 1.0), "World",
            "World", 64.0, 1.0, null, false, true, 900, -1.25, 2,
        ))
        val updated = s.index.shapeRaw(target.ref)!!
        assertEquals("World", updated.string("sinaText"))
        assertEquals(64.0, updated.double("sinaTextSize"))
        assertEquals(900, updated.int("sinaTextWeight"))
        assertEquals(-1.25, updated.double("sinaTextTracking") ?: 0.0, 0.001)
        assertEquals(2, updated.int("sinaTextAlignment"))
        assertTrue(s.convertEditableTextToShapes(target))
        val converted = s.index.shapeRaw(target.ref)
        assertNull(converted?.string("sinaText"))
        assertNull(converted?.int("sinaTextWeight"))
        assertNull(converted?.double("sinaTextTracking"))
        assertNull(converted?.int("sinaTextAlignment"))
    }

    @Test fun convertingImportedLiveTextLayerCreatesEditableShapesAndIsUndoable() {
        val s = session()
        val layer = JsonParser.parse(
            """{"ddd":0,"ind":1,"ty":5,"nm":"Live Persian text","ip":0,"op":90,"st":0,
              "ks":{"a":{"a":0,"k":[0,0,0]},"p":{"a":0,"k":[256,256,0]},"s":{"a":0,"k":[100,100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
              "t":{"d":{"k":[{"s":{"t":"سلام","f":"Roboto","s":120,"j":2,"lh":140,"fc":[1,1,1],"fa":1,"sz":[512,0]}}]}}}"""
        ) as ir.sina.tgsstudio.document.json.JsonObj
        s.edit("Add imported live text") { s.doc.root.arr("layers")!!.items.add(layer) }
        val ref = LayerRef(null, 0)
        val originalTransform = s.index.layerRaw(ref)!!.obj("ks").toString()
        val path = Bezier(true, doubleArrayOf(0.0, 0.0, 40.0, 0.0, 40.0, 40.0, 0.0, 40.0), DoubleArray(8), DoubleArray(8))
        assertTrue(s.convertLiveTextLayerToShapes(ref, listOf(path), Rgba(1.0, 1.0, 1.0, 1.0), Rgba(0.1, 0.2, 0.3, 1.0), 2.5))
        val converted = s.index.layerRaw(ref)!!
        assertEquals(4, converted.int("ty"))
        assertEquals("Live Persian text", converted.string("nm"))
        assertEquals(originalTransform, converted.obj("ks").toString())
        assertNull(converted.obj("t"))
        val group = converted.arr("shapes")!!.items.filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>().single()
        val items = group.arr("it")!!.items.filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>()
        assertTrue(items.any { it.string("ty") == "sh" })
        assertTrue(items.any { it.string("ty") == "fl" })
        assertTrue(items.any { it.string("ty") == "st" })
        s.undo()
        assertEquals(5, s.index.layerRaw(ref)!!.int("ty"))
    }


    @Test
    fun emptyLiveTextOutlineConversionKeepsOriginalLayerUnchanged() {
        val s = session()
        val layer = JsonParser.parse(
            """{"ddd":0,"ind":1,"ty":5,"nm":"Live text","ip":0,"op":90,"st":0,
              "ks":{"a":{"a":0,"k":[0,0,0]},"p":{"a":0,"k":[256,256,0]},"s":{"a":0,"k":[100,100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
              "t":{"d":{"k":[{"s":{"t":"سلام","f":"Roboto","s":120,"j":2,"lh":140,"fc":[1,1,1],"fa":1,"sz":[512,0]}}]}}}"""
        ) as ir.sina.tgsstudio.document.json.JsonObj
        s.edit("Add source live text") { s.doc.root.arr("layers")!!.items.add(layer) }
        val ref = LayerRef(null, 0)
        val before = s.index.layerRaw(ref)!!.toString()

        assertFalse(s.convertLiveTextLayerToShapes(ref, emptyList(), Rgba(1.0, 1.0, 1.0, 1.0)))
        assertEquals(5, s.index.layerRaw(ref)!!.int("ty"))
        assertNotNull(s.index.layerRaw(ref)!!.obj("t"))
        assertEquals(before, s.index.layerRaw(ref)!!.toString())
    }

    @Test
    fun liveTextConversionRetainsMultipleGlyphContoursForCounters() {
        val s = session()
        val layer = JsonParser.parse(
            """{"ddd":0,"ind":1,"ty":5,"nm":"Counter text","ip":0,"op":90,"st":0,
              "ks":{"a":{"a":0,"k":[0,0,0]},"p":{"a":0,"k":[256,256,0]},"s":{"a":0,"k":[100,100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
              "t":{"d":{"k":[{"s":{"t":"O","f":"Roboto","s":120,"j":2,"lh":140,"fc":[1,1,1],"fa":1,"sz":[512,0]}}]}}}"""
        ) as ir.sina.tgsstudio.document.json.JsonObj
        s.edit("Add counter text") { s.doc.root.arr("layers")!!.items.add(layer) }
        val ref = LayerRef(null, 0)
        val outer = Bezier(true, doubleArrayOf(0.0, 0.0, 40.0, 0.0, 40.0, 40.0, 0.0, 40.0), DoubleArray(8), DoubleArray(8))
        // Reverse winding for the inner contour so a non-zero fill preserves the glyph counter.
        val inner = Bezier(true, doubleArrayOf(10.0, 10.0, 10.0, 30.0, 30.0, 30.0, 30.0, 10.0), DoubleArray(8), DoubleArray(8))

        assertTrue(s.convertLiveTextLayerToShapes(ref, listOf(outer, inner), Rgba(1.0, 1.0, 1.0, 1.0)))
        val group = s.index.layerRaw(ref)!!.arr("shapes")!!.items.filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>().single()
        val items = group.arr("it")!!.items.filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>()
        assertEquals(2, items.count { it.string("ty") == "sh" })
        assertTrue(items.any { it.string("ty") == "fl" })
    }

    @Test fun alignSelectionToSelectionMovesObjectsToCombinedSelectionEdges() {
        val s = session()
        s.addRect(80.0, 100.0, 40.0, 40.0)!!
        s.addRect(220.0, 160.0, 60.0, 50.0)!!
        val left = LayerTarget(LayerRef(null, 1))
        val right = LayerTarget(LayerRef(null, 0))
        s.select(listOf(left, right))
        val before = s.selectionBox()!!
        assertTrue(s.alignSelectionToSelection(horizontal = "left"))
        val afterLeft = Hit.bounds(s.scene(), left.layer)!!
        val afterRight = Hit.bounds(s.scene(), right.layer)!!
        assertEquals(before.minX, afterLeft.minX, 0.001)
        assertEquals(before.minX, afterRight.minX, 0.001)
        assertEquals(2, s.selection.size)
    }

    @Test fun alignmentToSelectionIsUndoableAndDistributionRequiresThreeTargets() {
        val s = session()
        s.addRect(50.0, 50.0, 20.0, 20.0)!!
        s.addRect(120.0, 80.0, 20.0, 20.0)!!
        val a = LayerTarget(LayerRef(null, 1))
        val b = LayerTarget(LayerRef(null, 0))
        s.select(listOf(a, b))
        val original = s.transformOf(b)!!.y
        assertTrue(s.alignSelectionToSelection(vertical = "top"))
        s.undo()
        assertEquals(original, s.transformOf(b)!!.y, 0.001)
        assertFalse(s.distributeSelectionHorizontally())
    }
    @Test
    fun selectionBoundsIncludeParentLinkedDescendantsInsideNestedPrecompositions() {
        val s = session()
        val asset = JsonParser.parse(
            """{"id":"nested","w":512,"h":512,"layers":[
              {"ddd":0,"ind":1,"ty":3,"nm":"Nested null parent","ip":0,"op":90,"st":0,
               "ks":{"a":{"a":0,"k":[0,0,0]},"p":{"a":0,"k":[0,0,0]},"s":{"a":0,"k":[100,100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}},
              {"ddd":0,"ind":2,"ty":4,"nm":"Nested child shape","parent":1,"ip":0,"op":90,"st":0,
               "ks":{"a":{"a":0,"k":[0,0,0]},"p":{"a":0,"k":[200,180,0]},"s":{"a":0,"k":[100,100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
               "shapes":[
                 {"ty":"rc","d":1,"s":{"a":0,"k":[80,60]},"p":{"a":0,"k":[0,0]},"r":{"a":0,"k":0}},
                 {"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100},"r":1},
                 {"ty":"tr","p":{"a":0,"k":[0,0]},"a":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}
               ]}
            ]}"""
        ) as ir.sina.tgsstudio.document.json.JsonObj
        s.doc.root.arr("assets")!!.items.add(asset)
        val rootPrecomp = JsonParser.parse(
            """{"ddd":0,"ind":1,"ty":0,"nm":"Nested composition","refId":"nested","ip":0,"op":90,"st":0,
               "ks":{"a":{"a":0,"k":[0,0,0]},"p":{"a":0,"k":[256,256,0]},"s":{"a":0,"k":[100,100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}}"""
        )
        s.doc.root.arr("layers")!!.items.add(rootPrecomp)

        val parent = LayerTarget(LayerRef("nested", 0))
        s.select(listOf(parent))
        val bounds = s.selectionBox()

        assertNotNull(bounds, "Selecting an empty parent in a nested precomp must outline its rendered descendants")
        assertTrue(bounds!!.width > 0.0 && bounds.height > 0.0)
    }

    @Test
    fun firstCanvasTapSelectsInnermostNestedShapeGroup() {
        val s = session()
        val inner = Creator.group(
            "Inner group",
            Creator.rectItem(100.0, 100.0),
            Creator.fill(Rgba(1.0, 0.0, 0.0, 1.0)),
        )
        val outer = Creator.group("Outer group", inner)
        val layer = Creator.shapeLayer(s.doc, s.doc.root.arr("layers"), "Nested artwork", 100.0, 100.0, outer)
        s.doc.root.arr("layers")!!.items.add(layer)

        s.tap(100.0, 100.0, 4.0, additive = false)

        assertEquals(
            ShapeTarget(ShapeRef(LayerRef(null, 0), listOf(0, 0))),
            s.selection.single(),
            "The first canvas tap must select the innermost editable group, not its layer parent",
        )
        // The parent remains independently selectable through the Layers panel.
        s.select(listOf(LayerTarget(LayerRef(null, 0))))
        assertEquals(LayerTarget(LayerRef(null, 0)), s.selection.single())
    }

}

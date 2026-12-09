package ir.sina.tgsstudio.editor

import ir.sina.tgsstudio.document.LayerRef
import ir.sina.tgsstudio.document.json.JsonObj
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MaskOpsTest {
    @Test fun createsMaskFromTopLevelPathAndUndoesIt() {
        val path = """{"ty":"sh","nm":"Mask path","ks":{"a":0,"k":{"c":true,"v":[[0,0],[100,0],[100,100],[0,100]],"i":[[0,0],[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0],[0,0]]}}}"""
        val doc = docOf("[${layerJson(1, "Masked", ks(), shapes = path)}]")
        val session = EditorSession(doc)
        val ref = LayerRef(null, 0)

        assertEquals(true, session.addMaskFromPath(ref, ir.sina.tgsstudio.document.ShapeRef(ref, listOf(0))))
        assertEquals(listOf(false), session.maskInversions(ref))
        session.undo()
        assertEquals(emptyList(), session.maskInversions(ref))
    }

    @Test fun layerBlendModeAndTrackMatteAreUndoable() {
        val top = layerJson(1, "Matte", ks())
        val bottom = layerJson(2, "Target", ks())
        val session = EditorSession(docOf("[$top,$bottom]"))
        val source = LayerRef(null, 0)
        val target = LayerRef(null, 1)

        session.setLayerBlendMode(target, 2)
        assertEquals(2, session.layerBlendMode(target))
        session.undo()
        assertEquals(0, session.layerBlendMode(target))

        assertEquals(true, session.setTrackMatte(target, source, 3))
        assertEquals(3, session.index.layerRaw(target)?.int("tt"))
        assertEquals(1, session.index.layerRaw(target)?.int("sinaMatteSourceInd"))
        assertEquals(1, session.index.layerRaw(source)?.int("td"))
        session.undo()
        assertEquals(null, session.index.layerRaw(target)?.int("tt"))
        assertEquals(null, session.index.layerRaw(source)?.int("td"))
    }

    @Test fun createsMultipleMasksFromMultipleSelectedPaths() {
        val pathA = """{"ty":"sh","nm":"A","ks":{"a":0,"k":{"c":true,"v":[[0,0],[20,0],[20,20]],"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]]}}}"""
        val pathB = """{"ty":"sh","nm":"B","ks":{"a":0,"k":{"c":true,"v":[[30,30],[50,30],[50,50]],"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]]}}}"""
        val ref = LayerRef(null, 0)
        val session = EditorSession(docOf("[${layerJson(1, "Masked", ks(), shapes = "$pathA,$pathB")}]"))
        assertEquals(true, session.addMasksFromPaths(ref, listOf(
            ir.sina.tgsstudio.document.ShapeRef(ref, listOf(0)),
            ir.sina.tgsstudio.document.ShapeRef(ref, listOf(1)),
        )))
        assertEquals(listOf(false, false), session.maskInversions(ref))
        session.undo()
        assertEquals(emptyList(), session.maskInversions(ref))
    }

    @Test fun createsMaskFromNestedShapeInAnotherLayer() {
        val path = """{"ty":"sh","nm":"Nested path","ks":{"a":0,"k":{"c":true,"v":[[0,0],[20,0],[20,20]],"i":[[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0]]}}}"""
        val group = """{"ty":"gr","nm":"Nested group","it":[$path,{"ty":"tr","p":{"a":0,"k":[12,8]},"a":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}]}"""
        val source = LayerRef(null, 0)
        val target = LayerRef(null, 1)
        val session = EditorSession(docOf("[" + layerJson(1, "Source", ks(), shapes = group) + "," + layerJson(2, "Target", ks()) + "]"))
        assertEquals(true, session.addMasksFromPaths(target, listOf(ir.sina.tgsstudio.document.ShapeRef(source, listOf(0, 0)))))
        assertEquals(listOf(false), session.maskInversions(target))
        assertEquals(0, session.index.layerRaw(target)?.arr("masksProperties")?.items?.firstOrNull()?.let { (it as? JsonObj)?.obj("pt")?.int("a") })
        session.undo()
        assertEquals(emptyList(), session.maskInversions(target))
    }

    @Test fun maskOperationModeIsUndoable() {
        val masks = """ ,"masksProperties":[{"mode":"a","inv":false}] """
        val session = EditorSession(docOf("[${layerJson(1, "Masked", ks(), extra = masks)}]"))
        val ref = LayerRef(null, 0)
        assertEquals(listOf("a"), session.maskModes(ref))
        session.setMaskMode(ref, 0, "s")
        assertEquals(listOf("s"), session.maskModes(ref))
        session.undo()
        assertEquals(listOf("a"), session.maskModes(ref))
    }

    @Test fun maskInversionAndRemovalAreUndoable() {
        val masks = """ ,"masksProperties":[{"mode":"a","inv":false},{"mode":"a","inv":true}] """
        val doc = docOf("[${layerJson(1, "Masked", ks(), extra = masks)}]")
        val session = EditorSession(doc)
        val ref = LayerRef(null, 0)

        assertEquals(listOf(false, true), session.maskInversions(ref))
        session.setMaskInverted(ref, 0, true)
        assertEquals(listOf(true, true), session.maskInversions(ref))
        session.undo()
        assertEquals(listOf(false, true), session.maskInversions(ref))

        session.removeMask(ref, 1)
        assertEquals(listOf(false), session.maskInversions(ref))
        session.undo()
        assertEquals(listOf(false, true), session.maskInversions(ref))
    }
    @Test fun maskControlsPersistAndAreUndoable() {
        val path = """{"ty":"sh","nm":"Mask path","ks":{"a":0,"k":{"c":true,"v":[[0,0],[100,0],[100,100],[0,100]],"i":[[0,0],[0,0],[0,0],[0,0]],"o":[[0,0],[0,0],[0,0],[0,0]]}}}"""
        val doc = docOf("[${layerJson(1, "Masked", ks(), shapes = path)}]")
        val session = EditorSession(doc)
        val ref = LayerRef(null, 0)
        assertEquals(true, session.addMaskFromPath(ref, ir.sina.tgsstudio.document.ShapeRef(ref, listOf(0))))

        session.setMaskOpacity(ref, 0, 0.4)
        session.setMaskFeather(ref, 0, 8.0, 12.0)
        session.setMaskExpansion(ref, 0, -3.0)
        session.setMaskEnabled(ref, 0, false)
        assertEquals(listOf(0.4), session.maskOpacities(ref))
        assertEquals(listOf(8.0 to 12.0), session.maskFeathers(ref))
        assertEquals(listOf(-3.0), session.maskExpansions(ref))
        assertEquals(listOf(false), session.maskEnabledStates(ref))

        session.undo()
        assertEquals(listOf(true), session.maskEnabledStates(ref))
        session.undo()
        assertEquals(listOf(0.0), session.maskExpansions(ref))
        session.undo()
        assertEquals(listOf(0.0 to 0.0), session.maskFeathers(ref))
        session.undo()
        assertEquals(listOf(1.0), session.maskOpacities(ref))
    }


    @Test fun deletingMovedMatteSourceDoesNotClearUnrelatedAdjacentMatte() {
        val source = layerJson(1, "Matte source", ks())
        val target = layerJson(2, "Matte target", ks())
        val unrelated = layerJson(3, "Unrelated target", ks(), extra = ""","tt":2""")
        val session = EditorSession(docOf("[$source,$target,$unrelated]"))
        assertEquals(true, session.setTrackMatte(LayerRef(null, 1), LayerRef(null, 0), 1))
        LayerOps.reorder(session.index, LayerRef(null, 1), 2)
        // The source is now followed by a different target with its own matte type.
        LayerOps.delete(session.index, LayerRef(null, 0))
        val remaining = session.doc.layers
        assertEquals(null, remaining.single { it.name == "Matte target" }.raw.int("tt"))
        assertEquals(2, remaining.single { it.name == "Unrelated target" }.raw.int("tt"))
    }



    @Test fun wipeMatteAppliesToEveryLayerBelowAndHidesTheController() {
        val source = layerJson(1, "Wipe Controller", ks())
        val first = layerJson(2, "First", ks())
        val second = layerJson(3, "Second", ks())
        val session = EditorSession(docOf("[$source,$first,$second]"))
        val controller = LayerRef(null, 0)

        assertEquals(2, session.applyWipeMatteToLayersBelow(controller, hideUnderMask = false))
        val controllerRaw = session.index.layerRaw(controller)!!
        assertEquals(true, controllerRaw.bool("hd"))
        assertEquals(1, session.doc.layers.single { it.name == "First" }.raw.int("tt"))
        assertEquals(1, session.doc.layers.single { it.name == "Second" }.raw.int("tt"))
        assertEquals(2, session.doc.layers.count { it.raw.int("td") == 1 })
        assertTrue(session.scene().layers.all { it.matte != null && !it.matte!!.inverted })

        // The duplicated matte sources inherit the controller transform through parenting.
        val before = session.scene().layers.map { it.matte!!.layer.matrix.e }
        TransformOps.translateDoc(session.index, LayerTarget(controller), session.frame, 24.0, 0.0)
        val after = session.scene().layers.map { it.matte!!.layer.matrix.e }
        assertEquals(before.size, after.size)
        after.zip(before).forEach { (a, b) -> assertEquals(24.0, a - b, 0.01) }

        assertEquals(2, session.removeWipeMatte(controller))
        assertEquals(null, session.index.layerRaw(controller)!!.bool("hd"))
        assertTrue(session.doc.layers.none { it.raw.fields.containsKey("sinaWipeMatteControllerInd") })
        assertTrue(session.doc.layers.filter { it.name == "First" || it.name == "Second" }.all { it.raw.int("tt") == null })
    }

    @Test fun maskHideUsesInvertedMatteForEveryLayerBelow() {
        val source = layerJson(1, "Mask Controller", ks())
        val first = layerJson(2, "First", ks())
        val second = layerJson(3, "Second", ks())
        val session = EditorSession(docOf("[$source,$first,$second]"))

        assertEquals(2, session.applyWipeMatteToLayersBelow(LayerRef(null, 0), hideUnderMask = true))
        assertTrue(session.scene().layers.all { it.matte?.inverted == true })
        assertTrue(session.doc.layers.filter { it.name == "First" || it.name == "Second" }.all { it.raw.int("tt") == 2 })
    }

}

package ir.sina.tgsstudio.editor

import ir.sina.tgsstudio.document.LayerRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SelectionStateTest {
    private fun session() = EditorSession(Creator.blankDocument("Selection"))

    @Test
    fun selectionModesAreConsistentAndPreserveInsertionOrder() {
        val session = session()
        session.addRect(80.0, 100.0, 30.0, 30.0)
        session.addEllipse(160.0, 100.0, 30.0, 30.0)
        val targets = session.doc.layers.indices.map { LayerTarget(LayerRef(null, it)) }
        val first = targets[0]
        val second = targets[1]

        session.select(first, SelectionMode.REPLACE)
        assertEquals(listOf(first), session.selection)

        session.select(second, SelectionMode.ADD)
        assertEquals(listOf(first, second), session.selection)

        session.select(first, SelectionMode.TOGGLE)
        assertEquals(listOf(second), session.selection)

        session.select(first, SelectionMode.ADD)
        assertEquals(listOf(second, first), session.selection)

        session.select(second, SelectionMode.REMOVE)
        assertEquals(listOf(first), session.selection)

        session.select(second, SelectionMode.TOGGLE)
        assertEquals(listOf(first, second), session.selection)
    }

    @Test
    fun selectionDropsDuplicatesAndRejectsStaleTargets() {
        val session = session()
        session.addRect(80.0, 100.0, 30.0, 30.0)
        session.addEllipse(160.0, 100.0, 30.0, 30.0)
        val targets = session.doc.layers.indices.map { LayerTarget(LayerRef(null, it)) }
        val first = targets[0]
        val second = targets[1]
        val stale = LayerTarget(LayerRef(null, 999))

        session.select(listOf(first, second, first))
        assertEquals(listOf(first, second), session.selection)

        session.select(stale, SelectionMode.ADD)
        assertEquals(listOf(first, second), session.selection)

        session.select(stale, SelectionMode.REPLACE)
        assertTrue(session.selection.isEmpty())
    }
}

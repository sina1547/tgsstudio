package ir.sina.tgsstudio.editor

import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.deepCopy

/**
 * Undo/redo by whole-document snapshots. Documents are small (a TGS is capped at 64 KB compressed),
 * so snapshots are simpler and safer than per-operation inverses: undo can never corrupt the document.
 * Drags use [begin]/[commit] so a whole gesture becomes one step.
 */
class History(private val root: JsonObj, private val limit: Int = 100) {
    private class Entry(val label: String, val snapshot: JsonObj)

    private val undoStack = ArrayDeque<Entry>()
    private val redoStack = ArrayDeque<Entry>()
    private var pending: Entry? = null
    private var pendingDepth: Int = 0

    /** Bumped on every change so observers know to re-read the document. */
    var revision: Int = 0
        private set

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val undoLabel: String? get() = undoStack.lastOrNull()?.label
    val redoLabel: String? get() = redoStack.lastOrNull()?.label
    val isGestureOpen: Boolean get() = pending != null

    fun begin(label: String) {
        if (pending == null) {
            pending = Entry(label, root.deepCopy() as JsonObj)
            pendingDepth = 1
        } else {
            // Nested gestures (for example a slider drag inside the tool-settings transaction)
            // must not commit the outer transaction when their pointer is released.
            pendingDepth++
        }
    }

    private fun commitPending() {
        val p = pending ?: return
        pending = null
        pendingDepth = 0
        if (p.snapshot == root) return // nothing changed
        undoStack.addLast(p)
        while (undoStack.size > limit) undoStack.removeFirst()
        redoStack.clear()
        revision++
    }

    fun commit() {
        if (pending == null) return
        if (pendingDepth > 1) {
            pendingDepth--
            return
        }
        commitPending()
    }

    /** Abandons the open gesture and restores the document to how it was at [begin]. */
    fun cancel() {
        val p = pending ?: return
        val changed = p.snapshot != root
        pending = null
        pendingDepth = 0
        restore(p.snapshot)
        if (changed) revision++
    }

    /** Runs [block] as one undoable step. If it throws, the document is restored and the exception rethrown. */
    fun <T> perform(label: String, block: () -> T): T {
        val nested = pending != null
        if (!nested) begin(label)
        try {
            val r = block()
            if (!nested) commit() else revision++
            return r
        } catch (e: Throwable) {
            if (!nested) cancel()
            throw e
        }
    }

    fun undo(): Boolean {
        if (pending != null) commitPending()
        val e = undoStack.removeLastOrNull() ?: return false
        redoStack.addLast(Entry(e.label, root.deepCopy() as JsonObj))
        restore(e.snapshot)
        revision++
        return true
    }

    fun redo(): Boolean {
        if (pending != null) commitPending()
        val e = redoStack.removeLastOrNull() ?: return false
        undoStack.addLast(Entry(e.label, root.deepCopy() as JsonObj))
        restore(e.snapshot)
        revision++
        return true
    }

    /** Replaces the contents of [root] in place so references to the root object stay valid. */
    private fun restore(snapshot: JsonObj) {
        root.fields.clear()
        root.fields.putAll(snapshot.fields)
    }

    fun clear() { undoStack.clear(); redoStack.clear(); pending = null; pendingDepth = 0; revision++ }
}

package ir.sina.tgsstudio.editor

import ir.sina.tgsstudio.document.json.JsonArr
import ir.sina.tgsstudio.document.json.JsonNum
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonStr
import ir.sina.tgsstudio.document.json.JsonValue
import ir.sina.tgsstudio.document.json.deepCopy

/**
 * Undo/redo by whole-document snapshots. Snapshot retention is memory-budgeted because imported
 * TGS documents can expand far beyond their compressed file size. Drags use begin/commit so a
 * whole gesture becomes one step.
 */
class History(private val root: JsonObj, private val limit: Int = 100) {
    private class Entry(val label: String, val snapshot: JsonObj?, val weight: Long)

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

    /**
     * Estimate retained heap cost without serializing the document (which would itself allocate a
     * second full JSON string). The estimate deliberately includes per-node/map/list overhead.
     */
    private fun estimateWeight(value: JsonValue): Long {
        val work = ArrayDeque<JsonValue>()
        work.addLast(value)
        var bytes = 0L
        while (work.isNotEmpty()) {
            when (val item = work.removeLast()) {
                is JsonObj -> {
                    bytes += 112L
                    item.fields.forEach { (key, child) ->
                        bytes += 40L + key.length * 2L
                        work.addLast(child)
                    }
                }
                is JsonArr -> {
                    bytes += 64L + item.items.size * 8L
                    item.items.forEach(work::addLast)
                }
                is JsonStr -> bytes += 40L + item.value.length * 2L
                is JsonNum -> bytes += 32L
                else -> bytes += 16L
            }
            if (bytes > MAX_SNAPSHOT_BYTES) return bytes
        }
        return bytes
    }

    private fun retainedWeight(): Long =
        undoStack.sumOf { it.weight } + redoStack.sumOf { it.weight } + (pending?.weight ?: 0L)

    private fun makeRoom(weight: Long) {
        while (undoStack.isNotEmpty() && retainedWeight() + weight > MAX_RETAINED_BYTES) {
            undoStack.removeFirst()
        }
        while (redoStack.isNotEmpty() && retainedWeight() + weight > MAX_RETAINED_BYTES) {
            redoStack.removeFirst()
        }
    }

    fun begin(label: String) {
        if (pending == null) {
            val weight = estimateWeight(root)
            // For exceptionally large documents, avoid cloning the whole tree just to create an
            // undo snapshot. The edit still proceeds; old snapshots are discarded to release heap.
            if (weight > MAX_SNAPSHOT_BYTES) {
                undoStack.clear()
                redoStack.clear()
                pending = Entry(label, null, 0L)
            } else {
                makeRoom(weight)
                redoStack.clear()
                pending = Entry(label, root.deepCopy() as JsonObj, weight)
            }
            pendingDepth = 1
        } else {
            pendingDepth++
        }
    }

    private fun commitPending() {
        val p = pending ?: return
        pending = null
        pendingDepth = 0
        if (p.snapshot == null) { revision++; return }
        if (p.snapshot == root) return
        undoStack.addLast(p)
        while (undoStack.size > limit || retainedWeight() > MAX_RETAINED_BYTES) undoStack.removeFirst()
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

    /** Abandons the open gesture and restores the document when a bounded snapshot exists. */
    fun cancel() {
        val p = pending ?: return
        val changed = p.snapshot != null && p.snapshot != root
        pending = null
        pendingDepth = 0
        p.snapshot?.let(::restore)
        if (changed) revision++
    }

    /** Runs [block] as one undoable step. If it throws, the document is restored when possible. */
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
        val currentWeight = estimateWeight(root)
        if (currentWeight <= MAX_SNAPSHOT_BYTES) redoStack.addLast(Entry(e.label, root.deepCopy() as JsonObj, currentWeight))
        restore(e.snapshot ?: return false)
        revision++
        return true
    }

    fun redo(): Boolean {
        if (pending != null) commitPending()
        val e = redoStack.removeLastOrNull() ?: return false
        val currentWeight = estimateWeight(root)
        if (currentWeight <= MAX_SNAPSHOT_BYTES) undoStack.addLast(Entry(e.label, root.deepCopy() as JsonObj, currentWeight))
        restore(e.snapshot ?: return false)
        revision++
        return true
    }

    /** Replaces the contents of [root] in place so references to the root object stay valid. */
    private fun restore(snapshot: JsonObj) {
        root.fields.clear()
        root.fields.putAll(snapshot.fields)
    }

    fun clear() { undoStack.clear(); redoStack.clear(); pending = null; pendingDepth = 0; revision++ }

    private companion object {
        // Conservative bounds: snapshot node overhead can be several times the compact JSON size.
        const val MAX_SNAPSHOT_BYTES = 4L * 1024L * 1024L
        const val MAX_RETAINED_BYTES = 8L * 1024L * 1024L
    }
}

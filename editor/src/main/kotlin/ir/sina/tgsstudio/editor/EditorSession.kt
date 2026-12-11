package ir.sina.tgsstudio.editor

import ir.sina.tgsstudio.document.DocIndex
import ir.sina.tgsstudio.document.LayerRef
import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.ShapeKind
import ir.sina.tgsstudio.document.json.JsonArr
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonParser
import ir.sina.tgsstudio.document.json.JsonValue
import ir.sina.tgsstudio.document.json.deepCopy
import ir.sina.tgsstudio.document.ShapeRef
import ir.sina.tgsstudio.renderer.Affine
import ir.sina.tgsstudio.renderer.Bezier
import ir.sina.tgsstudio.renderer.PropEval
import ir.sina.tgsstudio.renderer.Rgba
import ir.sina.tgsstudio.renderer.Scene
import ir.sina.tgsstudio.renderer.SceneBuilder

/**
 * The editing engine behind the UI: owns the document, undo history and selection. It has no Android or UI
 * dependency, so everything the editor does can be tested on the JVM. Every public mutator is one undo step
 * (or part of an open gesture).
 */
/** Timing of a write-on (Trim Paths) animation, in document frames. */
data class WriteOn(val startFrame: Double, val frames: Double, val easing: Easing = Easing.EASE_IN_OUT)

data class LayerTiming(val inPoint: Double, val outPoint: Double, val startTime: Double, val stretch: Double)

data class RasterFrameAsset(
    val name: String,
    val mime: String,
    val width: Int,
    val height: Int,
    val base64: String,
    val durationFrames: Int = 1,
)

class EditorSession(val doc: LottieDocument) {
    val history = History(doc.root)
    val index: DocIndex get() = DocIndex(doc)
    private val builder = SceneBuilder(doc)

    var frame: Double = doc.inPoint
    var selection: List<Target> = emptyList()
        private set
    /** Layers the user locked in the panel. Session-only (Lottie has no lock flag): keyed by scope and `ind`. */
    val locked = HashSet<Pair<String?, Int>>()
    /** Temporary, non-destructive solo visibility for composition-level timeline layers. */
    var soloLayers: Set<LayerRef> = emptySet()
        private set

    fun toggleSolo(ref: LayerRef) {
        if (index.layerRaw(ref) == null) return
        soloLayers = if (ref in soloLayers) soloLayers - ref else soloLayers + ref
        touch()
    }

    fun clearSolo() {
        if (soloLayers.isNotEmpty()) {
            soloLayers = emptySet()
            touch()
        }
    }

    private data class LayerClipboard(val scope: String?, val rootOffset: Int, val layers: List<JsonObj>)
    private var layerClipboard: LayerClipboard? = null

    private data class PropertySlot(val key: String, val depth: Int, val kind: PropKind, val occurrence: Int)
    private data class LayerPropertyValue(val slot: PropertySlot, val value: JsonObj)
    private var layerPropertyClipboard: List<LayerPropertyValue> = emptyList()

    private fun propertySlots(entries: List<PropEntry>): List<Pair<PropertySlot, PropEntry>> {
        val counts = HashMap<Triple<String, Int, PropKind>, Int>()
        return entries.map { entry ->
            val base = Triple(entry.key, entry.depth, entry.kind)
            val occurrence = counts[base] ?: 0
            counts[base] = occurrence + 1
            PropertySlot(entry.key, entry.depth, entry.kind, occurrence) to entry
        }
    }

    /** Copies every exposed Lottie layer/shape property, including static values and complete keyframe curves. */
    fun copyLayerProperties(ref: LayerRef): Int {
        if (index.layerRaw(ref) == null) return 0
        val entries = AnimatedProps.of(index, LayerTarget(ref))
        if (entries.isEmpty()) return 0
        layerPropertyClipboard = propertySlots(entries).map { (slot, entry) ->
            LayerPropertyValue(slot, entry.prop.deepCopy() as JsonObj)
        }
        return layerPropertyClipboard.size
    }

    fun canPasteLayerProperties(ref: LayerRef): Boolean {
        if (index.layerRaw(ref) == null || layerPropertyClipboard.isEmpty()) return false
        val available = propertySlots(AnimatedProps.of(index, LayerTarget(ref))).map { it.first }.toSet()
        return layerPropertyClipboard.any { it.slot in available }
    }

    /** Pastes matching property slots only; target layer identity, timing, parenting and artwork geometry remain intact. */
    fun pasteLayerProperties(ref: LayerRef): Int {
        if (index.layerRaw(ref) == null || layerPropertyClipboard.isEmpty()) return 0
        val destination = propertySlots(AnimatedProps.of(index, LayerTarget(ref))).toMap()
        val matches = layerPropertyClipboard.mapNotNull { source ->
            destination[source.slot]?.let { target -> source.value to target.prop }
        }
        if (matches.isEmpty()) return 0
        edit("Paste layer properties") {
            matches.forEach { (source, target) ->
                target.fields.clear()
                source.fields.forEach { (key, value) -> target[key] = value.deepCopy() }
            }
        }
        return matches.size
    }

    /** Copies a layer together with every nested child layer in its parent hierarchy. */
    fun copyLayer(ref: LayerRef): Boolean {
        if (index.layerRaw(ref) == null) return false
        val refs = (ParentOps.descendants(index, ref) + ref).sortedBy { it.index }
        val rootOffset = refs.indexOf(ref)
        val copies = refs.mapNotNull { index.layerRaw(it)?.deepCopy() as? JsonObj }
        if (copies.size != refs.size || rootOffset < 0) return false
        layerClipboard = LayerClipboard(ref.scope, rootOffset, copies)
        touch()
        return true
    }

    fun canPasteLayer(ref: LayerRef): Boolean =
        layerClipboard?.let { it.scope == ref.scope && index.layerRaw(ref) != null } == true

    /** Pastes the copied subtree immediately above [before], retaining animation and nested parent links. */
    fun pasteLayerAbove(before: LayerRef): LayerRef? {
        val clip = layerClipboard ?: return null
        if (clip.scope != before.scope || index.layerRaw(before) == null) return null
        var root: LayerRef? = null
        edit("Paste layer subtree") {
            val result = LayerOps.pasteSubtree(index, before.scope, clip.layers, before.index)
            val base = (result as? OpResult.Ok)?.ref as? LayerRef ?: return@edit
            root = LayerRef(base.scope, base.index + clip.rootOffset)
            index.layerRaw(root!!)?.let { layer ->
                layer.putString("nm", (layer.string("nm") ?: "Layer") + " copy")
            }
        }
        root?.let { select(listOf(LayerTarget(it))) }
        return root
    }

    /** Pastes the copied subtree as a child of [parent], after its existing descendants. */
    fun pasteLayerAsChild(parent: LayerRef): LayerRef? {
        val clip = layerClipboard ?: return null
        if (clip.scope != parent.scope) return null
        val parentRaw = index.layerRaw(parent) ?: return null
        val parentId = parentRaw.int("ind") ?: return null
        val lastDescendant = ParentOps.descendants(index, parent).maxOfOrNull { it.index } ?: parent.index
        val insertAt = maxOf(parent.index, lastDescendant) + 1
        var root: LayerRef? = null
        edit("Paste layer subtree as child") {
            val result = LayerOps.pasteSubtree(index, parent.scope, clip.layers, insertAt)
            val base = (result as? OpResult.Ok)?.ref as? LayerRef ?: return@edit
            root = LayerRef(base.scope, base.index + clip.rootOffset)
            index.layerRaw(root!!)?.let { layer ->
                layer.putString("nm", (layer.string("nm") ?: "Layer") + " copy")
                layer.putInt("parent", parentId)
            }
        }
        root?.let { select(listOf(LayerTarget(it))) }
        return root
    }

    /** Bumped on any change of document, selection or frame; UI observes it. */
    var revision: Int = 0
        private set
    private fun touch() { revision++ }

    fun scene(at: Double = frame): Scene = builder.build(at, soloLayers)

    // ---- selection ---------------------------------------------------------------------------------

    /** Replace the current selection while preserving order and removing duplicate or stale targets. */
    fun select(targets: List<Target>) { selection = targets.filter(::isLive).distinct(); touch() }

    /** Canonical selection operation shared by the canvas, Layers panel and Timeline. */
    fun select(target: Target, mode: SelectionMode) {
        val current = selection.filter(::isLive)
        if (!isLive(target)) {
            if (mode == SelectionMode.REPLACE) selection = emptyList() else selection = current
            touch()
            return
        }
        selection = when (mode) {
            SelectionMode.REPLACE -> listOf(target)
            SelectionMode.ADD -> (current + target).distinct()
            SelectionMode.TOGGLE -> if (target in current) current - target else current + target
            SelectionMode.REMOVE -> current - target
        }
        touch()
    }

    fun clearSelection() = select(emptyList())
    fun isLocked(ref: LayerRef) = index.layer(ref)?.index?.let { (ref.scope to it) in locked } ?: false
    fun toggleLock(ref: LayerRef) { val k = index.layer(ref)?.index?.let { ref.scope to it } ?: return; if (!locked.add(k)) locked.remove(k); touch() }

    private fun isLive(t: Target) = Targets.raw(index, t) != null

    /** Tap on the canvas: first tap selects the layer, a tap on an already selected layer drills into the shape group. */
    fun tap(x: Double, y: Double, toleranceDoc: Double, additive: Boolean) {
        val hit = ir.sina.tgsstudio.editor.Hit.at(scene(), x, y, toleranceDoc)?.takeUnless { isLocked(it.layer) }
        if (hit == null) { if (!additive) clearSelection(); return }
        val layerT = LayerTarget(hit.layer)
        val shapeT = if (hit.shapePath.isNotEmpty()) ShapeTarget(ShapeRef(hit.layer, hit.shapePath)) else null
        // Hit testing already returns the innermost editable group path. Select it on
        // the first canvas tap; parent layers/groups remain independently selectable
        // from the Layers panel instead of requiring a second tap on the same artwork.
        val next: Target = shapeT ?: layerT
        select(next, if (additive) SelectionMode.TOGGLE else SelectionMode.REPLACE)
    }

    /** Document-space box around the selection, or null. */
    fun selectionBox(): Box? {
        val sc = scene()
        var box: Box? = null
        fun include(bounds: Box?) { if (bounds != null) box = box?.union(bounds) ?: bounds }
        for (target in selection) {
            when (target) {
                is ShapeTarget -> include(Hit.bounds(sc, target.ref.layer, target.ref.path))
                is LayerTarget -> {
                    val direct = Hit.bounds(sc, target.layer)
                    if (direct != null) include(direct) else {
                        // Null/group rows have no pixels of their own; outline the rendered bounds
                        // of all descendants so selecting a subgroup is visible on the canvas.
                        val rootId = index.layerRaw(target.layer)?.int("ind") ?: continue
                        // Parent-linked layers live inside a composition scope. Resolve descendants
                        // in the selected layer's own composition (root or nested precomp), not only
                        // in the root document; otherwise empty/null parents in nested groups have
                        // no selection outline even though their children render on the canvas.
                        val scopeLayers = if (target.layer.scope == null) {
                            doc.layers
                        } else {
                            doc.precomps.firstOrNull { it.id == target.layer.scope }?.layers.orEmpty()
                        }
                        for ((arrayIndex, layer) in scopeLayers.withIndex()) {
                            var parentId = layer.parentIndex
                            val visitedParents = HashSet<Int>()
                            var descendant = false
                            while (parentId != null && visitedParents.add(parentId)) {
                                if (parentId == rootId) { descendant = true; break }
                                parentId = scopeLayers.firstOrNull { it.index == parentId }?.parentIndex
                            }
                            if (descendant) include(Hit.bounds(sc, LayerRef(target.layer.scope, arrayIndex)))
                        }
                    }
                }
            }
        }
        return box
    }

    /** Align selected objects to the composition bounds using their rendered document-space bounds. */
    fun alignSelection(horizontal: String? = null, vertical: String? = null): Boolean {
        if (horizontal == null && vertical == null) return false
        val sc = scene()
        val items = movable().mapNotNull { target ->
            val bounds = when (target) {
                is LayerTarget -> Hit.bounds(sc, target.layer)
                is ShapeTarget -> Hit.bounds(sc, target.layer, target.ref.path)
            } ?: return@mapNotNull null
            target to bounds
        }
        if (items.isEmpty()) return false
        edit("Align selection") {
            items.forEach { (target, bounds) ->
                val dx = when (horizontal) {
                    "left" -> -bounds.minX
                    "center" -> doc.width / 2.0 - bounds.centerX
                    "right" -> doc.width - bounds.maxX
                    else -> 0.0
                }
                val dy = when (vertical) {
                    "top" -> -bounds.minY
                    "middle" -> doc.height / 2.0 - bounds.centerY
                    "bottom" -> doc.height - bounds.maxY
                    else -> 0.0
                }
                TransformOps.translateDoc(index, target, frame, dx, dy)
            }
        }
        return true
    }

    /** Align each selected object to the corresponding edge/center of the combined selection bounds. */
    fun alignSelectionToSelection(horizontal: String? = null, vertical: String? = null): Boolean {
        if (horizontal == null && vertical == null) return false
        val sc = scene()
        val items = movable().mapNotNull { target ->
            val bounds = when (target) {
                is LayerTarget -> Hit.bounds(sc, target.layer)
                is ShapeTarget -> Hit.bounds(sc, target.layer, target.ref.path)
            } ?: return@mapNotNull null
            target to bounds
        }
        if (items.size < 2) return false
        val combined = items.map { it.second }.reduce { a, b -> a.union(b) }
        edit("Align to selection") {
            items.forEach { (target, bounds) ->
                val dx = when (horizontal) {
                    "left" -> combined.minX - bounds.minX
                    "center" -> combined.centerX - bounds.centerX
                    "right" -> combined.maxX - bounds.maxX
                    else -> 0.0
                }
                val dy = when (vertical) {
                    "top" -> combined.minY - bounds.minY
                    "middle" -> combined.centerY - bounds.centerY
                    "bottom" -> combined.maxY - bounds.maxY
                    else -> 0.0
                }
                TransformOps.translateDoc(index, target, frame, dx, dy)
            }
        }
        return true
    }

    /** Distribute three or more selected objects with equal visual gaps along one axis. */
    fun distributeSelectionHorizontally(): Boolean = distributeSelection(horizontal = true)
    fun distributeSelectionVertically(): Boolean = distributeSelection(horizontal = false)

    private fun distributeSelection(horizontal: Boolean): Boolean {
        val sc = scene()
        val items = movable().mapNotNull { target ->
            val bounds = when (target) {
                is LayerTarget -> Hit.bounds(sc, target.layer)
                is ShapeTarget -> Hit.bounds(sc, target.layer, target.ref.path)
            } ?: return@mapNotNull null
            target to bounds
        }
        if (items.size < 3) return false
        val ordered = if (horizontal) items.sortedBy { it.second.centerX } else items.sortedBy { it.second.centerY }
        val first = ordered.first().second
        val last = ordered.last().second
        val span = if (horizontal) last.maxX - first.minX else last.maxY - first.minY
        val occupied = ordered.sumOf { if (horizontal) it.second.width else it.second.height }
        val gap = (span - occupied).coerceAtLeast(0.0) / (ordered.size - 1)
        var cursor = if (horizontal) first.minX else first.minY
        edit(if (horizontal) "Distribute horizontally" else "Distribute vertically") {
            ordered.forEachIndexed { i, (target, bounds) ->
                val start = if (horizontal) bounds.minX else bounds.minY
                val delta = if (i == 0) 0.0 else cursor - start
                if (horizontal) TransformOps.translateDoc(index, target, frame, delta, 0.0)
                else TransformOps.translateDoc(index, target, frame, 0.0, delta)
                cursor += (if (horizontal) bounds.width else bounds.height) + gap
            }
        }
        return true
    }

    // ---- gestures (one undo step each) -------------------------------------------------------------

    fun beginGesture(label: String) = history.begin(label)
    fun endGesture() { history.commit(); touch() }
    fun cancelGesture() { history.cancel(); revalidate(); touch() }

    /** A selected parent already carries its descendants; do not apply the same transform twice. */
    private fun movable(): List<Target> {
        val candidates = selection.filter { !isLocked(it.layer) }
        fun layerDescendant(child: LayerRef, ancestor: LayerRef): Boolean {
            if (child.scope != ancestor.scope || child == ancestor) return false
            val ancestorId = index.layerRaw(ancestor)?.int("ind") ?: return false
            var parentId = index.layerRaw(child)?.int("parent")
            var depth = 0
            while (parentId != null && depth++ < 64) {
                if (parentId == ancestorId) return true
                parentId = index.layerArray(child.scope)?.items
                    ?.filterIsInstance<JsonObj>()
                    ?.firstOrNull { it.int("ind") == parentId }
                    ?.int("parent")
            }
            return false
        }
        fun covers(parent: Target, child: Target): Boolean {
            if (parent == child) return false
            if (parent.layer != child.layer && layerDescendant(child.layer, parent.layer)) return true
            return when (parent) {
                is LayerTarget -> parent.layer == child.layer
                is ShapeTarget -> when (child) {
                    is LayerTarget -> false
                    is ShapeTarget -> parent.layer == child.layer &&
                        child.ref.path.size > parent.ref.path.size &&
                        child.ref.path.take(parent.ref.path.size) == parent.ref.path
                }
            }
        }
        return candidates.filter { candidate ->
            candidates.none { other -> other != candidate && covers(other, candidate) }
        }
    }

    fun dragBy(dx: Double, dy: Double) { movable().forEach { TransformOps.translateDoc(index, it, frame, dx, dy) }; touch() }
    fun scaleBy(qx: Double, qy: Double, factor: Double) { movable().forEach { TransformOps.scaleAboutDoc(index, it, frame, qx, qy, factor) }; touch() }
    fun rotateBy(qx: Double, qy: Double, deg: Double) { movable().forEach { TransformOps.rotateAboutDoc(index, it, frame, qx, qy, deg) }; touch() }

    // ---- generic undoable edit ---------------------------------------------------------------------

    fun <T> edit(label: String, block: () -> T): T { val r = history.perform(label, block); touch(); return r }

    fun undo() { if (history.undo()) { revalidate(); touch() } }
    fun redo() { if (history.redo()) { revalidate(); touch() } }
    private fun revalidate() { selection = selection.filter { isLive(it) } }

    // ---- properties --------------------------------------------------------------------------------

    private fun lf(t: Target) = Spaces.localFrame(index, t.layer.scope, frame)

    fun transformOf(t: Target) = TransformOps.read(index, t, lf(t))
    fun setPosition(t: Target, x: Double, y: Double) = edit("Position") { TransformOps.setPosition(index, t, lf(t), x, y) }
    fun setScale(t: Target, sx: Double, sy: Double) = edit("Scale") { TransformOps.setScale(index, t, lf(t), sx, sy) }
    fun setRotation(t: Target, deg: Double) = edit("Rotation") { TransformOps.setRotation(index, t, lf(t), deg) }
    fun setAnchor(t: Target, x: Double, y: Double) = edit("Anchor") { TransformOps.setAnchor(index, t, lf(t), x, y) }
    fun setOpacity(t: Target, percent: Double) = edit("Opacity") { TransformOps.setOpacity(index, t, lf(t), percent) }

    /** Resize the composition itself; the new dimensions are stored in the Lottie document and undoable. */
    fun setCanvasSize(width: Int, height: Int) = edit("Canvas size") {
        doc.root.putInt("w", width.coerceIn(1, 8192))
        doc.root.putInt("h", height.coerceIn(1, 8192))
    }

    fun fillColor(t: Target) = StyleOps.fillColor(index, t, lf(t))
    fun strokeColor(t: Target) = StyleOps.strokeColor(index, t, lf(t))
    fun strokeWidth(t: Target) = StyleOps.strokeWidth(index, t, lf(t))
    fun strokeCap(t: Target) = StyleOps.strokeCap(index, t)
    fun strokeJoin(t: Target) = StyleOps.strokeJoin(index, t)
    fun strokeMiterLimit(t: Target) = StyleOps.strokeMiterLimit(index, t)
    fun strokeDashPattern(t: Target) = StyleOps.strokeDashPattern(index, t, lf(t))
    fun strokeDashOffset(t: Target) = StyleOps.strokeDashOffset(index, t, lf(t))
    fun gradientOf(t: Target): GradientValues? = StyleOps.gradient(index, t, lf(t))

    fun addGradientFill(t: Target): Boolean {
        var added = false
        edit("Add gradient fill") { group(t)?.let { added = StyleOps.ensureGradient(it) != null } }
        return added
    }

    fun setGradient(t: Target, value: GradientValues) = edit("Gradient fill") {
        StyleOps.firstOf(index, t, ShapeKind.GRADIENT_FILL)?.let { StyleOps.setGradient(it, lf(t), value) }
    }

    /** Converts gradient-local coordinates to document coordinates for the on-canvas annotator. */
    fun gradientPointToDoc(t: Target, x: Double, y: Double): Pair<Double, Double> {
        val matrix = Spaces.selfToDoc(index, t, frame)
        return matrix.mapX(x, y) to matrix.mapY(x, y)
    }

    /** Converts document coordinates back to gradient-local coordinates. */
    fun gradientPointFromDoc(t: Target, x: Double, y: Double): Pair<Double, Double>? {
        val inverse = Spaces.selfToDoc(index, t, frame).inverse() ?: return null
        return inverse.mapX(x, y) to inverse.mapY(x, y)
    }
    /** Cached inverse transform for a single gradient drag gesture. */
    fun gradientDocToLocalMatrix(t: Target): Affine? = Spaces.selfToDoc(index, t, frame).inverse()

    fun removeGradientFill(t: Target) = edit("Remove gradient fill") {
        group(t)?.let { StyleOps.remove(it, "gf") }
    }

    private fun group(t: Target): JsonObjOrNull {
        return when (t) {
            is ShapeTarget -> {
                val raw = index.shapeRaw(t.ref)
                if (raw == null) null
                else if (raw.string("ty") == "gr") raw
                else if (t.ref.path.size > 1) index.shapeRaw(ShapeRef(t.ref.layer, t.ref.path.dropLast(1)))?.takeIf { it.string("ty") == "gr" }
                else null
            }
            is LayerTarget -> index.layerRaw(t.layer)?.arr("shapes")?.items?.firstOrNull { it is ir.sina.tgsstudio.document.json.JsonObj && it.string("ty") == "gr" } as? ir.sina.tgsstudio.document.json.JsonObj
        }
    }

    fun setFillColor(t: Target, c: Rgba) = edit("Fill color") {
        val item = StyleOps.firstOf(index, t, ShapeKind.FILL) ?: group(t)?.let { StyleOps.ensureFill(it, c) }
        item?.let { StyleOps.setColor(it, lf(t), c) }
    }
    fun setStrokeColor(t: Target, c: Rgba) = edit("Stroke color") {
        val item = StyleOps.firstOf(index, t, ShapeKind.STROKE) ?: group(t)?.let { StyleOps.ensureStroke(it, c) }
        item?.let { StyleOps.setColor(it, lf(t), c) }
    }
    fun setStrokeWidth(t: Target, w: Double) = edit("Stroke width") {
        val item = StyleOps.firstOf(index, t, ShapeKind.STROKE) ?: group(t)?.let { StyleOps.ensureStroke(it) }
        item?.let { StyleOps.setWidth(it, lf(t), w) }
    }
    private val cornerRadiusKeys = listOf("appCornerTL", "appCornerTR", "appCornerBR", "appCornerBL")

    /** Reads the editable radii from a native rectangle or the app's standard Bezier rectangle representation. */
    fun rectangleCornerRadii(t: Target): DoubleArray? {
        val items = group(t)?.arr("it")?.items ?: return null
        val raw = items.filterIsInstance<JsonObj>().firstOrNull {
            it.string("ty") == "rc" || it.string("appCornerRect") == "1"
        } ?: return null
        if (raw.string("ty") == "rc") {
            val radius = PropEval.number(raw.obj("r"), lf(t), 0.0)
            return DoubleArray(4) { radius }
        }
        return DoubleArray(4) { i -> raw.double(cornerRadiusKeys[i]) ?: 0.0 }
    }

    /** Converts a rectangle to a standard Lottie Bezier path so four independent radii survive TGS export. */
    fun setRectangleCornerRadii(t: Target, radii: DoubleArray) = edit("Rectangle corner radii") {
        if (radii.size < 4) return@edit
        val items = group(t)?.arr("it")?.items ?: return@edit
        val at = items.indexOfFirst { item ->
            val raw = item as? JsonObj ?: return@indexOfFirst false
            raw.string("ty") == "rc" || raw.string("appCornerRect") == "1"
        }
        if (at < 0) return@edit
        val raw = items[at] as? JsonObj ?: return@edit
        val width: Double
        val height: Double
        val px: Double
        val py: Double
        if (raw.string("ty") == "rc") {
            val size = PropEval.values(raw.obj("s"), lf(t)) ?: return@edit
            val pos = PropEval.values(raw.obj("p"), lf(t)) ?: doubleArrayOf(0.0, 0.0)
            if (size.size < 2) return@edit
            width = size[0]; height = size[1]; px = pos.getOrElse(0) { 0.0 }; py = pos.getOrElse(1) { 0.0 }
        } else {
            width = raw.double("appRectWidth") ?: return@edit
            height = raw.double("appRectHeight") ?: return@edit
            px = raw.double("appRectX") ?: 0.0; py = raw.double("appRectY") ?: 0.0
        }
        val bounded = DoubleArray(4) { radii[it].takeIf { value -> value.isFinite() }?.coerceIn(0.0, minOf(width, height) / 2.0) ?: 0.0 }
        val contour = ir.sina.tgsstudio.renderer.Shapes.rectCorners(px, py, width, height, bounded[0], bounded[1], bounded[2], bounded[3])
        val bezier = PathOps.fromContour(contour) ?: return@edit
        val path = Creator.pathItem(bezier, raw.string("nm") ?: "Rectangle Path")
        path.putString("appCornerRect", "1")
        path.putDouble("appRectWidth", width); path.putDouble("appRectHeight", height)
        path.putDouble("appRectX", px); path.putDouble("appRectY", py)
        bounded.forEachIndexed { index, value -> path.putDouble(cornerRadiusKeys[index], value) }
        items[at] = path
    }

    fun supportsPolygonRoundness(t: Target): Boolean {
        val shapeGroup = group(t) ?: return false
        val name = shapeGroup.string("nm")?.lowercase().orEmpty()
        return name.contains("star") || name.contains("polygon") ||
            shapeGroup.arr("it")?.items?.filterIsInstance<JsonObj>()?.any { it.string("ty") == "sr" } == true
    }

    fun shapeRoundness(t: Target): Double {
        val item = group(t)?.arr("it")?.items?.filterIsInstance<JsonObj>()
            ?.firstOrNull { it.string("ty") == "rd" } ?: return 0.0
        return PropEval.number(item.obj("r"), lf(t), 0.0)
    }

    fun setShapeRoundness(t: Target, radius: Double) = edit("Shape corner roundness") {
        val items = group(t)?.arr("it")?.items ?: return@edit
        val item = items.filterIsInstance<JsonObj>().firstOrNull { it.string("ty") == "rd" } ?: run {
            val created = Creator.roundCorners(radius)
            val paintIndex = items.indexOfFirst { raw ->
                val type = (raw as? JsonObj)?.string("ty")
                type == "fl" || type == "st" || type == "gf" || type == "gs"
            }
            items.add(if (paintIndex >= 0) paintIndex else items.size, created)
            created
        }
        val property = item.obj("r") ?: return@edit
        PropWrite.setValues(property, lf(t), doubleArrayOf(radius.coerceIn(0.0, 120.0)))
    }

    fun setStrokeCap(t: Target, cap: Int) = edit("Stroke cap") {
        val item = StyleOps.firstOf(index, t, ShapeKind.STROKE) ?: group(t)?.let { StyleOps.ensureStroke(it) }
        item?.let { StyleOps.setStrokeCap(it, cap) }
    }
    fun strokeAlignment(t: Target): Int = StyleOps.strokeAlignment(index, t)
    fun setStrokeAlignment(t: Target, alignment: Int) = edit("Stroke alignment") {
        val item = StyleOps.firstOf(index, t, ShapeKind.STROKE) ?: group(t)?.let { StyleOps.ensureStroke(it) }
        item?.let { StyleOps.setStrokeAlignment(it, alignment) }
    }
    fun setStrokeJoin(t: Target, join: Int) = edit("Stroke join") {
        val item = StyleOps.firstOf(index, t, ShapeKind.STROKE) ?: group(t)?.let { StyleOps.ensureStroke(it) }
        item?.let { StyleOps.setStrokeJoin(it, join) }
    }
    fun setStrokeMiterLimit(t: Target, limit: Double) = edit("Stroke miter limit") {
        val item = StyleOps.firstOf(index, t, ShapeKind.STROKE) ?: group(t)?.let { StyleOps.ensureStroke(it) }
        item?.let { StyleOps.setStrokeMiterLimit(it, limit) }
    }
    fun setStrokeDashPattern(t: Target, on: Double, off: Double, offset: Double = 0.0) = edit("Stroke dash pattern") {
        val item = StyleOps.firstOf(index, t, ShapeKind.STROKE) ?: group(t)?.let { StyleOps.ensureStroke(it) }
        item?.let { StyleOps.setStrokeDashPattern(it, on, off, offset) }
    }
    fun removeStroke(t: Target) = edit("Remove stroke") { group(t)?.let { StyleOps.remove(it, "st") } }
    fun removeFill(t: Target) = edit("Remove fill") { group(t)?.let { StyleOps.remove(it, "fl") } }

    // ---- layers & shapes ---------------------------------------------------------------------------

    fun rename(t: Target, name: String) = edit("Rename") { when (t) { is LayerTarget -> LayerOps.rename(index, t.layer, name); is ShapeTarget -> ShapeOps.rename(index, t.ref, name) } }
    fun setHidden(t: Target, hidden: Boolean) = edit("Visibility") { when (t) { is LayerTarget -> LayerOps.setHidden(index, t.layer, hidden); is ShapeTarget -> ShapeOps.setHidden(index, t.ref, hidden) } }

    fun layerBlendMode(ref: LayerRef): Int = index.layerRaw(ref)?.let { (it.int("sinaBlend") ?: it.int("bm") ?: 0).coerceIn(0, 16) } ?: 0

    fun setLayerBlendMode(ref: LayerRef, mode: Int) = edit("Layer blend mode") {
        index.layerRaw(ref)?.let { raw ->
            val value = mode.coerceIn(0, 16)
            if (value == 16) {
                raw.putInt("bm", 0)
                raw.putInt("sinaBlend", value)
            } else {
                raw.remove("sinaBlend")
                raw.putInt("bm", value)
            }
        }
    }

    /**
     * Applies a moving alpha-matte controller to every visual layer below it.
     *
     * Each target receives its own adjacent matte-source clone. The clones are parented
     * to the hidden controller with identity local transforms, so animating the controller
     * moves every matte together while preserving standard Lottie td/tt adjacency.
     * [hideUnderMask] selects the inverted matte (Mask Hide) instead of alpha reveal.
     */
    fun applyWipeMatteToLayersBelow(controller: LayerRef, hideUnderMask: Boolean): Int {
        val layers = index.layerArray(controller.scope) ?: return 0
        val source = layers.items.getOrNull(controller.index) as? JsonObj ?: return 0
        val sourceId = source.int("ind") ?: return 0
        if (source.int("ty") in setOf(3, 6) || source.int("td") == 1 ||
            source.fields.containsKey("sinaWipeMode")) return 0

        val targetIds = layers.items.drop(controller.index + 1)
            .filterIsInstance<JsonObj>()
            .mapNotNull { target ->
                val id = target.int("ind") ?: return@mapNotNull null
                val existingMatte = target.int("tt")
                val existingSource = target.int("sinaMatteSourceInd")
                if (existingMatte != null && existingMatte != 0) return 0
                if (existingSource != null) return 0
                id
            }
        if (targetIds.isEmpty()) return 0

        var applied = 0
        edit(if (hideUnderMask) "Mask Hide Wipe" else "Exclude Reveal Wipe") {
            val currentLayers = index.layerArray(controller.scope) ?: return@edit
            val currentSource = currentLayers.items.firstOrNull {
                (it as? JsonObj)?.int("ind") == sourceId
            } as? JsonObj ?: return@edit
            currentSource.putBool("sinaWipeWasHidden", currentSource.bool("hd") == true)
            currentSource.putBool("hd", true)

            // Work from bottom to top so each inserted matte remains immediately above its target.
            targetIds.asReversed().forEach { targetId ->
                val targetIndex = currentLayers.items.indexOfFirst {
                    (it as? JsonObj)?.int("ind") == targetId
                }
                if (targetIndex < 0) return@forEach
                val target = currentLayers.items[targetIndex] as? JsonObj ?: return@forEach
                if ((target.int("tt") ?: 0) != 0) return@forEach

                val matte = currentSource.deepCopy() as? JsonObj ?: return@forEach
                val matteId = Creator.nextIndex(currentLayers)
                matte.putInt("ind", matteId)
                matte.putInt("td", 1)
                matte.putInt("parent", sourceId)
                matte.remove("hd")
                matte.remove("tt")
                matte.remove("sinaMatteSourceInd")
                matte.putInt("bm", 0)
                matte.remove("sinaBlend")
                matte.putString("nm", (currentSource.string("nm") ?: "Wipe") + " · Matte")
                matte.putInt("sinaWipeMatteControllerInd", sourceId)
                val transform = matte.obj("ks") ?: JsonObj().also { matte["ks"] = it }
                transform["p"] = staticProp(0.0, 0.0, 0.0)
                transform["a"] = staticProp(0.0, 0.0, 0.0)
                transform["s"] = staticProp(100.0, 100.0, 100.0)
                transform["r"] = staticProp(0.0)
                transform["sk"] = staticProp(0.0)
                transform["sa"] = staticProp(0.0)

                currentLayers.items.add(targetIndex, matte)
                val shiftedTarget = currentLayers.items[targetIndex + 1] as? JsonObj ?: return@forEach
                shiftedTarget.putInt("tt", if (hideUnderMask) 2 else 1)
                shiftedTarget.putInt("sinaMatteSourceInd", matteId)
                shiftedTarget.putInt("sinaWipeControllerInd", sourceId)
                applied++
            }
            if (applied > 0) currentSource.putInt("sinaWipeMode", if (hideUnderMask) 2 else 1)
            else {
                currentSource.remove("sinaWipeWasHidden")
                currentSource.remove("hd")
            }
        }
        return applied
    }

    /** Removes all matte clones created by [applyWipeMatteToLayersBelow] and restores controller visibility. */
    fun removeWipeMatte(controller: LayerRef): Int {
        val source = index.layerRaw(controller) ?: return 0
        val sourceId = source.int("ind") ?: return 0
        val layers = index.layerArray(controller.scope) ?: return 0
        val targets = layers.items.filterIsInstance<JsonObj>().filter {
            it.int("sinaWipeControllerInd") == sourceId
        }
        val matteClones = layers.items.filterIsInstance<JsonObj>().filter {
            it.int("sinaWipeMatteControllerInd") == sourceId
        }
        if (targets.isEmpty() && matteClones.isEmpty()) return 0
        val removedCount = targets.size
        edit("Remove Wipe Matte") {
            val current = index.layerArray(controller.scope) ?: return@edit
            current.items.filterIsInstance<JsonObj>().filter {
                it.int("sinaWipeControllerInd") == sourceId
            }.forEach {
                it.remove("tt")
                it.remove("sinaMatteSourceInd")
                it.remove("sinaWipeControllerInd")
            }
            val cloneIndices = current.items.mapIndexedNotNull { i, value ->
                (value as? JsonObj)?.takeIf { it.int("sinaWipeMatteControllerInd") == sourceId }?.let { i }
            }.sortedDescending()
            cloneIndices.forEach { current.items.removeAt(it) }
            val liveSource = current.items.filterIsInstance<JsonObj>().firstOrNull { it.int("ind") == sourceId }
            liveSource?.let {
                if (it.bool("sinaWipeWasHidden") == true) it.putBool("hd", true) else it.remove("hd")
                it.remove("sinaWipeWasHidden")
                it.remove("sinaWipeMode")
            }
        }
        return removedCount
    }

    /** Assigns an adjacent upper layer as the Lottie track-matte source. */
    fun setTrackMatte(target: LayerRef, source: LayerRef, type: Int): Boolean {
        if (target.scope != source.scope || source.index != target.index - 1 || type !in 1..4) return false
        var applied = false
        edit("Set track matte") {
            val layers = index.layerArray(target.scope) ?: return@edit
            val targetRaw = layers.items.getOrNull(target.index) as? JsonObj ?: return@edit
            val sourceRaw = layers.items.getOrNull(source.index) as? JsonObj ?: return@edit
            val sourceId = sourceRaw.int("ind") ?: return@edit
            sourceRaw.putInt("td", 1)
            targetRaw.putInt("tt", type)
            targetRaw.putInt("sinaMatteSourceInd", sourceId)
            applied = true
        }
        return applied
    }

    fun clearTrackMatte(target: LayerRef): Boolean {
        var cleared = false
        edit("Remove track matte") {
            val layers = index.layerArray(target.scope) ?: return@edit
            val raw = layers.items.getOrNull(target.index) as? JsonObj ?: return@edit
            if ((raw.int("tt") ?: 0) != 0) {
                val sourceId = raw.int("sinaMatteSourceInd")
                raw.remove("tt")
                raw.remove("sinaMatteSourceInd")
                val source = sourceId?.let { id ->
                    layers.items.filterIsInstance<JsonObj>().firstOrNull { it.int("ind") == id }
                } ?: layers.items.getOrNull(target.index - 1) as? JsonObj
                val stillReferenced = sourceId != null && layers.items.filterIsInstance<JsonObj>().any {
                    it.int("tt")?.let { type -> type in 1..4 } == true && it.int("sinaMatteSourceInd") == sourceId
                }
                if (!stillReferenced) source?.remove("td")
                cleared = true
            }
        }
        return cleared
    }

    fun layerTiming(ref: LayerRef): LayerTiming? {
        val raw = index.layerRaw(ref) ?: return null
        return LayerTiming(raw.double("ip") ?: doc.inPoint, raw.double("op") ?: doc.outPoint, raw.double("st") ?: 0.0, (raw.double("sr") ?: 1.0).coerceAtLeast(0.01))
    }

    fun setLayerTiming(ref: LayerRef, value: LayerTiming) = edit("Layer timing") {
        val raw = index.layerRaw(ref) ?: return@edit
        val start = value.inPoint.coerceAtLeast(0.0)
        val end = value.outPoint.coerceAtLeast(start + 1.0)
        raw.putDouble("ip", start)
        raw.putDouble("op", end)
        raw.putDouble("st", value.startTime)
        raw.putDouble("sr", value.stretch.coerceIn(0.01, 100.0))
    }


    /**
     * Split a layer at the playhead while preserving the animation phase of the second segment.
     */
    fun splitLayer(ref: LayerRef, atFrame: Double = frame): LayerRef? {
        val layers = index.layerArray(ref.scope) ?: return null
        val source = layers.items.getOrNull(ref.index) as? JsonObj ?: return null
        val start = source.double("ip") ?: doc.inPoint
        val end = source.double("op") ?: doc.outPoint
        val split = atFrame.coerceIn(start + 1.0, end - 1.0)
        if (split <= start || split >= end) return null
        val copy = source.deepCopy() as JsonObj
        edit("Split layer") {
            source.putDouble("op", split)
            copy.putDouble("ip", split)
            copy.putDouble("op", end)
            // Keep the original start time and stretch so the duplicated segment continues the same animation phase.
            copy.putInt("ind", Creator.nextIndex(layers))
            copy.putString("nm", (source.string("nm") ?: "Layer") + " - 2")
            layers.items.add(ref.index, copy)
        }
        val result = LayerRef(ref.scope, ref.index)
        select(listOf(LayerTarget(result)))
        return result
    }

    /**
     * Creates an Add-mode mask from a direct child path in the same shape layer.
     * Restricting the source to a top-level path avoids silently losing nested group transforms.
     */
    fun addMaskFromPath(target: LayerRef, source: ShapeRef, inverted: Boolean = false): Boolean =
        addMasksFromPaths(target, listOf(source), inverted)

    /**
     * Creates masks from selected vector shapes in any layer or nested group.
     * Geometry is evaluated at the current playhead and converted from source document
     * coordinates into the target layer's local mask coordinates.
     */
    fun addMasksFromPaths(target: LayerRef, sources: List<ShapeRef>, inverted: Boolean = false): Boolean {
        if (sources.isEmpty() || index.layerRaw(target) == null) return false
        val expanded = linkedSetOf<ShapeRef>()
        fun collect(ref: ShapeRef) {
            val raw = index.shapeRaw(ref) ?: return
            when (raw.string("ty")) {
                "gr" -> raw.arr("it")?.items?.indices?.forEach { collect(ShapeRef(ref.layer, ref.path + it)) }
                "sh", "rc", "el", "sr" -> expanded += ref
            }
        }
        sources.forEach(::collect)
        if (expanded.isEmpty()) return false

        val pathProperties = ArrayList<JsonObj>(expanded.size)
        for (ref in expanded) {
            pathProperties += maskPathProperty(target, ref) ?: return false
        }

        var added = false
        edit("Create masks from selected shapes") {
            val layer = index.layerRaw(target) ?: return@edit
            val masks = layer.arr("masksProperties") ?: JsonArr().also { layer["masksProperties"] = it }
            pathProperties.forEach { pathProperty ->
                val mask = obj(
                    "mode" to str("a"),
                    "pt" to pathProperty,
                    "o" to staticProp(100.0),
                    "x" to staticProp(0.0),
                    "nm" to str("Mask ${masks.items.size + 1}"),
                ).also { it.putBool("inv", inverted) }
                masks.items.add(mask)
            }
            added = true
        }
        return added
    }

    private fun maskPathProperty(target: LayerRef, source: ShapeRef): JsonObj? {
        val span = (doc.outPoint - doc.inPoint).coerceAtLeast(0.0)
        val intervals = kotlin.math.ceil(span).toInt().coerceIn(1, 3600)
        val samples = (0..intervals).map { doc.inPoint + span * it / intervals }
        val sampledPaths = ArrayList<Pair<Double, Bezier>>(samples.size)
        for (docFrame in samples) {
            val raw = index.shapeRaw(source) ?: return null
            val sourceFrame = Spaces.localFrame(index, source.layer.scope, docFrame)
            val pathShape = if (raw.string("ty") == "sh") raw else {
                val copy = raw.deepCopy() as? JsonObj ?: return null
                val holder = JsonArr(mutableListOf<JsonValue>(copy))
                PathEdit.convertToPath(holder, 0, sourceFrame) ?: return null
            }
            val path = PathEdit.read(pathShape, sourceFrame) ?: return null
            val targetInverse = Spaces.selfToDoc(index, LayerTarget(target), docFrame).inverse() ?: return null
            val sourceToTarget = targetInverse * Spaces.selfToDoc(index, ShapeTarget(source), docFrame)
            val localPath = transformMaskPath(path, sourceToTarget)
            sampledPaths += Spaces.localFrame(index, target.scope, docFrame) to localPath
        }

        val firstPath = sampledPaths.firstOrNull()?.second ?: return null
        val isStatic = sampledPaths.all { (_, path) ->
            path.closed == firstPath.closed &&
                path.v.contentEquals(firstPath.v) &&
                path.inT.contentEquals(firstPath.inT) &&
                path.outT.contentEquals(firstPath.outT)
        }
        if (isStatic) return staticPathProp(firstPath)

        val property = staticPathProp(firstPath)
        KeyframeOps.addAt(property, sampledPaths.first().first, isPath = true)
        sampledPaths.drop(1).forEach { (frame, path) -> PropWrite.setPath(property, frame, path) }
        return property
    }

    private fun transformMaskPath(path: Bezier, matrix: Affine): Bezier {
        fun points(source: DoubleArray, vectors: Boolean): DoubleArray {
            val result = DoubleArray(source.size)
            var i = 0
            while (i + 1 < source.size) {
                result[i] = if (vectors) matrix.mapVectorX(source[i], source[i + 1]) else matrix.mapX(source[i], source[i + 1])
                result[i + 1] = if (vectors) matrix.mapVectorY(source[i], source[i + 1]) else matrix.mapY(source[i], source[i + 1])
                i += 2
            }
            return result
        }
        return Bezier(path.closed, points(path.v, false), points(path.inT, true), points(path.outT, true))
    }

    /** Inversion flags for masks on a layer. Mask geometry stays in the original Lottie document tree. */
    fun maskInversions(ref: LayerRef): List<Boolean> =
        index.layerRaw(ref)?.arr("masksProperties")?.items?.filterIsInstance<JsonObj>()?.map { it.bool("inv") ?: false }.orEmpty()

    fun maskModes(ref: LayerRef): List<String> =
        index.layerRaw(ref)?.arr("masksProperties")?.items?.filterIsInstance<JsonObj>()?.map { it.string("mode") ?: "a" }.orEmpty()

    fun maskEnabledStates(ref: LayerRef): List<Boolean> =
        index.layerRaw(ref)?.arr("masksProperties")?.items?.filterIsInstance<JsonObj>()
            ?.map { (it.string("mode") ?: "a") != "n" && it.bool("sinaEnabled") != false }.orEmpty()

    fun maskOpacities(ref: LayerRef): List<Double> =
        index.layerRaw(ref)?.arr("masksProperties")?.items?.filterIsInstance<JsonObj>()
            ?.map { (PropEval.number(it.obj("o"), frame, 100.0) / 100.0).coerceIn(0.0, 1.0) }.orEmpty()

    fun maskFeathers(ref: LayerRef): List<Pair<Double, Double>> =
        index.layerRaw(ref)?.arr("masksProperties")?.items?.filterIsInstance<JsonObj>()?.map {
            val values = PropEval.values(it.obj("f"), frame)
            val x = values?.getOrNull(0)?.coerceIn(0.0, 4096.0) ?: 0.0
            x to (values?.getOrNull(1)?.coerceIn(0.0, 4096.0) ?: x)
        }.orEmpty()

    fun maskExpansions(ref: LayerRef): List<Double> =
        index.layerRaw(ref)?.arr("masksProperties")?.items?.filterIsInstance<JsonObj>()
            ?.map { PropEval.number(it.obj("x"), frame, 0.0).coerceIn(-4096.0, 4096.0) }.orEmpty()

    fun setMaskMode(ref: LayerRef, maskIndex: Int, mode: String) = edit("Mask mode") {
        if (mode !in setOf("n", "a", "s", "i", "f")) return@edit
        val mask = index.layerRaw(ref)?.arr("masksProperties")?.items?.getOrNull(maskIndex) as? JsonObj ?: return@edit
        mask.putString("mode", mode)
    }

    fun setMaskInverted(ref: LayerRef, maskIndex: Int, inverted: Boolean) = edit("Invert mask") {
        val mask = index.layerRaw(ref)?.arr("masksProperties")?.items?.getOrNull(maskIndex) as? JsonObj ?: return@edit
        mask.putBool("inv", inverted)
    }

    fun setMaskEnabled(ref: LayerRef, maskIndex: Int, enabled: Boolean) = edit("Mask enabled") {
        val mask = index.layerRaw(ref)?.arr("masksProperties")?.items?.getOrNull(maskIndex) as? JsonObj ?: return@edit
        mask.putBool("sinaEnabled", enabled)
    }

    fun setMaskOpacity(ref: LayerRef, maskIndex: Int, opacity: Double) = edit("Mask opacity") {
        val mask = index.layerRaw(ref)?.arr("masksProperties")?.items?.getOrNull(maskIndex) as? JsonObj ?: return@edit
        mask["o"] = staticProp(opacity.coerceIn(0.0, 1.0) * 100.0)
    }

    fun setMaskFeather(ref: LayerRef, maskIndex: Int, x: Double, y: Double) = edit("Mask feather") {
        val mask = index.layerRaw(ref)?.arr("masksProperties")?.items?.getOrNull(maskIndex) as? JsonObj ?: return@edit
        mask["f"] = staticProp(x.coerceIn(0.0, 4096.0), y.coerceIn(0.0, 4096.0))
    }

    fun setMaskExpansion(ref: LayerRef, maskIndex: Int, expansion: Double) = edit("Mask expansion") {
        val mask = index.layerRaw(ref)?.arr("masksProperties")?.items?.getOrNull(maskIndex) as? JsonObj ?: return@edit
        mask["x"] = staticProp(expansion.coerceIn(-4096.0, 4096.0))
    }

    fun removeMask(ref: LayerRef, maskIndex: Int) = edit("Remove mask") {
        val masks = index.layerRaw(ref)?.arr("masksProperties") ?: return@edit
        if (maskIndex in masks.items.indices) masks.items.removeAt(maskIndex)
    }

    fun deleteSelection(): Boolean {
        if (selection.isEmpty()) return false
        val targets = selection.toList()
        val layerRefsToDelete = LinkedHashMap<Pair<String?, Int>, LayerRef>()
        targets.filterIsInstance<LayerTarget>().forEach { target ->
            val raw = index.layerRaw(target.layer) ?: return@forEach
            val id = raw.int("ind") ?: return@forEach
            layerRefsToDelete[target.layer.scope to id] = target.layer

            // Deleting an original effect source removes its full effect group. Deleting a
            // selected Null/group removes its descendants; a generated leaf remains local.
            val arr = index.layerArray(target.layer.scope)
            val rawLayers = arr?.items?.filterIsInstance<JsonObj>().orEmpty()
            val isNullGroup = raw.int("ty") == 3 && rawLayers.any { it.int("parent") == id }
            val rootId = when {
                isNullGroup -> id
                !raw.string("nm").orEmpty().startsWith("Fx:") ->
                    EffectEngine.effectNullsOf(index, target.layer).lastOrNull()?.let { index.layerRaw(it)?.int("ind") }
                else -> null
            }
            if (rootId != null) {
                rawLayers.forEachIndexed { arrayIndex, candidate ->
                    val candidateId = candidate.int("ind") ?: return@forEachIndexed
                    var parentId = candidate.int("parent")
                    var depth = 0
                    var belongsToGroup = candidateId == rootId
                    while (!belongsToGroup && parentId != null && depth++ < 32) {
                        if (parentId == rootId) belongsToGroup = true
                        else parentId = rawLayers.firstOrNull { it.int("ind") == parentId }?.int("parent")
                    }
                    if (belongsToGroup) layerRefsToDelete[target.layer.scope to candidateId] = LayerRef(target.layer.scope, arrayIndex)
                }
            }
        }
        edit("Delete selected") {
            // Delete nested shape selections deepest-first, then every selected/effect-owned layer in descending array order.
            targets.filterIsInstance<ShapeTarget>()
                .filterNot { shape -> targets.filterIsInstance<LayerTarget>().any { it.layer == shape.layer } }
                .sortedWith(compareBy<ShapeTarget>({ it.ref.layer.scope ?: "" }, { it.ref.layer.index }, { it.ref.path.size }, { it.ref.path.joinToString(",") }))
                .asReversed()
                .forEach { ShapeOps.delete(index, it.ref) }

            layerRefsToDelete.values
                .distinctBy { it.scope to (index.layerRaw(it)?.int("ind") ?: -1) }
                .sortedWith(compareBy<LayerRef>({ it.scope ?: "" }, { it.index }))
                .asReversed()
                .forEach { ref ->
                    val current = index.layerArray(ref.scope)?.items?.getOrNull(ref.index) as? JsonObj
                    if (current != null) {
                        val currentRef = LayerRef(ref.scope, ref.index)
                        ParentOps.releaseChildren(index, currentRef, frame)
                        LayerOps.delete(index, currentRef)
                    }
                }
        }
        select(emptyList())
        return true
    }

    /** Replaces vector artwork and keeps the destination layer's own properties. */
    fun replaceLayerContents(target: LayerRef, source: LayerRef): OpResult {
        val result = edit("Replace layer contents") { LayerOps.replaceContents(index, target, source) }
        if (result is OpResult.Ok) select(listOf(LayerTarget(target)))
        return result
    }

    fun duplicateSelection() {
        val t = selection.singleOrNull() ?: return
        var next: Target? = null
        edit("Duplicate") {
            val r = when (t) { is LayerTarget -> LayerOps.duplicate(index, t.layer); is ShapeTarget -> ShapeOps.duplicate(index, t.ref) }
            (r as? OpResult.Ok)?.ref?.let { ref -> next = when (ref) { is LayerRef -> LayerTarget(ref); is ShapeRef -> ShapeTarget(ref); else -> null } }
        }
        select(listOfNotNull(next ?: t))
    }

    fun move(t: Target, delta: Int): Target {
        var out: Target = t
        edit("Reorder") {
            val r = when (t) { is LayerTarget -> LayerOps.reorder(index, t.layer, t.layer.index + delta); is ShapeTarget -> ShapeOps.move(index, t.ref, delta) }
            (r as? OpResult.Ok)?.ref?.let { ref -> out = when (ref) { is LayerRef -> LayerTarget(ref); is ShapeRef -> ShapeTarget(ref); else -> t } }
        }
        select(listOf(out)); return out
    }

    fun groupSelection(): OpResult {
        val refs = selection.filterIsInstance<ShapeTarget>().map { it.ref }
        if (refs.isEmpty()) return OpResult.Refused(OpResult.Reason.INVALID)
        val r = edit("Group") { ShapeOps.group(index, refs) }
        ((r as? OpResult.Ok)?.ref as? ShapeRef)?.let { select(listOf(ShapeTarget(it))) }
        return r
    }

    fun ungroupSelection(): OpResult {
        val t = selection.singleOrNull() as? ShapeTarget ?: return OpResult.Refused(OpResult.Reason.INVALID)
        val r = edit("Ungroup") { ShapeOps.ungroup(index, t.ref) }
        if (r is OpResult.Ok) select(emptyList())
        return r
    }

    fun moveShapeInto(t: ShapeTarget, group: ShapeTarget): OpResult {
        val r = edit("Move into group") { ShapeOps.moveInto(index, t.ref, group.ref) }
        if (r is OpResult.Ok) select(emptyList()); return r
    }

    fun moveShapeOut(t: ShapeTarget): OpResult { val r = edit("Move out of group") { ShapeOps.moveOut(index, t.ref) }; if (r is OpResult.Ok) select(emptyList()); return r }

    // ---- parent / child ----------------------------------------------------------------------------

    fun parentOf(ref: LayerRef): LayerRef? = ParentOps.parentOf(index, ref)
    fun childrenOf(ref: LayerRef): List<LayerRef> = ParentOps.childrenOf(index, ref)
    fun parentCandidates(children: List<LayerRef>): List<LayerRef> = ParentOps.candidates(index, children)

    /** Links [children] to [parent] (null = detach). They keep their on-screen position when possible. A refusal changes nothing. */
    fun setParent(children: List<LayerRef>, parent: LayerRef?, keepPosition: Boolean = true): ParentResult {
        ParentOps.validate(index, children, parent)?.let { return ParentResult(0, 0, emptyList(), it) }
        var result = ParentResult(0, 0, emptyList())
        edit(if (parent == null) "Detach" else "Parent") { result = ParentOps.setParent(index, children, parent, frame, keepPosition) }
        return result
    }

    /**
     * Ungroups a layer hierarchy. Recursive mode promotes every descendant to the selected
     * layer's former parent. Group transforms must be static identity matrices; otherwise the
     * operation is refused rather than silently changing the composition's appearance.
     */
    fun ungroupLayerHierarchy(ref: LayerRef, recursive: Boolean = false): ParentResult {
        if (index.layerRaw(ref) == null) return ParentResult(0, 0, emptyList(), OpResult.Reason.NOT_FOUND)
        val direct = ParentOps.childrenOf(index, ref)
        if (direct.isEmpty()) return ParentResult(0, 0, emptyList(), OpResult.Reason.INVALID)
        val descendants = ParentOps.descendants(index, ref)
        val moving = if (recursive) descendants.toList().sortedBy { it.index } else direct
        val groupsToRemove = if (recursive) {
            (listOf(ref) + descendants.filter { ParentOps.childrenOf(index, it).isNotEmpty() }).distinct()
        } else listOf(ref)

        val localFrame = Spaces.localFrame(index, ref.scope, frame)
        for (groupRef in groupsToRemove) {
            val raw = index.layerRaw(groupRef) ?: continue
            val ks = raw.obj("ks")
            val transformKeys = listOf("p", "a", "s", "r", "sk", "sa")
            if (transformKeys.any { key ->
                    val prop: JsonObj = ks?.obj(key) ?: return@any false
                    PropWrite.isAnimated(prop)
                } ||
                ir.sina.tgsstudio.renderer.Transforms.of(ks, localFrame) != Affine.IDENTITY
            ) {
                return ParentResult(0, 0, emptyList(), OpResult.Reason.GROUP_HAS_TRANSFORM)
            }
        }

        val parent = ParentOps.parentOf(index, ref)
        val movingIds = moving.mapNotNull { index.layerRaw(it)?.int("ind") }
        var result = ParentResult(0, 0, emptyList())
        edit(if (recursive) "Ungroup all sublayers" else "Ungroup sublayers") {
            result = ParentOps.setParent(index, moving, parent, frame, keepPosition = false)
            if (result.refused == null) {
                // Empty Null containers no longer serve a purpose after their children are promoted.
                val removableIds = groupsToRemove.mapNotNull { groupRef ->
                    val raw = index.layerRaw(groupRef) ?: return@mapNotNull null
                    val isNull = raw.int("ty") == 3
                    val hasEffects = raw.arr("ef")?.items?.isNotEmpty() == true
                    val hasMasks = raw.arr("masksProperties")?.items?.isNotEmpty() == true
                    raw.int("ind")?.takeIf { isNull && !hasEffects && !hasMasks }
                }.toSet()
                val array = index.layerArray(ref.scope)
                val indices = array?.items?.mapIndexedNotNull { i, value ->
                    (value as? JsonObj)?.takeIf { candidate -> candidate.int("ind")?.let { it in removableIds } == true }?.let { i }
                }.orEmpty().sortedDescending()
                indices.forEach { i -> array?.items?.removeAt(i) }
            }
        }
        if (result.refused == null) {
            val array = index.layerArray(ref.scope)
            val selected = movingIds.mapNotNull { id ->
                val at = array?.items?.indexOfFirst { (it as? JsonObj)?.int("ind") == id } ?: -1
                if (at >= 0) LayerTarget(LayerRef(ref.scope, at)) else null
            }
            select(selected)
        }
        return result
    }

    fun createNullParent(children: List<LayerRef>): LayerRef? {
        var created: LayerRef? = null
        var shifted: List<LayerRef> = children
        edit("Create parent") { ParentOps.createNullParent(index, children, frame)?.let { (n, kids, _) -> created = n; shifted = kids } }
        select(shifted.map { LayerTarget(it) })
        return created
    }

    // ---- creating elements -------------------------------------------------------------------------

    private fun addLayer(name: String, cx: Double, cy: Double, color: Rgba?, vararg groups: ir.sina.tgsstudio.document.json.JsonObj): LayerTarget? {
        var ref: LayerRef? = null
        edit("Add $name") {
            val layers = doc.root.arr("layers")
            val layer = Creator.shapeLayer(doc, layers, name, cx, cy, *groups)
            ref = Creator.insertLayer(doc, null, layer)
        }
        return ref?.let { LayerTarget(it).also { t -> select(listOf(t)) } }
    }

    fun addRect(cx: Double, cy: Double, w: Double, h: Double, color: Rgba = Creator.DEFAULT_FILL, roundness: Double = 0.0) =
        addLayer("Rectangle", cx, cy, color, Creator.group("Rectangle", Creator.rectItem(w, h, roundness), Creator.fill(color)))
    fun addEllipse(cx: Double, cy: Double, w: Double, h: Double, color: Rgba = Creator.DEFAULT_FILL) =
        addLayer("Ellipse", cx, cy, color, Creator.group("Ellipse", Creator.ellipseItem(w, h), Creator.fill(color)))
    fun addStar(cx: Double, cy: Double, radius: Double, points: Int = 5, color: Rgba = Creator.DEFAULT_FILL) =
        addLayer("Star", cx, cy, color, Creator.group("Star", Creator.starPath(points, radius, radius * 0.45), Creator.fill(color)))
    fun addPolygon(cx: Double, cy: Double, radius: Double, points: Int = 6, color: Rgba = Creator.DEFAULT_FILL) =
        addLayer("Polygon", cx, cy, color, Creator.group("Polygon", Creator.polygonPath(points, radius), Creator.fill(color)))

    /**
     * Rebuild the generated Star/Polygon contour in-place when its tool setting changes.
     * These shapes are stored as ordinary Bézier paths for Telegram compatibility, so they
     * do not expose a native animated "points" property. Keep the existing contour radius,
     * group transform, fill and layer identity while replacing only the path geometry.
     */
    fun setRegularShapePoints(target: Target, points: Int, star: Boolean): Boolean {
        val count = points.coerceIn(3, 20)
        val groupName = if (star) "Star" else "Polygon"
        var updated = false
        edit(if (star) "Adjust star points" else "Adjust polygon sides") {
            val layer = index.layerRaw(target.layer) ?: return@edit
            fun findPath(items: JsonArr?): JsonObj? {
                for (value in items?.items.orEmpty()) {
                    val item = value as? JsonObj ?: continue
                    if (item.string("ty") != "gr") continue
                    if (item.string("nm") == groupName) {
                        return item.arr("it")?.items?.filterIsInstance<JsonObj>()
                            ?.firstOrNull { it.string("ty") == "sh" }
                    }
                    findPath(item.arr("it"))?.let { return it }
                }
                return null
            }
            val pathItem = findPath(layer.arr("shapes")) ?: return@edit
            val localFrame = Spaces.localFrame(index, target.layer.scope, frame)
            val current = PathEdit.read(pathItem, localFrame) ?: return@edit
            var radius = 0.0
            for (i in 0 until current.count) {
                radius = maxOf(radius, kotlin.math.hypot(current.v[2 * i], current.v[2 * i + 1]))
            }
            if (!radius.isFinite() || radius <= 0.0) return@edit
            val generated = if (star) {
                Creator.starPath(count, radius, radius * 0.45)
            } else {
                Creator.polygonPath(count, radius)
            }
            val geometry = generated.obj("ks")?.deepCopy() ?: return@edit
            pathItem["ks"] = geometry
            updated = true
        }
        return updated
    }

    /** Adds a real empty vector group as a selectable shape layer. */
    fun addEmptyGroup(cx: Double = doc.width / 2.0, cy: Double = doc.height / 2.0) =
        addLayer("Empty Group", cx, cy, null, Creator.group("Empty Group"))

    /** A freeform path drawn in document coordinates (e.g. by the pen tool). */
    fun addFreeform(b: Bezier, color: Rgba = Creator.DEFAULT_FILL, filled: Boolean = b.closed, strokeWidth: Double = 6.0): LayerTarget? {
        if (b.count < 2) return null
        var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        for (i in 0 until b.count) { minX = minOf(minX, b.v[2 * i]); maxX = maxOf(maxX, b.v[2 * i]); minY = minOf(minY, b.v[2 * i + 1]); maxY = maxOf(maxY, b.v[2 * i + 1]) }
        val cx = (minX + maxX) / 2; val cy = (minY + maxY) / 2
        val local = PathOps.translateAll(b, -cx, -cy)
        val items = mutableListOf(Creator.pathItem(local))
        if (filled) items += Creator.fill(color) else items += Creator.stroke(color, strokeWidth)
        return addLayer("Path", cx, cy, color, Creator.group("Path", *items.toTypedArray()))
    }

    /** Layer name used for strokes made with the pen, so the eraser only removes drawn strokes. */
    private val penName = "Pen stroke"

    /**
     * A freehand stroke through [points] (document coordinates) as an editable path layer: round caps, [widthPx],
     * [opacityPct]. With [writeOn] the path also gets Trim Paths so it is drawn gradually from start to end.
     */
    fun addStroke(points: List<Pair<Double, Double>>, color: Rgba, widthPx: Double, opacityPct: Double = 100.0, writeOn: WriteOn? = null): LayerTarget? {
        val own = !history.isGestureOpen                       // one stroke, one undo step (including its write-on animation)
        if (own) history.begin("Draw")
        try { return addStrokeSteps(points, color, widthPx, opacityPct, writeOn) } finally { if (own) { history.commit(); touch() } }
    }

    private fun addStrokeSteps(points: List<Pair<Double, Double>>, color: Rgba, widthPx: Double, opacityPct: Double, writeOn: WriteOn?): LayerTarget? {
        val b = Freehand.fit(points) ?: return null
        var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        for (i in 0 until b.count) { minX = minOf(minX, b.v[2 * i]); maxX = maxOf(maxX, b.v[2 * i]); minY = minOf(minY, b.v[2 * i + 1]); maxY = maxOf(maxY, b.v[2 * i + 1]) }
        val cx = (minX + maxX) / 2; val cy = (minY + maxY) / 2
        val stroke = Creator.stroke(color, widthPx.coerceIn(0.5, 200.0)).also { StyleOps.setOpacity(it, 0.0, opacityPct) }
        val group = Creator.group(penName, Creator.pathItem(PathOps.translateAll(b, -cx, -cy), "Stroke"), stroke)
        val layer = addLayer(penName, cx, cy, color, group) ?: return null
        if (writeOn != null) animateTrim(layer, TrimAnim.DRAW_ON, writeOn.startFrame, writeOn.frames, writeOn.easing)
        return layer
    }

    /** Eraser: removes the topmost pen stroke under (x, y). Call inside [beginGesture]/[endGesture] while dragging. */
    fun eraseStrokeAt(x: Double, y: Double, toleranceDoc: Double): Boolean {
        val hit = Hit.at(scene(), x, y, toleranceDoc) ?: return false
        val layer = index.layer(hit.layer) ?: return false
        if (!layer.name.startsWith(penName)) return false
        ParentOps.releaseChildren(index, hit.layer, frame)
        LayerOps.delete(index, hit.layer)
        selection = emptyList(); touch()
        return true
    }

    /**
     * Imports a complete Lottie/TGS composition as a native precomposition layer.
     * Asset ids are namespaced so image and nested-precomp references cannot collide with the host project.
     */
    fun addTgsComposition(imported: LottieDocument): LayerTarget? {
        val sourceLayers = imported.root.arr("layers") ?: return null
        val assets = doc.root.arr("assets") ?: JsonArr().also { doc.root["assets"] = it }
        val namespace = "import_" + java.util.UUID.randomUUID().toString().replace("-", "") + "_"
        val idMap = linkedMapOf<String, String>()
        val copiedAssets = mutableListOf<JsonObj>()
        val importedAssets = imported.root.arr("assets")?.items?.filterIsInstance<JsonObj>().orEmpty()
        importedAssets.forEachIndexed { i, original ->
            val old = original.string("id") ?: "asset_$i"
            val embeddedData = original.string("p")?.takeIf { it.startsWith("data:") }
            val duplicateImage = if (original.arr("layers") == null && embeddedData != null) {
                (assets.items.filterIsInstance<JsonObj>() + copiedAssets).firstOrNull { existing ->
                    existing.arr("layers") == null &&
                        existing.string("p") == embeddedData &&
                        existing.string("u").orEmpty() == original.string("u").orEmpty() &&
                        existing.int("w") == original.int("w") &&
                        existing.int("h") == original.int("h") &&
                        existing.int("e") == original.int("e")
                }
            } else null
            if (duplicateImage != null) {
                idMap[old] = duplicateImage.string("id") ?: (namespace + old)
            } else {
                val newId = namespace + old
                idMap[old] = newId
                copiedAssets += (original.deepCopy() as JsonObj).also { it.putString("id", newId) }
            }
        }
        val compId = namespace + "composition"

        fun remap(value: JsonValue) {
            when (value) {
                is JsonObj -> {
                    value.string("refId")?.let { old -> idMap[old]?.let { value.putString("refId", it) } }
                    value.fields.values.forEach(::remap)
                }
                is JsonArr -> value.items.forEach(::remap)
                else -> Unit
            }
        }

        copiedAssets.forEach(::remap)
        val copiedLayers = sourceLayers.deepCopy() as JsonArr
        remap(copiedLayers)
        val assetWidth = imported.width.coerceAtLeast(1)
        val assetHeight = imported.height.coerceAtLeast(1)
        val fit = minOf(doc.width.toDouble() / assetWidth, doc.height.toDouble() / assetHeight).coerceIn(0.01, 100.0)
        // Lottie layer time is expressed in the host composition's frame units, while
        // imported keyframes and layer in/out points use the source composition's FPS.
        // Stretch the precomp so one source second remains one host second, and align
        // a non-zero source in-point with the host layer's in-point.
        val sourceFps = imported.frameRate.takeIf { it.isFinite() && it > 0.0 } ?: 60.0
        val hostFps = doc.frameRate.takeIf { it.isFinite() && it > 0.0 } ?: sourceFps
        val timeStretch = (hostFps / sourceFps).takeIf { it.isFinite() && it > 0.0 } ?: 1.0
        val layerStart = doc.inPoint - imported.inPoint * timeStretch
        val layerEnd = minOf(doc.outPoint, layerStart + imported.outPoint.coerceAtLeast(imported.inPoint) * timeStretch)
        val layer = JsonObj().apply {
            putInt("ddd", 0)
            putInt("ind", Creator.nextIndex(doc.root.arr("layers")))
            putInt("ty", 0)
            putString("nm", imported.name?.takeIf { it.isNotBlank() } ?: "Imported TGS")
            putDouble("sr", timeStretch)
            putString("refId", compId)
            this["ks"] = Creator.defaultKs(doc.width / 2.0, doc.height / 2.0).also {
                // A precomp's source coordinate origin is its own top-left corner. Anchor
                // it at the source composition center so positioning it at the host center
                // does not translate the artwork off-canvas.
                it["a"] = staticProp(assetWidth / 2.0, assetHeight / 2.0, 0.0)
                it["s"] = staticProp(fit * 100.0, fit * 100.0, 100.0)
            }
            putInt("ao", 0)
            putDouble("ip", doc.inPoint)
            putDouble("op", layerEnd.coerceAtLeast(doc.inPoint))
            putDouble("st", layerStart)
            putInt("bm", 0)
        }
        edit("Import TGS composition") {
            copiedAssets.forEach { assets.items.add(it) }
            assets.items.add(JsonObj().apply {
                putString("id", compId)
                putString("nm", imported.name ?: "Imported TGS")
                putInt("w", assetWidth)
                putInt("h", assetHeight)
                this["layers"] = copiedLayers
            })
            doc.root.arr("layers")?.items?.add(0, layer)
        }
        val ref = LayerRef(null, 0)
        return if (index.layerRaw(ref) != null) LayerTarget(ref).also { select(listOf(it)) } else null
    }

    /** Replaces only path geometry; destination paint styling and group/object transforms remain intact. */
    fun replacePathGeometry(target: ShapeRef, source: ShapeRef): Boolean {
        val origin = index.shapeRaw(source)?.takeIf { it.string("ty") == "sh" } ?: return false
        val geometry = origin.obj("ks")?.deepCopy() ?: return false
        return replacePathGeometry(target, geometry)
    }

    /** Replaces a path with geometry imported from an external SVG without changing destination styling. */
    fun replacePathGeometry(target: ShapeRef, geometry: JsonValue): Boolean {
        index.shapeRaw(target)?.takeIf { it.string("ty") == "sh" } ?: return false
        edit("Replace path geometry") {
            index.shapeRaw(target)?.let { it["ks"] = geometry.deepCopy() }
        }
        select(listOf(ShapeTarget(target)))
        return true
    }

    /** Replaces one path with one or more imported SVG paths, keeping the destination's paint stack and transforms. */
    fun replacePathGeometries(target: ShapeRef, sources: List<Pair<String, JsonObj>>): Boolean {
        if (sources.isEmpty()) return false
        val destination = index.shapeRaw(target)?.takeIf { it.string("ty") == "sh" } ?: return false
        val parentArray = index.shapeArray(target) ?: return false
        val at = target.path.lastOrNull()?.takeIf { it in parentArray.items.indices } ?: return false
        val template = destination.deepCopy() as? JsonObj ?: return false
        val replacements = sources.mapIndexed { position, (name, geometry) ->
            (template.deepCopy() as JsonObj).also { path ->
                path["ks"] = geometry.deepCopy()
                if (position > 0 && name.isNotBlank()) path.putString("nm", name)
            }
        }
        edit("Replace path with SVG paths") {
            val current = index.shapeArray(target) ?: return@edit
            if (at !in current.items.indices) return@edit
            current.items.removeAt(at)
            replacements.forEachIndexed { offset, item -> current.items.add(at + offset, item) }
        }
        select(listOf(ShapeTarget(ShapeRef(target.layer, target.path.dropLast(1) + at))))
        return true
    }

    /** Adds a raster image as an embedded, standard Lottie image asset and editable image layer. */
    fun addImageAsset(name: String, mime: String, width: Int, height: Int, base64: String): LayerTarget? {
        if (width <= 0 || height <= 0 || base64.isBlank()) return null
        require(mime in setOf("image/png", "image/jpeg", "image/webp")) { "Unsupported image type: $mime" }
        val assets = doc.root.arr("assets") ?: JsonArr().also { doc.root["assets"] = it }
        val id = "sina_image_" + java.util.UUID.randomUUID().toString().replace("-", "")
        val asset = JsonObj().apply {
            putString("id", id); putInt("w", width); putInt("h", height)
            putString("u", ""); putString("p", "data:$mime;base64,$base64"); putInt("e", 1)
        }
        val fit = minOf(doc.width.toDouble() / width, doc.height.toDouble() / height, 1.0).coerceAtLeast(0.01)
        val transform = Creator.defaultKs(doc.width / 2.0, doc.height / 2.0).also {
            it["a"] = JsonParser.parse("""{"a":0,"k":[${width / 2.0},${height / 2.0},0]}""") as JsonObj
            it["s"] = JsonParser.parse("""{"a":0,"k":[${fit * 100.0},${fit * 100.0},100]}""") as JsonObj
        }
        val layer = JsonObj().apply {
            putInt("ddd", 0); putInt("ind", Creator.nextIndex(doc.root.arr("layers"))); putInt("ty", 2)
            putString("nm", name.substringBeforeLast('.').ifBlank { "Image" }); putInt("sr", 1); putString("refId", id)
            this["ks"] = transform; putInt("ao", 0); putDouble("ip", doc.inPoint); putDouble("op", doc.outPoint)
            putInt("st", 0); putInt("bm", 0); putInt("sw", width); putInt("sh", height)
        }
        edit("Import image") { assets.items.add(asset); doc.root.arr("layers")?.items?.add(0, layer) }
        val ref = LayerRef(null, 0)
        return LayerTarget(ref).also { select(listOf(it)) }
    }

    /** Adds PNG/GIF/WebP frames as a single precomposition layer with per-frame timing. */
    fun addImageSequence(name: String, frames: List<RasterFrameAsset>): LayerTarget? {
        require(frames.size in 2..600) { "Image sequence must contain between 2 and 600 frames." }
        require(frames.all { it.width > 0 && it.height > 0 && it.base64.isNotBlank() && it.mime.startsWith("image/") }) {
            "Image sequence contains an invalid frame."
        }
        val totalFrames = frames.sumOf { it.durationFrames.coerceAtLeast(1) }
        require(totalFrames <= 1800) { "Image sequence is longer than 1800 composition frames." }
        val assets = doc.root.arr("assets") ?: JsonArr().also { doc.root["assets"] = it }
        val compId = "sina_sequence_" + java.util.UUID.randomUUID().toString().replace("-", "")
        val compWidth = frames.maxOf { it.width }
        val compHeight = frames.maxOf { it.height }
        val imageAssets = ArrayList<JsonObj>()
        val innerLayers = JsonArr()
        var cursor = 0
        frames.forEachIndexed { index, frameAsset ->
            val imageId = compId + "_frame_" + index
            imageAssets += JsonObj().apply {
                putString("id", imageId); putInt("w", frameAsset.width); putInt("h", frameAsset.height)
                putString("u", ""); putString("p", "data:${frameAsset.mime};base64,${frameAsset.base64}"); putInt("e", 1)
            }
            val fit = minOf(compWidth.toDouble() / frameAsset.width, compHeight.toDouble() / frameAsset.height)
            val transform = Creator.defaultKs(compWidth / 2.0, compHeight / 2.0).also {
                it["a"] = JsonParser.parse("""{"a":0,"k":[${frameAsset.width / 2.0},${frameAsset.height / 2.0},0]}""") as JsonObj
                it["s"] = JsonParser.parse("""{"a":0,"k":[${fit * 100.0},${fit * 100.0},100]}""") as JsonObj
            }
            val duration = frameAsset.durationFrames.coerceAtLeast(1)
            innerLayers.items.add(JsonObj().apply {
                putInt("ddd", 0); putInt("ind", index + 1); putInt("ty", 2)
                putString("nm", frameAsset.name.ifBlank { "Frame ${index + 1}" }); putInt("sr", 1); putString("refId", imageId)
                this["ks"] = transform; putInt("ao", 0); putInt("ip", cursor); putInt("op", cursor + duration)
                putInt("st", 0); putInt("bm", 0); putInt("sw", frameAsset.width); putInt("sh", frameAsset.height)
            })
            cursor += duration
        }
        val precomp = JsonObj().apply {
            putString("id", compId); putString("nm", name); putInt("w", compWidth); putInt("h", compHeight)
            putDouble("fr", doc.frameRate); putInt("ip", 0); putInt("op", totalFrames); this["layers"] = innerLayers
        }
        val fit = minOf(doc.width.toDouble() / compWidth, doc.height.toDouble() / compHeight, 1.0)
        val outerTransform = Creator.defaultKs(doc.width / 2.0, doc.height / 2.0).also {
            it["a"] = JsonParser.parse("""{"a":0,"k":[${compWidth / 2.0},${compHeight / 2.0},0]}""") as JsonObj
            it["s"] = JsonParser.parse("""{"a":0,"k":[${fit * 100.0},${fit * 100.0},100]}""") as JsonObj
        }
        val outerLayer = JsonObj().apply {
            putInt("ddd", 0); putInt("ind", Creator.nextIndex(doc.root.arr("layers"))); putInt("ty", 0)
            putString("nm", name); putInt("sr", 1); putString("refId", compId)
            this["ks"] = outerTransform; putInt("ao", 0); putDouble("ip", doc.inPoint)
            putDouble("op", doc.inPoint + totalFrames); putDouble("st", doc.inPoint); putInt("bm", 0)
        }
        edit("Import image sequence") {
            imageAssets.forEach { assets.items.add(it) }
            assets.items.add(precomp)
            doc.root.arr("layers")?.items?.add(0, outerLayer)
            doc.outPoint = maxOf(doc.outPoint, doc.inPoint + totalFrames)
        }
        val ref = LayerRef(null, 0)
        return LayerTarget(ref).also { select(listOf(it)) }
    }

    /** Adds a real video source as one editable media layer; frames are decoded on demand during preview/export. */
    fun addVideoAsset(name: String, path: String, width: Int, height: Int, posterBase64: String, durationUs: Long): LayerTarget? {
        if (path.isBlank() || width <= 0 || height <= 0 || posterBase64.isBlank()) return null
        val assets = doc.root.arr("assets") ?: JsonArr().also { doc.root["assets"] = it }
        val id = "sina_video_" + java.util.UUID.randomUUID().toString().replace("-", "")
        val asset = JsonObj().apply {
            putString("id", id); putInt("w", width); putInt("h", height); putString("u", "")
            putString("p", "data:image/png;base64,$posterBase64"); putInt("e", 1)
            putString("sinaVideoPath", path); putDouble("sinaDurationSeconds", durationUs.coerceAtLeast(0L) / 1_000_000.0)
        }
        val fit = minOf(doc.width.toDouble() / width, doc.height.toDouble() / height, 1.0).coerceAtLeast(0.01)
        val transform = Creator.defaultKs(doc.width / 2.0, doc.height / 2.0).also {
            it["a"] = JsonParser.parse("""{"a":0,"k":[${width / 2.0},${height / 2.0},0]}""") as JsonObj
            it["s"] = JsonParser.parse("""{"a":0,"k":[${fit * 100.0},${fit * 100.0},100]}""") as JsonObj
        }
        val layer = JsonObj().apply {
            putInt("ddd", 0); putInt("ind", Creator.nextIndex(doc.root.arr("layers"))); putInt("ty", 2)
            putString("nm", name.substringBeforeLast('.').ifBlank { "Video" }); putInt("sr", 1); putString("refId", id)
            this["ks"] = transform; putInt("ao", 0); putDouble("ip", doc.inPoint)
            putInt("st", 0); putInt("bm", 0); putInt("sw", width); putInt("sh", height)
            putDouble("op", minOf(doc.outPoint, doc.inPoint + durationUs / 1_000_000.0 * doc.frameRate))
            putDouble("sinaStartFrame", doc.inPoint)
        }
        edit("Import video") { assets.items.add(asset); doc.root.arr("layers")?.items?.add(0, layer) }
        val ref = LayerRef(null, 0)
        return LayerTarget(ref).also { select(listOf(it)) }
    }

    private fun mediaLayerDisplayName(name: String, fallback: String): String {
        val clean = name.trim()
        val dot = clean.lastIndexOf('.')
        val suffix = clean.substringAfterLast('.', "")
        val withoutExtension = if (dot > 0 && suffix.matches(Regex("[A-Za-z0-9]{1,5}"))) clean.substring(0, dot) else clean
        return withoutExtension.ifBlank { fallback }
    }

    /** Adds an audio file as a timeline row and retains its source for MP4/WebM muxing. */
    fun addAudioTrack(name: String, path: String, durationUs: Long): LayerTarget? {
        if (path.isBlank() || durationUs <= 0L) return null
        val assets = doc.root.arr("assets") ?: JsonArr().also { doc.root["assets"] = it }
        val id = "sina_audio_" + java.util.UUID.randomUUID().toString().replace("-", "")
        val asset = JsonObj().apply {
            putString("id", id); putString("u", ""); putString("p", ""); putInt("e", 0)
            putString("sinaAudioPath", path); putDouble("sinaDurationSeconds", durationUs / 1_000_000.0)
        }
        val start = frame.coerceIn(doc.inPoint, (doc.outPoint - 1.0).coerceAtLeast(doc.inPoint))
        val end = (start + durationUs / 1_000_000.0 * doc.frameRate).coerceAtMost(doc.outPoint)
        val layer = JsonObj().apply {
            putInt("ddd", 0); putInt("ind", Creator.nextIndex(doc.root.arr("layers"))); putInt("ty", 6)
            putString("nm", mediaLayerDisplayName(name, "Audio")); putInt("sr", 1); putString("refId", id)
            this["ks"] = Creator.defaultKs(); putDouble("ip", start); putDouble("op", end); putInt("st", 0); putInt("bm", 0)
            putDouble("sinaStartFrame", start)
        }
        edit("Import audio track") { assets.items.add(asset); doc.root.arr("layers")?.items?.add(0, layer) }
        val ref = LayerRef(null, 0)
        return LayerTarget(ref).also { select(listOf(it)) }
    }

    fun addSvg(svg: String, parent: Target? = null): SvgImportResult? {
        val result = SvgImport.parse(svg)
        if (result.groups.isEmpty()) return result
        if (parent == null) {
            addLayer("SVG", doc.width / 2.0, doc.height / 2.0, null, *result.groups.toTypedArray())
        } else if (insertGroupsAtTarget("SVG", result.groups, parent) == null) {
            return null
        }
        return result
    }

    /**
     * Adds imported vector groups inside the selected shape/layer hierarchy.
     * Shape groups receive native child groups; precompositions receive a new shape layer
     * in their own composition; other layer types receive a zero-offset child layer.
     */
    private fun insertGroupsAtTarget(name: String, groups: List<JsonObj>, parent: Target): LayerTarget? {
        if (groups.isEmpty() || !isLive(parent)) return null
        var created: LayerTarget? = null
        edit("Add $name inside selection") {
            when (parent) {
                is ShapeTarget -> {
                    val raw = index.shapeRaw(parent.ref) ?: return@edit
                    val destination = if (raw.string("ty") == "gr") raw.arr("it") else {
                        val parentPath = parent.ref.path.dropLast(1)
                        if (parentPath.isNotEmpty()) index.shapeRaw(ShapeRef(parent.layer, parentPath))?.arr("it")
                        else index.layerRaw(parent.layer)?.arr("shapes")
                    } ?: return@edit
                    destination.items.addAll(groups)
                    created = LayerTarget(parent.layer)
                }
                is LayerTarget -> {
                    val raw = index.layerRaw(parent.layer) ?: return@edit
                    val type = raw.int("ty") ?: -1
                    if (type == 4) {
                        val shapes = raw.arr("shapes") ?: return@edit
                        shapes.items.addAll(groups)
                        created = LayerTarget(parent.layer)
                    } else if (type == 0) {
                        val compId = raw.string("refId") ?: return@edit
                        val comp = doc.root.arr("assets")?.items?.filterIsInstance<JsonObj>()?.firstOrNull { it.string("id") == compId }
                        val width = comp?.int("w") ?: doc.width
                        val height = comp?.int("h") ?: doc.height
                        val layer = Creator.shapeLayer(doc, index.layerArray(compId), name, width / 2.0, height / 2.0, *groups.toTypedArray())
                        created = Creator.insertLayer(doc, compId, layer)?.let(::LayerTarget)
                    } else {
                        val parentId = raw.int("ind") ?: return@edit
                        val scope = parent.layer.scope
                        val layers = index.layerArray(scope) ?: return@edit
                        fun isDescendant(candidate: JsonObj): Boolean {
                            var id = candidate.int("parent")
                            var depth = 0
                            while (id != null && depth++ < 64) {
                                if (id == parentId) return true
                                id = layers.items.filterIsInstance<JsonObj>().firstOrNull { it.int("ind") == id }?.int("parent")
                            }
                            return false
                        }
                        val lastChild = layers.items.filterIsInstance<JsonObj>().mapIndexedNotNull { i, candidate ->
                            i.takeIf { isDescendant(candidate) }
                        }.maxOrNull() ?: parent.layer.index
                        val layer = Creator.shapeLayer(doc, layers, name, 0.0, 0.0, *groups.toTypedArray()).also { it.putInt("parent", parentId) }
                        created = Creator.insertLayer(doc, scope, layer, lastChild + 1)?.let(::LayerTarget)
                    }
                }
            }
        }
        created?.let { select(listOf(it)) }
        return created
    }

    /** Adds text as hand-drawn centerline strokes ([lines] extracted from a rendered mask by [Skeleton]). */
    private fun tagEditableText(
        group: JsonObj, sourceText: String?, fontSize: Double, lineSpacing: Double, fontPath: String?,
        bold: Boolean, italic: Boolean, color: Rgba, filled: Boolean,
        fontWeight: Int = if (bold) 700 else 400, tracking: Double = 0.0, alignment: Int = 2,
    ) {
        if (sourceText.isNullOrEmpty()) return
        group.putString("sinaText", sourceText)
        group.putDouble("sinaTextSize", fontSize)
        group.putDouble("sinaTextLeading", lineSpacing)
        group.putString("sinaTextFont", fontPath.orEmpty())
        group.putInt("sinaTextBold", if (bold) 1 else 0)
        group.putInt("sinaTextWeight", fontWeight.coerceIn(100, 900))
        group.putDouble("sinaTextTracking", tracking.coerceIn(-100.0, 200.0))
        group.putInt("sinaTextAlignment", alignment.coerceIn(0, 2))
        group.putInt("sinaTextItalic", if (italic) 1 else 0)
        group.putInt("sinaTextMode", if (filled) 1 else 0)
        group.putDouble("sinaTextColorR", color.r)
        group.putDouble("sinaTextColorG", color.g)
        group.putDouble("sinaTextColorB", color.b)
        group.putDouble("sinaTextColorA", color.a)
    }

    fun addCenterlineText(
        lines: Centerline, scale: Double, color: Rgba, name: String = "Text", parent: Target? = null,
        sourceText: String? = null, fontSize: Double = 220.0, lineSpacing: Double = 1.0,
        fontPath: String? = null, bold: Boolean = false, italic: Boolean = false,
        fontWeight: Int = if (bold) 700 else 400, tracking: Double = 0.0, alignment: Int = 2,
    ): LayerTarget? {
        val (g, _) = CenterlineShape.group(lines, scale, color, name) ?: return null
        tagEditableText(g, sourceText, fontSize, lineSpacing, fontPath, bold, italic, color, false, fontWeight, tracking, alignment)
        return if (parent == null) addLayer(name, doc.width / 2.0, doc.height / 2.0, color, g)
        else insertGroupsAtTarget(name, listOf(g), parent)
    }

    /** Adds imported/system font glyphs as filled vector contours with persistent editable source text. */
    fun addOutlinedText(
        contours: List<Bezier>, scale: Double, color: Rgba, name: String = "Text", parent: Target? = null,
        sourceText: String? = null, fontSize: Double = 220.0, lineSpacing: Double = 1.0,
        fontPath: String? = null, bold: Boolean = false, italic: Boolean = false,
        fontWeight: Int = if (bold) 700 else 400, tracking: Double = 0.0, alignment: Int = 2,
    ): LayerTarget? {
        if (contours.isEmpty()) return null
        var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE
        var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        contours.forEach { path ->
            for (i in 0 until path.count) {
                minX = minOf(minX, path.v[i * 2]); maxX = maxOf(maxX, path.v[i * 2])
                minY = minOf(minY, path.v[i * 2 + 1]); maxY = maxOf(maxY, path.v[i * 2 + 1])
            }
        }
        val cx = (minX + maxX) / 2.0
        val cy = (minY + maxY) / 2.0
        val items = contours.mapIndexed { index, path ->
            val vertices = DoubleArray(path.v.size) { i ->
                (path.v[i] - if (i % 2 == 0) cx else cy) * scale
            }
            Creator.pathItem(Bezier(true, vertices, DoubleArray(vertices.size), DoubleArray(vertices.size)), "Glyph contour ${index + 1}")
        } + Creator.fill(color)
        val group = Creator.group(name, *items.toTypedArray())
        tagEditableText(group, sourceText, fontSize, lineSpacing, fontPath, bold, italic, color, true, fontWeight, tracking, alignment)
        return if (parent == null) addLayer(name, doc.width / 2.0, doc.height / 2.0, color, group)
        else insertGroupsAtTarget(name, listOf(group), parent)
    }

    fun replaceOutlinedText(
        target: ShapeTarget, contours: List<Bezier>, scale: Double, color: Rgba, name: String,
        sourceText: String, fontSize: Double, lineSpacing: Double, fontPath: String?, bold: Boolean, italic: Boolean,
        fontWeight: Int = if (bold) 700 else 400, tracking: Double = 0.0, alignment: Int = 2,
    ): Boolean {
        if (contours.isEmpty()) return false
        var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE
        var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        contours.forEach { path ->
            for (i in 0 until path.count) {
                minX = minOf(minX, path.v[i * 2]); maxX = maxOf(maxX, path.v[i * 2])
                minY = minOf(minY, path.v[i * 2 + 1]); maxY = maxOf(maxY, path.v[i * 2 + 1])
            }
        }
        val cx = (minX + maxX) / 2.0; val cy = (minY + maxY) / 2.0
        val items = contours.mapIndexed { index, path ->
            val vertices = DoubleArray(path.v.size) { i -> (path.v[i] - if (i % 2 == 0) cx else cy) * scale }
            Creator.pathItem(Bezier(true, vertices, DoubleArray(vertices.size), DoubleArray(vertices.size)), "Glyph contour ${index + 1}")
        } + Creator.fill(color)
        val group = Creator.group(name, *items.toTypedArray())
        tagEditableText(group, sourceText, fontSize, lineSpacing, fontPath, bold, italic, color, true, fontWeight, tracking, alignment)
        return replaceEditableText(target, group)
    }

    fun replaceCenterlineText(
        target: ShapeTarget, lines: Centerline, scale: Double, color: Rgba, name: String,
        sourceText: String, fontSize: Double, lineSpacing: Double, fontPath: String?, bold: Boolean, italic: Boolean,
        fontWeight: Int = if (bold) 700 else 400, tracking: Double = 0.0, alignment: Int = 2,
    ): Boolean {
        val (group, _) = CenterlineShape.group(lines, scale, color, name) ?: return false
        tagEditableText(group, sourceText, fontSize, lineSpacing, fontPath, bold, italic, color, false, fontWeight, tracking, alignment)
        return replaceEditableText(target, group)
    }

    /** Replace one editable text group while retaining its location in the layer/group tree. */
    fun replaceEditableText(target: ShapeTarget, group: JsonObj): Boolean {
        val current = index.shapeRaw(target.ref) ?: return false
        if (current.string("sinaText").isNullOrBlank()) return false
        val array = index.shapeArray(target.ref) ?: return false
        val slot = target.ref.path.lastOrNull() ?: return false
        if (slot !in array.items.indices) return false
        val oldTransform = current.arr("it")?.items?.filterIsInstance<JsonObj>()?.lastOrNull { it.string("ty") == "tr" }
        val newItems = group.arr("it")
        val newTransformIndex = newItems?.items?.indexOfLast { (it as? JsonObj)?.string("ty") == "tr" } ?: -1
        if (oldTransform != null && newTransformIndex >= 0) {
            newItems!!.items[newTransformIndex] = oldTransform.deepCopy()
        }
        edit("Edit text") { array.items[slot] = group }
        select(listOf(target))
        return true
    }

    /** Keep the generated vector paths and discard the source-text editing metadata. */
    fun convertEditableTextToShapes(target: ShapeTarget): Boolean {
        val raw = index.shapeRaw(target.ref) ?: return false
        if (raw.string("sinaText").isNullOrBlank()) return false
        edit("Convert text to shapes") {
            listOf("sinaText", "sinaTextSize", "sinaTextLeading", "sinaTextFont", "sinaTextBold", "sinaTextWeight", "sinaTextTracking", "sinaTextAlignment", "sinaTextItalic", "sinaTextMode", "sinaTextColorR", "sinaTextColorG", "sinaTextColorB", "sinaTextColorA")
                .forEach { raw.fields.remove(it) }
        }
        return true
    }


    /**
     * Converts a native Lottie text layer to editable vector contours without changing
     * its layer transform, timing, parenting, matte or blend properties. Geometry is
     * supplied by the Android text shaper so this module remains UI/platform independent.
     */
    fun convertLiveTextLayerToShapes(ref: LayerRef, paths: List<Bezier>, color: Rgba, strokeColor: Rgba? = null, strokeWidth: Double = 0.0): Boolean {
        val existing = index.layerRaw(ref) ?: return false
        if (existing.int("ty") != 5 || paths.isEmpty()) return false
        edit("Convert live text layer to shapes") {
            val layer = index.layerRaw(ref) ?: return@edit
            val pathItems = paths.mapIndexed { i, path -> Creator.pathItem(path, "Glyph contour ${i + 1}") }
            val paintItems = buildList {
                addAll(pathItems)
                add(Creator.fill(color))
                if (strokeColor != null && strokeWidth > 0.0) add(Creator.stroke(strokeColor, strokeWidth.coerceIn(0.1, 256.0)))
            }
            val group = Creator.group(
                layer.string("nm")?.takeIf(String::isNotBlank) ?: "Text outlines",
                *paintItems.toTypedArray(),
            )
            layer.putInt("ty", 4)
            layer["shapes"] = JsonArr(mutableListOf<JsonValue>(group))
            layer.fields.remove("t")
            layer.putString("_amTextConverted", "1")
        }
        return true
    }

    // ---- path (node) editing -----------------------------------------------------------------------

    /** The `sh` item the node editor works on for the current selection (a path, or a group's first path). */
    fun pathShape(): ShapeRef? {
        val t = selection.singleOrNull() ?: return null
        return when (t) {
            is ShapeTarget -> {
                val raw = index.shapeRaw(t.ref) ?: return null
                when (raw.string("ty")) {
                    "sh" -> t.ref
                    "gr" -> raw.arr("it")?.items?.indexOfFirst { it is ir.sina.tgsstudio.document.json.JsonObj && it.string("ty") == "sh" }?.takeIf { it >= 0 }?.let { ShapeRef(t.ref.layer, t.ref.path + it) }
                    else -> null
                }
            }
            is LayerTarget -> null
        }
    }

    /** True when the selection holds a rectangle/ellipse/star that can be converted into an editable path. */
    fun convertibleShape(): ShapeRef? {
        val t = selection.singleOrNull() as? ShapeTarget ?: return null
        val raw = index.shapeRaw(t.ref) ?: return null
        if (raw.string("ty") != "gr") return if (raw.string("ty") in setOf("rc", "el", "sr")) t.ref else null
        val i = raw.arr("it")?.items?.indexOfFirst { it is ir.sina.tgsstudio.document.json.JsonObj && it.string("ty") in setOf("rc", "el", "sr") } ?: -1
        return if (i >= 0) ShapeRef(t.ref.layer, t.ref.path + i) else null
    }

    fun convertToPath(): Boolean {
        val ref = convertibleShape() ?: return false
        edit("Convert to path") { index.shapeArray(ref)?.let { PathEdit.convertToPath(it, ref.path.last(), Spaces.localFrame(index, ref.layer.scope, frame)) } }
        return true
    }

    fun pathBezier(ref: ShapeRef): Bezier? = index.shapeRaw(ref)?.let { PathEdit.read(it, Spaces.localFrame(index, ref.layer.scope, frame)) }

    /**
     * Resolve a motion contour from either an editable Bézier path or a native vector primitive.
     * Primitive conversion is performed on a deep copy: selecting a rectangle, ellipse or star as
     * a motion path must never replace or otherwise mutate the user's original artwork.
     */
    fun motionPathBezier(ref: ShapeRef): Bezier? {
        val raw = index.shapeRaw(ref) ?: return null
        val localFrame = Spaces.localFrame(index, ref.layer.scope, frame)
        if (raw.string("ty") == "sh") return PathEdit.read(raw, localFrame)
        if (raw.string("ty") !in setOf("rc", "el", "sr")) return null
        val temporary = JsonArr(mutableListOf<JsonValue>(raw.deepCopy()))
        val converted = PathEdit.convertToPath(temporary, 0, localFrame) ?: return null
        return PathEdit.read(converted, localFrame)
    }

    /** Resolve the first usable motion contour in a selected layer subtree, including
     * parent-linked child layers and arbitrarily nested shape groups. */
    private fun firstBezierPathTarget(layer: LayerRef): ShapeTarget? {
        val candidateLayers = listOf(layer) + ParentOps.descendants(index, layer)
        for (candidateLayer in candidateLayers) {
            val roots = index.layerRaw(candidateLayer)?.arr("shapes") ?: continue
            fun find(items: JsonArr?, parentPath: List<Int>): ShapeRef? {
                for ((itemIndex, value) in items?.items.orEmpty().withIndex()) {
                    val item = value as? JsonObj ?: continue
                    val path = parentPath + itemIndex
                    if (item.string("ty") in setOf("sh", "rc", "el", "sr") &&
                        motionPathBezier(ShapeRef(candidateLayer, path)) != null
                    ) return ShapeRef(candidateLayer, path)
                    if (item.string("ty") == "gr") find(item.arr("it"), path)?.let { return it }
                }
                return null
            }
            find(roots, emptyList())?.let { return ShapeTarget(it) }
        }
        return null
    }
    /** Matrix from the path's coordinates to document space. */
    fun pathToDoc(ref: ShapeRef): ir.sina.tgsstudio.renderer.Affine {
        val parent = ShapeTarget(ref)
        return Spaces.parentToDoc(index, parent, frame)
    }

    fun writePath(ref: ShapeRef, b: Bezier) { index.shapeRaw(ref)?.let { PathEdit.write(it, Spaces.localFrame(index, ref.layer.scope, frame), b) }; touch() }

    fun structuralPathEdit(ref: ShapeRef, label: String, f: (Bezier) -> Bezier?): Boolean {
        var ok = false
        edit(label) { ok = index.shapeRaw(ref)?.let { PathEdit.structural(it, Spaces.localFrame(index, ref.layer.scope, frame), f) } ?: false }
        return ok
    }

    // ---- effects -----------------------------------------------------------------------------------

    /** Applies [kind] to every selected layer (shape targets use their layer). The selection follows the layers, whose refs may shift. */
    fun applyEffect(kind: EffectKind, params: EffectParams): EffectResult {
        val layers = selection.map { LayerTarget(it.layer) }.distinct()
        // Prefer an explicitly selected shape. For Layers-panel selection, resolve the first
        // selected layer containing an editable Bézier path as the path source.
        val selectedPath = selection.filterIsInstance<ShapeTarget>().firstOrNull()
            ?: if (kind == EffectKind.MOVE_ALONG_PATH && layers.size >= 2) {
                // In the Layers panel the target object is stacked above its motion-path layer.
                // Lottie stores the upper layer at the smaller index, so resolve the lowest
                // selected layer that contains a usable contour instead of trusting selection order.
                selection.filterIsInstance<LayerTarget>()
                    .mapNotNull { firstBezierPathTarget(it.layer) }
                    .maxByOrNull { it.ref.layer.index }
            } else null
        var result = EffectResult(layers, emptySet(), 0)
        edit("Effect: ${kind.title}") { result = EffectEngine.apply(this, layers, kind, params, selectedPath) }
        if (result.applied > 0) select(result.targets)
        return result
    }

    fun effectNullsOf(layer: LayerRef): List<LayerRef> = EffectEngine.effectNullsOf(index, layer)

    fun removeEffectNull(nullRef: LayerRef): Boolean {
        val sourceId = ParentOps.childrenOf(index, nullRef).firstNotNullOfOrNull { child ->
            val raw = index.layerRaw(child) ?: return@firstNotNullOfOrNull null
            if (raw.string("nm").orEmpty().startsWith(EffectEngine.FX_PREFIX)) null else raw.int("ind")
        }
        var ok = false
        edit("Remove effect") { ok = EffectEngine.removeEffectNull(this, nullRef) }
        val sourceIndex = if (ok && sourceId != null) {
            index.layerArray(nullRef.scope)?.items?.indexOfFirst { (it as? JsonObj)?.int("ind") == sourceId } ?: -1
        } else -1
        if (sourceIndex >= 0) select(listOf(LayerTarget(LayerRef(nullRef.scope, sourceIndex)))) else select(emptyList())
        return ok
    }

    // ---- trim paths --------------------------------------------------------------------------------

    private fun trimGroups(t: Target): List<ir.sina.tgsstudio.document.json.JsonObj> = when (t) {
        is LayerTarget -> index.layerRaw(t.layer)?.let { TrimOps.groupsOfLayer(it) }.orEmpty()
        is ShapeTarget -> {
            val raw = index.shapeRaw(t.ref)
            val group = if (raw?.string("ty") == "gr") raw else t.ref.parent?.let { index.shapeRaw(it) }
            listOfNotNull(group)
        }
    }

    fun canTrim(t: Target): Boolean = trimGroups(t).isNotEmpty()
    fun hasTrim(t: Target): Boolean = trimGroups(t).any { TrimOps.find(it) != null }
    fun trimItem(t: Target): ir.sina.tgsstudio.document.json.JsonObj? = trimGroups(t).firstNotNullOfOrNull { TrimOps.find(it) }

    fun addTrim(t: Target): Boolean { var ok = false; edit("Add trim paths") { ok = trimGroups(t).count { TrimOps.ensure(it) != null } > 0 }; return ok }
    fun removeTrim(t: Target) = edit("Remove trim paths") { trimGroups(t).forEach { TrimOps.remove(it) } }

    /** Adds trim paths where missing and plays [mode] over [frames] frames starting at [startFrame] (document frames). */
    fun animateTrim(t: Target, mode: TrimAnim, startFrame: Double = frame, frames: Double, easing: Easing = Easing.EASE_IN_OUT): Boolean {
        var ok = false
        edit("Trim animation") {
            val lf = Spaces.localFrame(index, t.layer.scope, startFrame)
            for (g in trimGroups(t)) { val trim = TrimOps.ensure(g) ?: continue; TrimOps.animate(trim, mode, lf, frames, easing); ok = true }
        }
        return ok
    }

    // ---- keyframes ---------------------------------------------------------------------------------

    fun animatedProps(t: Target): List<PropEntry> = AnimatedProps.of(index, t)

    fun addKeyframe(p: PropEntry, scope: String? = null) = edit("Add keyframe") { KeyframeOps.addAt(p.prop, Spaces.localFrame(index, scope, frame), p.kind == PropKind.PATH) }
    fun removeKeyframe(p: PropEntry, i: Int) = edit("Delete keyframe") { KeyframeOps.remove(p.prop, i) }
    /** Deletes a set of keyframes from one property; callers can wrap multiple rows in one gesture. */
    fun removeKeyframes(p: PropEntry, indices: List<Int>) = edit("Delete keyframes") {
        indices.distinct().sortedDescending().forEach { i -> KeyframeOps.remove(p.prop, i) }
    }
    fun moveKeyframe(p: PropEntry, i: Int, toFrame: Double) = edit("Move keyframe") { KeyframeOps.move(p.prop, i, toFrame.coerceIn(doc.inPoint, doc.outPoint)) }
    fun setKeyframeValue(p: PropEntry, i: Int, v: DoubleArray) = edit("Keyframe value") { KeyframeOps.setValues(p.prop, i, v) }
    fun setInterpolation(p: PropEntry, i: Int, m: Interp) = edit("Interpolation") { KeyframeOps.setInterpolation(p.prop, i, m) }
    fun setEasing(p: PropEntry, i: Int, e: Easing) = edit("Easing") { KeyframeOps.setEasing(p.prop, i, e) }
    fun pasteKeyframe(p: PropEntry, kf: ir.sina.tgsstudio.document.json.JsonObj) = edit("Paste keyframe") { KeyframeOps.paste(p.prop, kf, frame) }
    fun valueAt(p: PropEntry): DoubleArray? = PropEval.values(p.prop, frame)

    /** Removes a property's animation while preserving its evaluated value at the current document frame. */
    fun clearPropertyAnimation(p: PropEntry, atFrame: Double, scope: String? = null): Boolean {
        if (!p.isAnimated) return false
        var cleared = false
        edit("Remove property keyframes") {
            val localFrame = Spaces.localFrame(index, scope, atFrame)
            when (p.kind) {
                PropKind.PATH -> {
                    val path = PropEval.path(p.prop, localFrame) ?: return@edit
                    p.prop["k"] = bezierJson(path)
                }
                else -> {
                    val values = PropEval.values(p.prop, localFrame) ?: return@edit
                    val old = p.prop["k"]
                    p.prop["k"] = if (old is ir.sina.tgsstudio.document.json.JsonNum && values.size == 1) jn(values[0]) else jarr(values)
                }
            }
            p.prop.putInt("a", 0)
            cleared = true
        }
        return cleared
    }

    fun setFrameRate(fps: Double) = edit("Frame rate") { doc.frameRate = fps.coerceIn(1.0, 120.0) }

    /** Changes the composition work area without deleting keyframes outside the new range. */
    fun setWorkArea(startFrame: Double, endFrame: Double) = edit("Work area") {
        val start = startFrame.coerceAtLeast(0.0)
        val end = endFrame.coerceAtLeast(start + 1.0)
        doc.inPoint = start
        doc.outPoint = end
        frame = frame.coerceIn(start, end - 1.0)
    }
}

private typealias JsonObjOrNull = ir.sina.tgsstudio.document.json.JsonObj?

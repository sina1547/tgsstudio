package ir.sina.tgsstudio.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import ir.sina.tgsstudio.data.AppPrefs
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.editor.EditorSession
import ir.sina.tgsstudio.editor.PathOps
import ir.sina.tgsstudio.renderer.Bezier
import ir.sina.tgsstudio.renderer.Rgba
import ir.sina.tgsstudio.editor.Target
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class Tool { SELECT, HAND, PEN, NODE, ADD_NODE, DELETE_NODE, SMOOTH_NODE, CORNER_NODE, LINE, RECT, ELLIPSE, STAR, POLYGON, ARC, SPIRAL, DRAW, ERASE }
enum class Workspace { DESIGN, ANIMATION, ADVANCED }
enum class PanelTab { LAYERS, TIMELINE, EFFECTS, PROPERTIES }

private data class ToolSettingsSnapshot(
    val constrainShape: Boolean,
    val drawFromCenter: Boolean,
    val multiSelect: Boolean,
    val starPoints: Int,
    val polygonSides: Int,
    val rectRoundness: Float,
    val arcDegrees: Int,
    val spiralTurns: Int,
    val snapToGrid: Boolean,
    val penColor: Rgba,
    val penWidth: Float,
    val penOpacity: Float,
    val penWriteOn: Boolean,
    val penFill: Boolean,
    val penSpeed: Float,
    val pathTouchCursor: Offset,
    val pathTouchSensitivity: Float,
    val pathTouchHandleMode: Int,
    val nodeIndex: Int,
)

/**
 * UI state of one open project. The document itself lives in [session] (pure Kotlin); this class only
 * holds what the screen needs: tool, panels, playback, viewport. Call [changed] after touching the session.
 */
class EditorState(val projectId: String, var projectName: String, val session: EditorSession, private val prefs: AppPrefs) {
    /** Bumped on every document/selection change so composables re-read the session. */
    var tick by mutableIntStateOf(0)
        private set
    fun changed() { syncGradientEditingSelection(); tick++ }
    inline fun <T> act(block: EditorSession.() -> T): T { val r = session.block(); changed(); return r }

    /** Clear any stale transient notice before applying a layer visibility change. */
    fun setLayerVisibility(target: Target, hidden: Boolean) {
        message = null
        act { setHidden(target, hidden) }
    }

    private var currentTool by mutableStateOf(Tool.SELECT)
    var tool: Tool
        get() = currentTool
        set(value) {
            if (toolSettingsOpen) confirmToolSettings()
            currentTool = value
            if (value != Tool.SELECT) gradientEditTarget = null
            if (value != Tool.LINE) pathTouchLineStart = null
            if (value in setOf(Tool.LINE, Tool.RECT, Tool.ELLIPSE, Tool.STAR, Tool.POLYGON, Tool.ARC, Tool.SPIRAL)) {
                createDefaultToolObject(value)
            }
            openToolSettings()
        }
    var gradientEditTarget by mutableStateOf<Target?>(null)
    fun syncGradientEditingSelection() {
        if (gradientEditTarget != null && session.selection.singleOrNull() != gradientEditTarget) {
            gradientEditTarget = null
        }
    }
    var toolsDrawerOpen by mutableStateOf(false)
    var toolSettingsOpen by mutableStateOf(false)
    var toolSettingsOffset by mutableStateOf(Offset.Zero)
    var touchpadWindowOpen by mutableStateOf(false)
    var touchpadWindowOffset by mutableStateOf(Offset.Zero)

    private var toolSettingsSnapshot: ToolSettingsSnapshot? = null

    /** Start a transactional edit scope for the floating settings window. */
    fun openToolSettings() {
        if (toolSettingsOpen) return
        toolSettingsSnapshot = ToolSettingsSnapshot(
            constrainShape, drawFromCenter, multiSelect, starPoints, polygonSides,
            rectRoundness, arcDegrees, spiralTurns, snapToGrid, penColor, penWidth,
            penOpacity, penWriteOn, penFill, penSpeed, pathTouchCursor,
            pathTouchSensitivity, pathTouchHandleMode, nodeIndex,
        )
        toolSettingsOffset = Offset.Zero
        touchpadWindowOffset = Offset.Zero
        touchpadWindowOpen = session.selection.isNotEmpty() || currentTool in PATH_TOUCHPAD_TOOLS
        toolSettingsOpen = true
        session.beginGesture("Tool settings")
    }

    /** Keep all edits made in the floating window as one undoable operation. */
    fun confirmToolSettings() {
        if (session.history.isGestureOpen) session.endGesture()
        toolSettingsSnapshot = null
        toolSettingsOpen = false
        changed()
    }

    /** Roll back document edits and local tool defaults changed before confirmation. */
    fun cancelToolSettings() {
        if (session.history.isGestureOpen) session.cancelGesture()
        toolSettingsSnapshot?.let { snapshot ->
            constrainShape = snapshot.constrainShape
            drawFromCenter = snapshot.drawFromCenter
            multiSelect = snapshot.multiSelect
            starPoints = snapshot.starPoints
            polygonSides = snapshot.polygonSides
            rectRoundness = snapshot.rectRoundness
            arcDegrees = snapshot.arcDegrees
            spiralTurns = snapshot.spiralTurns
            persistSnapToGrid(snapshot.snapToGrid)
            penColor = snapshot.penColor
            penWidth = snapshot.penWidth
            penOpacity = snapshot.penOpacity
            penWriteOn = snapshot.penWriteOn
            penFill = snapshot.penFill
            penSpeed = snapshot.penSpeed
            pathTouchCursor = snapshot.pathTouchCursor
            pathTouchSensitivity = snapshot.pathTouchSensitivity
            pathTouchHandleMode = snapshot.pathTouchHandleMode
            nodeIndex = snapshot.nodeIndex
        }
        toolSettingsSnapshot = null
        toolSettingsOpen = false
        changed()
    }

    fun openToolSettingsForSelection() {
        if (session.selection.isEmpty()) return
        currentTool = Tool.SELECT
        gradientEditTarget = null
        pathTouchLineStart = null
        openToolSettings()
    }

    var constrainShape by mutableStateOf(false)
    var drawFromCenter by mutableStateOf(false)
    // Parametric shape defaults; each creation uses the current values.
    var starPoints by mutableIntStateOf(5)
    var polygonSides by mutableIntStateOf(6)
    var rectRoundness by mutableFloatStateOf(0f)
    var arcDegrees by mutableIntStateOf(270)
    var spiralTurns by mutableIntStateOf(3)
    fun openToolsDrawer() { toolsDrawerOpen = true }

    /** Create a centered starter object at half the composition width and height when a shape tool is activated. */
    private fun createDefaultToolObject(value: Tool) {
        val width = session.doc.width * 0.5
        val height = session.doc.height * 0.5
        val cx = session.doc.width / 2.0
        val cy = session.doc.height / 2.0
        val radius = minOf(width, height) / 2.0
        act {
            val created = when (value) {
                Tool.LINE -> addFreeform(
                    Bezier(false, doubleArrayOf(cx - width / 2.0, cy - height / 2.0, cx + width / 2.0, cy + height / 2.0), DoubleArray(4), DoubleArray(4)),
                    filled = false,
                )
                Tool.RECT -> addRect(cx, cy, width, height, roundness = 0.0)
                Tool.ELLIPSE -> addEllipse(cx, cy, width, height)
                Tool.STAR -> addStar(cx, cy, radius, points = starPoints)
                Tool.POLYGON -> addPolygon(cx, cy, radius, points = polygonSides)
                Tool.ARC -> addFreeform(defaultParametricPath(cx, cy, radius, arcDegrees, 1, false), filled = false)
                Tool.SPIRAL -> addFreeform(defaultParametricPath(cx, cy, radius, 360 * spiralTurns, spiralTurns, true), filled = false)
                else -> null
            }
            created?.let { select(listOf(it)) }
        }
    }

    /** Rebuilds the selected generated arc/spiral path as its live tool slider changes. */
    fun updateParametricToolPath(value: Tool) {
        if (value != Tool.ARC && value != Tool.SPIRAL) return
        val target = session.selection.singleOrNull() as? ir.sina.tgsstudio.editor.LayerTarget ?: return
        val layer = session.index.layerRaw(target.layer) ?: return
        val shapes = layer.arr("shapes")?.items.orEmpty()
        val groupIndex = shapes.indexOfFirst { item ->
            val group = item as? JsonObj ?: return@indexOfFirst false
            group.string("ty") == "gr" && group.arr("it")?.items?.any { (it as? JsonObj)?.string("ty") == "sh" } == true
        }
        if (groupIndex < 0) return
        val group = shapes[groupIndex] as? JsonObj ?: return
        val pathIndex = group.arr("it")?.items?.indexOfFirst { (it as? JsonObj)?.string("ty") == "sh" } ?: -1
        if (pathIndex < 0) return
        val ref = ir.sina.tgsstudio.document.ShapeRef(target.layer, listOf(groupIndex, pathIndex))
        val cx = session.doc.width / 2.0
        val cy = session.doc.height / 2.0
        val radius = minOf(session.doc.width, session.doc.height) * 0.25
        val path = defaultParametricPath(cx, cy, radius, if (value == Tool.ARC) arcDegrees else 360 * spiralTurns, spiralTurns, value == Tool.SPIRAL)
        val local = PathOps.translateAll(path, -cx, -cy)
        act { edit("Adjust ${value.name.lowercase()}") { writePath(ref, local) } }
    }

    var showGrid by mutableStateOf(prefs.showGrid)
    var showRulers by mutableStateOf(prefs.showRulers)
    var snapToGrid by mutableStateOf(prefs.snapToGrid)
    var gridSpacing by mutableFloatStateOf(prefs.gridSpacing)
    fun persistShowGrid(value: Boolean) { showGrid = value; prefs.showGrid = value }
    fun persistShowRulers(value: Boolean) { showRulers = value; prefs.showRulers = value }
    fun persistSnapToGrid(value: Boolean) { snapToGrid = value; prefs.snapToGrid = value }
    fun persistGridSpacing(value: Float) { gridSpacing = value.coerceIn(5f, 500f); prefs.gridSpacing = gridSpacing }

    /** Empty background restores the transparent checkerboard; six hex digits set a solid composition background. */
    fun setCanvasBackground(hex: String?) {
        val normalized = hex?.trim()?.removePrefix("#")?.takeIf { it.matches(Regex("^[0-9A-Fa-f]{6}$")) }
        act {
            edit("Set canvas background") {
                if (normalized == null) doc.root.fields.remove("bg")
                else doc.root.putString("bg", normalized)
            }
        }
    }
    var workspace by mutableStateOf(runCatching { Workspace.valueOf(prefs.workspace.uppercase()) }.getOrDefault(Workspace.DESIGN))
    var panel by mutableStateOf<PanelTab?>(if (prefs.panelOpen) (runCatching { PanelTab.valueOf(prefs.openPanel.uppercase()) }.getOrNull() ?: PanelTab.TIMELINE) else PanelTab.TIMELINE)
    var panelHeightDp by mutableFloatStateOf(prefs.panelHeightDp)
    var previewMode by mutableStateOf(false)
    var multiSelect by mutableStateOf(false)
    /** Timeline tree state: generated effect layers are collapsed under their controller by default. */
    var expandedLayerGroups by mutableStateOf<Set<Int>>(emptySet())
    var collapsedLayerGroups by mutableStateOf<Set<Int>>(emptySet())
    /** Layer whose animation-property tracks are expanded in the timeline. */
    var expandedAnimationLayers by mutableStateOf<Set<Int>>(emptySet())
    var message by mutableStateOf<String?>(null)
    var eyedropperActive by mutableStateOf(false)
    var eyedropperCallback by mutableStateOf<((Rgba) -> Unit)?>(null)
    /** True when the UI language is Persian (set by the screen), for messages produced outside composition. */
    var isFa: Boolean = false

    // playback
    var frame by mutableDoubleStateOf(session.doc.inPoint)
        private set
    var playing by mutableStateOf(false)
    var loop by mutableStateOf(true)
    fun seek(f: Double) {
        val lo = session.doc.inPoint; val hi = (session.doc.outPoint - 1).coerceAtLeast(lo)
        frame = f.coerceIn(lo, hi); session.frame = frame; changed()
    }

    // viewport: screen = offset + scale * doc
    var viewScale by mutableFloatStateOf(1f)
    var viewOffset by mutableStateOf(Offset.Zero)
    var viewFitted by mutableStateOf(false)
    fun toDoc(p: Offset) = Offset((p.x - viewOffset.x) / viewScale, (p.y - viewOffset.y) / viewScale)
    fun toScreen(x: Double, y: Double) = Offset(viewOffset.x + viewScale * x.toFloat(), viewOffset.y + viewScale * y.toFloat())
    fun fit(w: Float, h: Float, margin: Float = 0.92f) {
        if (w <= 0f || h <= 0f) return
        val s = minOf(w / session.doc.width, h / session.doc.height) * margin
        viewScale = s
        viewOffset = Offset((w - session.doc.width * s) / 2f, (h - session.doc.height * s) / 2f)
        viewFitted = true
    }
    fun zoomPan(centroid: Offset, zoom: Float, pan: Offset) {
        // Viewport-only transform around the gesture centroid.
        val oldScale = viewScale.coerceAtLeast(0.0001f)
        val nextScale = (oldScale * zoom).coerceIn(0.1f, 40f)
        val factor = nextScale / oldScale
        viewOffset = centroid - (centroid - viewOffset) * factor + pan
        viewScale = nextScale
    }
    var fitSize by mutableStateOf(Offset.Zero)

    // pen tool and shape dragging
    var penPath by mutableStateOf<Bezier?>(null)
    var dragRect by mutableStateOf<Pair<Offset, Offset>?>(null)

    var fontPath by mutableStateOf(prefs.importedFontPath)
    fun persistImportedFontPath(path: String) { fontPath = path; prefs.importedFontPath = path }

    // freehand pen: settings, the stroke being drawn (document coordinates), and where the next write-on stroke starts
    var penColor by mutableStateOf(Rgba(1.0, 1.0, 1.0, 1.0))
    var penWidth by mutableFloatStateOf(8f)
    var penOpacity by mutableFloatStateOf(100f)
    var penWriteOn by mutableStateOf(false)
    var penFill by mutableStateOf(false)
    var penSpeed by mutableFloatStateOf(10f)          // pixels of path drawn per frame during write-on
    var drawPoints by mutableStateOf<List<Offset>>(emptyList())
    var penNextStart: Double? = null

    // effect preview: the effect is applied inside an open history gesture so it can be kept or discarded
    var fxPreviewing by mutableStateOf(false)
    var fxSelectionBefore: List<Target> = emptyList()

    // node editor and relative path-tool touchpad
    var nodeIndex by mutableIntStateOf(-1)
    var pathTouchCursor by mutableStateOf(Offset(session.doc.width / 2f, session.doc.height / 2f))
    var pathTouchSensitivity by mutableFloatStateOf(1f)
    var pathTouchHandleMode by mutableIntStateOf(0)
    var pathTouchLineStart by mutableStateOf<Offset?>(null)
    var touchpadMoveMode by mutableStateOf(false)
    var viewportControlMode by mutableStateOf(false)

    // timeline
    var selectedKey by mutableStateOf<Pair<Int, Int>?>(null)   // focused (row, keyframe index)
    var selectedKeys by mutableStateOf<Set<Pair<Int, Int>>>(emptySet())
    var selectedPropertyRow by mutableIntStateOf(-1)
    var multiKeyframeMode by mutableStateOf(false)
    var copiedKeyframe by mutableStateOf<JsonObj?>(null)
    var timelinePxPerFrame by mutableFloatStateOf(6f)

    // saving
    private var savedRevision = session.history.revision
    val dirty: Boolean get() = tick >= 0 && session.history.revision != savedRevision
    fun markSaved() { savedRevision = session.history.revision; changed() }

    fun updatePanel(p: PanelTab?) { panel = p; if (p != null) prefs.openPanel = p.name.lowercase(); prefs.panelOpen = p != null }
    fun savePanelHeight() { prefs.panelHeightDp = panelHeightDp }
    fun setWorkspaceMode(w: Workspace) {
        workspace = w; prefs.workspace = w.name.lowercase()
        when (w) {
            Workspace.DESIGN -> { toolsDrawerOpen = false; updatePanel(PanelTab.LAYERS) }
            Workspace.ANIMATION -> updatePanel(PanelTab.TIMELINE)
            Workspace.ADVANCED -> { toolsDrawerOpen = false; updatePanel(PanelTab.EFFECTS) }
        }
    }
}


private fun defaultParametricPath(cx: Double, cy: Double, radius: Double, degrees: Int, turns: Int, spiral: Boolean): Bezier {
    val samples = maxOf(24, degrees / 4).coerceAtMost(720)
    val vertices = DoubleArray((samples + 1) * 2)
    val incoming = DoubleArray(vertices.size)
    val outgoing = DoubleArray(vertices.size)
    for (i in 0..samples) {
        val t = i.toDouble() / samples
        val angle = (degrees * t - 90.0) * PI / 180.0
        val r = if (spiral) radius * t else radius
        vertices[2 * i] = cx + cos(angle) * r
        vertices[2 * i + 1] = cy + sin(angle) * r
    }
    return Bezier(false, vertices, incoming, outgoing)
}

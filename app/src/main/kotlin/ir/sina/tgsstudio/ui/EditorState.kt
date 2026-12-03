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
import ir.sina.tgsstudio.renderer.Bezier
import ir.sina.tgsstudio.renderer.Rgba
import ir.sina.tgsstudio.editor.Target

enum class Tool { SELECT, HAND, PEN, NODE, ADD_NODE, DELETE_NODE, SMOOTH_NODE, CORNER_NODE, LINE, RECT, ELLIPSE, STAR, POLYGON, ARC, SPIRAL, DRAW, ERASE }
enum class Workspace { DESIGN, ANIMATION, ADVANCED }
enum class PanelTab { LAYERS, PROPERTIES, TIMELINE, EFFECTS }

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
            currentTool = value
            if (value != Tool.SELECT) gradientEditTarget = null
            if (value != Tool.LINE) pathTouchLineStart = null
            if (value in PATH_TOUCHPAD_TOOLS) updatePanel(PanelTab.PROPERTIES)
        }
    var gradientEditTarget by mutableStateOf<Target?>(null)
    fun syncGradientEditingSelection() {
        if (gradientEditTarget != null && session.selection.singleOrNull() != gradientEditTarget) {
            gradientEditTarget = null
        }
    }
    var toolsDrawerOpen by mutableStateOf(false)
    var constrainShape by mutableStateOf(false)
    var drawFromCenter by mutableStateOf(false)
    // Parametric shape defaults; each creation uses the current values.
    var starPoints by mutableIntStateOf(5)
    var polygonSides by mutableIntStateOf(6)
    var rectRoundness by mutableFloatStateOf(0f)
    var arcDegrees by mutableIntStateOf(270)
    var spiralTurns by mutableIntStateOf(3)
    fun openToolsDrawer() { toolsDrawerOpen = true }
    var showGrid by mutableStateOf(prefs.showGrid)
    var showRulers by mutableStateOf(prefs.showRulers)
    var snapToGrid by mutableStateOf(prefs.snapToGrid)
    var gridSpacing by mutableFloatStateOf(prefs.gridSpacing)
    fun persistShowGrid(value: Boolean) { showGrid = value; prefs.showGrid = value }
    fun persistShowRulers(value: Boolean) { showRulers = value; prefs.showRulers = value }
    fun persistSnapToGrid(value: Boolean) { snapToGrid = value; prefs.snapToGrid = value }
    fun persistGridSpacing(value: Float) { gridSpacing = value.coerceIn(5f, 500f); prefs.gridSpacing = gridSpacing }
    var workspace by mutableStateOf(runCatching { Workspace.valueOf(prefs.workspace.uppercase()) }.getOrDefault(Workspace.DESIGN))
    var panel by mutableStateOf<PanelTab?>(if (prefs.panelOpen) runCatching { PanelTab.valueOf(prefs.openPanel.uppercase()) }.getOrNull() else PanelTab.TIMELINE)
    var panelHeightDp by mutableFloatStateOf(prefs.panelHeightDp)
    var previewMode by mutableStateOf(false)
    var multiSelect by mutableStateOf(false)
    /** Timeline tree state: generated effect layers are collapsed under their controller by default. */
    var expandedLayerGroups by mutableStateOf<Set<Int>>(emptySet())
    var collapsedLayerGroups by mutableStateOf<Set<Int>>(emptySet())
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
        // Keep the document canvas centered in the workspace; pinch changes scale only.
        val ns = (viewScale * zoom).coerceIn(0.1f, 40f)
        val k = ns / viewScale
        val center = Offset(fitSize.x / 2f, fitSize.y / 2f)
        viewOffset = Offset(
            center.x - (center.x - viewOffset.x) * k,
            center.y - (center.y - viewOffset.y) * k,
        )
        viewScale = ns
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

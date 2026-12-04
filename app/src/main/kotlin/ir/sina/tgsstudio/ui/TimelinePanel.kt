package ir.sina.tgsstudio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.sina.tgsstudio.document.LayerRef
import ir.sina.tgsstudio.document.Layer
import ir.sina.tgsstudio.document.LayerNode
import ir.sina.tgsstudio.document.LayerType
import ir.sina.tgsstudio.editor.Easing
import ir.sina.tgsstudio.editor.LayerTarget
import ir.sina.tgsstudio.editor.LayerTiming
import ir.sina.tgsstudio.editor.Interp
import ir.sina.tgsstudio.editor.KeyframeOps
import ir.sina.tgsstudio.editor.PropEntry
import ir.sina.tgsstudio.editor.Spaces
import kotlin.math.abs
import kotlin.math.hypot

private val LABEL_W = 128.dp
private val ROW_H = 42.dp

private data class TimelineLayerRow(
    val ref: LayerRef,
    val layer: Layer,
    val depth: Int,
    val hasChildren: Boolean,
    val effectGroup: Boolean = false,
)

private fun timelineLayerRows(doc: ir.sina.tgsstudio.document.LottieDocument, expanded: Set<Int>, collapsed: Set<Int>): List<TimelineLayerRow> {
    val indexById = doc.layers.mapIndexedNotNull { index, layer -> layer.index?.let { it to index } }.toMap()
    val out = ArrayList<TimelineLayerRow>()
    fun append(layer: Layer, depth: Int, hasChildren: Boolean, effectGroup: Boolean = false) {
        val id = layer.index ?: return
        val arrayIndex = indexById[id] ?: return
        out += TimelineLayerRow(LayerRef(null, arrayIndex), layer, depth, hasChildren, effectGroup)
    }
    fun visit(node: LayerNode, depth: Int) {
        val layer = node.layer
        val id = layer.index ?: return
        // Effect controllers are implementation details. Present their original artwork as the
        // visible parent row and nest generated depth/shadow/bevel layers beneath that source row.
        val sourceChild = if (layer.type == LayerType.NULL && layer.name.startsWith("Fx:"))
            node.children.firstOrNull { !it.layer.name.startsWith("Fx:") && it.layer.type != LayerType.NULL }
        else null
        if (sourceChild != null) {
            val generatedChildren = node.children.filterNot { it === sourceChild }
            val sourceId = sourceChild.layer.index ?: return
            append(sourceChild.layer, depth, generatedChildren.isNotEmpty(), effectGroup = true)
            if (sourceId in expanded) generatedChildren.forEach { visit(it, depth + 1) }
            return
        }
        // Collapse controller chains created when several effects are stacked on one source.
        if (layer.type == LayerType.NULL && layer.name.startsWith("Fx:") && node.children.size == 1) {
            val child = node.children.single()
            if (child.layer.type == LayerType.NULL && child.layer.name.startsWith("Fx:")) {
                visit(child, depth)
                return
            }
        }
        append(layer, depth, node.children.isNotEmpty())
        val isExpanded = if (layer.name.startsWith("Fx:")) id in expanded else id !in collapsed
        if (isExpanded) node.children.forEach { visit(it, depth + 1) }
    }
    LayerNode.build(doc.layers).forEach { visit(it, 0) }
    return out
}

private fun timelineLayerLabel(doc: ir.sina.tgsstudio.document.LottieDocument, layer: ir.sina.tgsstudio.document.Layer, index: Int): String {
    val base = layer.name.ifBlank { "Layer ${index + 1}" }
    val asset = doc.root.arr("assets")?.items
        ?.filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>()
        ?.firstOrNull { it.string("id") == layer.refId }
    val isVideo = layer.type == LayerType.IMAGE && !asset?.string("sinaVideoPath").isNullOrBlank()
    return when {
        layer.type == LayerType.AUDIO && !base.contains("audio", ignoreCase = true) -> "$base · Audio"
        isVideo && !base.contains("video", ignoreCase = true) -> "$base · Video"
        else -> base
    }
}

private fun timelineLayerIcon(doc: ir.sina.tgsstudio.document.LottieDocument, layer: ir.sina.tgsstudio.document.Layer): Ic {
    if (layer.type == LayerType.AUDIO) return Ic.AudioWave
    if (layer.type == LayerType.IMAGE) {
        val asset = doc.root.arr("assets")?.items
            ?.filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>()
            ?.firstOrNull { it.string("id") == layer.refId }
        if (!asset?.string("sinaVideoPath").isNullOrBlank()) return Ic.Video
        return Ic.Svg
    }
    return Ic.Layers
}

/** Time-based editor for the keyframes of the selected element. Frames run left to right in both languages. */
@Composable
fun TimelinePanel(state: EditorState) {
    val tick = state.tick
    val doc = state.session.doc
    val target = state.session.selection.firstOrNull()
    val splitHint = tr("Move the playhead inside the selected layer.", "نشانگر زمان را داخل لایهٔ انتخاب‌شده قرار دهید.")
    val rows = remember(state.session.history.revision, target) { if (target == null) emptyList() else state.session.animatedProps(target) }
    LaunchedEffect(target) {
        state.selectedKey = null
        state.selectedKeys = emptySet()
        state.selectedPropertyRow = -1
    }
    val scope = target?.layer?.scope
    val density = LocalDensity.current.density
    val ppf = state.timelinePxPerFrame
    val totalFrames = (doc.outPoint - doc.inPoint).coerceAtLeast(1.0)
    val contentWidthDp = (totalFrames * ppf / density).toFloat().dp + 40.dp
    val hScroll = rememberScrollState()
    val timelineFocusRequester = remember { FocusRequester() }
    var timelineOwnsFocus by remember { mutableStateOf(false) }
    LaunchedEffect(timelineFocusRequester) { timelineFocusRequester.requestFocus() }

    fun copySelectedKeyframe(): Boolean {
        val selected = state.selectedKey ?: return false
        val entry = rows.getOrNull(selected.first) ?: return false
        val copied = KeyframeOps.copy(entry.prop, selected.second) ?: return false
        state.copiedKeyframe = copied
        state.message = if (state.isFa) "کیفریم کپی شد" else "Keyframe copied"
        state.changed()
        return true
    }

    fun pasteCopiedKeyframe(): Boolean {
        val copied = state.copiedKeyframe ?: return false
        val rowIndex = state.selectedKey?.first?.takeIf { it in rows.indices }
            ?: state.selectedKeys.firstOrNull()?.first?.takeIf { it in rows.indices }
            ?: rows.indices.firstOrNull()
            ?: return false
        val entry = rows[rowIndex]
        val localFrame = Spaces.localFrame(state.session.index, scope, state.frame)
        val pasted = state.act {
            edit("Paste keyframe") { KeyframeOps.paste(entry.prop, copied, localFrame) }
        }
        if (!pasted) return false
        val pastedIndex = KeyframeOps.times(entry.prop).indexOfFirst { abs(it - localFrame) < 0.5 }
        if (pastedIndex >= 0) {
            state.selectedKey = rowIndex to pastedIndex
            state.selectedKeys = setOf(rowIndex to pastedIndex)
        }
        state.message = if (state.isFa) "کیفریم در فریم فعلی جای‌گذاری شد" else "Keyframe pasted at the current frame"
        state.changed()
        return true
    }
    LaunchedEffect(state.frame, ppf) {
        val playheadPx = ((state.frame - doc.inPoint) * ppf).toInt().coerceAtLeast(0)
        val viewport = hScroll.viewportSize
        val visibleLeft = hScroll.value
        val visibleRight = visibleLeft + viewport
        if (viewport > 0 && (playheadPx < visibleLeft || playheadPx > visibleRight - 48)) {
            val target = (playheadPx - (viewport * 0.62f).toInt()).coerceAtLeast(0)
            hScroll.animateScrollTo(target)
        }
    }

    Ltr {
        Column(
            Modifier.fillMaxWidth()
                .focusRequester(timelineFocusRequester)
                .onFocusChanged { timelineOwnsFocus = it.isFocused }
                .onPreviewKeyEvent { event ->
                    if (!timelineOwnsFocus || event.type != KeyEventType.KeyDown || !event.isCtrlPressed) {
                        false
                    } else {
                        when (event.key) {
                            Key.C -> copySelectedKeyframe()
                            Key.V -> pasteCopiedKeyframe()
                            else -> false
                        }
                    }
                }
                .focusable()
        ) {
            val sk = state.selectedKey
            val selEntry = sk?.let { rows.getOrNull(it.first) }
            LayerTracks(state, contentWidthDp, hScroll, rows, scope)

            if (selEntry != null && sk != null) {
                CompositionLocalProvider(LocalLayoutDirection provides if (state.isFa) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    KeyframeBar(state, selEntry, sk.second)
                }
            }

            if (target == null || rows.isEmpty()) {
                Text(tr("Select a layer or shape to see its animatable properties.", "یک لایه یا شکل را انتخاب کنید تا ویژگی‌های قابل انیمیشنش را ببینید."), color = StudioColors.TextMuted, modifier = Modifier.padding(16.dp))
                return@Column
            }
        }
    }
}

/** Composition-level layer tracks. Selecting a clip focuses that layer's animatable property tracks below. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LayerTracks(state: EditorState, widthDp: androidx.compose.ui.unit.Dp, scroll: androidx.compose.foundation.ScrollState, rows: List<PropEntry>, scope: String?) {
    val tick = state.tick
    val doc = state.session.doc
    val layerRows = remember(state.session.history.revision, state.expandedLayerGroups, state.collapsedLayerGroups) {
        timelineLayerRows(doc, state.expandedLayerGroups, state.collapsedLayerGroups)
    }
    val density = LocalDensity.current.density
    val ppf = state.timelinePxPerFrame
    val rulerPx = 28f * density
    val rowPx = 42f * density
    val selectedRef = state.session.selection.firstOrNull()?.layer?.takeIf { it.scope == null }
    val selectedIndex = layerRows.indexOfFirst { it.ref == selectedRef }
    val selectedAnimationLayerId = selectedRef?.index
    val hasInlineProperties = selectedIndex >= 0 && selectedAnimationLayerId != null && selectedAnimationLayerId in state.expandedAnimationLayers && rows.isNotEmpty()
    val propertyBlockDp = if (hasInlineProperties) 28.dp + ROW_H * rows.size else 0.dp
    val propertyBlockPx = with(LocalDensity.current) { propertyBlockDp.toPx() }
    // Keep the composition track useful when property rows are collapsed: show every layer's
    // keyframes as left-to-right diamonds and a numeric count on its clip.
    val layerKeyframes = remember(state.session.history.revision, layerRows) {
        layerRows.map { row ->
            state.session.animatedProps(LayerTarget(row.ref)).map { property ->
                property to KeyframeOps.times(property.prop)
            }
        }
    }
    val insertTopDp = 28.dp + 42.dp * (selectedIndex + 1)
    val insertTopPx = rulerPx + (selectedIndex + 1) * rowPx
    fun selectLayer(ref: LayerRef, keepSelected: Boolean = false) {
        val target = LayerTarget(ref)
        val current = state.session.selection
        val next = if (state.multiSelect) {
            when {
                target in current && keepSelected -> current
                target in current -> current - target
                else -> current + target
            }
        } else listOf(target)
        state.act { select(next) }
    }
    fun toggleExpanded(row: TimelineLayerRow) {
        val id = row.layer.index ?: return
        if (row.effectGroup || row.layer.name.startsWith("Fx:")) {
            state.expandedLayerGroups = if (id in state.expandedLayerGroups) state.expandedLayerGroups - id else state.expandedLayerGroups + id
        } else {
            state.collapsedLayerGroups = if (id in state.collapsedLayerGroups) state.collapsedLayerGroups - id else state.collapsedLayerGroups + id
        }
        state.changed()
    }
    val deletedMessage = tr("All selected layers deleted · Undo restores them", "همه لایه‌های انتخابی حذف شدند · با واگرد برمی‌گردند")
    val nothingSelectedMessage = tr("Nothing selected", "چیزی انتخاب نشده")

    Column(Modifier.fillMaxWidth().padding(top = 2.dp)) {
        CompositionLocalProvider(LocalLayoutDirection provides if (state.isFa) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Row(
            Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(Ic.Layers, StudioColors.Accent, 18.dp)
            Text(tr("Layers", "لایه‌ها"), color = StudioColors.TextPrimary, fontSize = 11.sp, modifier = Modifier.weight(1f))
            Text("${layerRows.size}/${doc.layers.size}", color = StudioColors.TextMuted, fontSize = 10.sp)
            SmallButton(if (state.multiSelect) tr("Multi ✓", "چندانتخاب ✓") else tr("Multi", "چندانتخاب"), { state.multiSelect = !state.multiSelect; state.changed() }, primary = state.multiSelect)
            IconBtn(Ic.Trash, {
                val deleted = state.act { deleteSelection() }
                state.message = if (deleted) deletedMessage else nothingSelectedMessage
            }, enabled = state.session.selection.isNotEmpty(), size = 30.dp, iconSize = 16.dp, tint = StudioColors.Danger)
            val selectedLayer = state.session.selection.singleOrNull()?.layer
            SmallButton(tr("Copy props", "کپی خواص"), {
                val count = selectedLayer?.let { state.session.copyLayerProperties(it) } ?: 0
                state.message = if (count > 0) (if (state.isFa) "$count ویژگی و کیفریم کپی شد." else "$count properties and keyframes copied.") else (if (state.isFa) "لایه‌ای با ویژگی قابل کپی انتخاب نشده." else "Select a layer with copyable properties.")
                state.changed()
            }, enabled = selectedLayer != null)
            SmallButton(tr("Paste props", "پیست خواص"), {
                val count = selectedLayer?.let { ref -> state.act { pasteLayerProperties(ref) } } ?: 0
                state.message = if (count > 0) (if (state.isFa) "$count ویژگی همراه کیفریم‌ها پیست شد." else "$count properties with keyframes pasted.") else (if (state.isFa) "ویژگی سازگاری برای پیست پیدا نشد." else "No compatible properties to paste.")
                state.changed()
            }, enabled = selectedLayer?.let { state.session.canPasteLayerProperties(it) } == true)
        }
        }
        CompositionLocalProvider(LocalLayoutDirection provides if (state.isFa) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Row(Modifier.fillMaxWidth().heightIn(max = 168.dp).verticalScroll(rememberScrollState())) {
            CompositionLocalProvider(LocalLayoutDirection provides if (state.isFa) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            Column(Modifier.width(LABEL_W).background(StudioColors.PanelRaised)) {
                Box(Modifier.height(28.dp))
                layerRows.forEachIndexed { index, row ->
                    val layer = row.layer
                    val ref = row.ref
                    val selected = state.session.selection.any { it.layer == ref }
                    Row(
                        Modifier.fillMaxWidth().height(42.dp).padding(start = (3 + row.depth * 12).dp, end = 3.dp, top = 2.dp, bottom = 2.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (selected) StudioColors.AccentSoft else StudioColors.PanelHigh.copy(alpha = 0.45f))
                            .combinedClickable(onClick = { selectLayer(ref) }, onLongClick = { state.multiSelect = true; selectLayer(ref, keepSelected = true) })
                            .padding(horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconBtn(
                            if (layer.hidden) Ic.EyeOff else Ic.Eye,
                            { state.setLayerVisibility(LayerTarget(ref), !layer.hidden) },
                            size = 30.dp,
                            iconSize = 17.dp,
                            tint = StudioColors.TextMuted,
                        )
                        val solo = ref in state.session.soloLayers
                        IconBtn(
                            Ic.Solo,
                            { state.act { toggleSolo(ref) } },
                            size = 24.dp,
                            iconSize = 15.dp,
                            tint = if (solo) StudioColors.Accent else StudioColors.TextMuted,
                        )
                        Box(
                            Modifier.padding(start = 2.dp, end = 5.dp).width(4.dp).height(20.dp)
                                .clip(RoundedCornerShape(3.dp)).background(layerTrackColor(index))
                        )
                        if (row.hasChildren) {
                            val id = layer.index
                            val expanded = id != null && (if (row.effectGroup || layer.name.startsWith("Fx:")) id in state.expandedLayerGroups else id !in state.collapsedLayerGroups)
                            SmallButton(if (expanded) "⌄" else "›", { toggleExpanded(row) }, modifier = Modifier.width(20.dp))
                        } else {
                            Spacer(Modifier.width(20.dp))
                        }
                        val animationId = layer.index
                        val animationExpanded = animationId != null && animationId in state.expandedAnimationLayers
                        SmallButton(
                            if (animationExpanded) "⌄" else "＋",
                            {
                                selectLayer(ref)
                                state.expandedAnimationLayers = if (animationExpanded) {
                                    state.expandedAnimationLayers - animationId!!
                                } else {
                                    setOf(animationId!!)
                                }
                                state.changed()
                            },
                            modifier = Modifier.width(20.dp),
                            primary = animationExpanded,
                        )
                        Icon(
                            timelineLayerIcon(doc, layer),
                            if (selected) StudioColors.Accent else StudioColors.TextMuted,
                            14.dp,
                            Modifier.padding(end = 3.dp),
                        )
                        Text(
                            timelineLayerLabel(doc, layer, index),
                            color = if (selected) StudioColors.Accent else if (layer.hidden) StudioColors.TextMuted else StudioColors.TextPrimary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            modifier = Modifier.weight(1f).padding(end = 3.dp),
                        )
                    }
                    if (index == selectedIndex && rows.isNotEmpty()) {
                        Box(Modifier.fillMaxWidth().height(28.dp), contentAlignment = Alignment.CenterStart) {
                            Text(tr("Animation properties", "ویژگی‌های انیمیشن"), color = StudioColors.TextMuted, fontSize = 10.sp, modifier = Modifier.padding(start = 8.dp))
                        }
                        rows.forEachIndexed { rowIndex, property ->
                            val active = state.selectedPropertyRow == rowIndex
                            Row(
                                Modifier.fillMaxWidth().height(ROW_H).padding(start = (4 + property.depth * 8).dp, end = 2.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(if (active) StudioColors.AccentSoft else Color.Transparent)
                                    .clickable { state.selectedPropertyRow = rowIndex; state.changed() }
                                    .padding(start = 4.dp, end = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("${propLabel(property.key, property.owner)}", color = if (active) StudioColors.Accent else StudioColors.TextPrimary, fontSize = 11.sp, maxLines = 1, modifier = Modifier.weight(1f))
                                val localFrame = Spaces.localFrame(state.session.index, scope, state.frame)
                                val keyIndexAtPlayhead = KeyframeOps.times(property.prop).indexOfFirst { abs(it - localFrame) < 0.5 }
                                IconBtn(
                                    Ic.Key,
                                    {
                                        state.act {
                                            if (keyIndexAtPlayhead >= 0) removeKeyframe(property, keyIndexAtPlayhead)
                                            else addKeyframe(property, scope)
                                        }
                                    },
                                    size = 27.dp,
                                    iconSize = 14.dp,
                                    active = keyIndexAtPlayhead >= 0,
                                    tint = if (keyIndexAtPlayhead >= 0) StudioColors.Accent else StudioColors.TextMuted,
                                )
                                if (active) {
                                    IconBtn(Ic.Trash, {
                                        val selectedTarget = state.session.selection.firstOrNull()
                                        val cleared = selectedTarget?.let { target ->
                                            state.act { clearPropertyAnimation(property, state.frame, target.layer.scope) }
                                        } ?: false
                                        state.selectedKey = null
                                        state.selectedKeys = emptySet()
                                        state.message = if (cleared) (if (state.isFa) "کیفریم‌های این ویژگی حذف شد؛ مقدار فعلی حفظ شد." else "Property keyframes removed; its current value was preserved.") else (if (state.isFa) "این ویژگی کیفریم قابل حذفی ندارد." else "This property has no removable keyframes.")
                                        state.changed()
                                    }, enabled = property.isAnimated, size = 27.dp, iconSize = 14.dp, tint = StudioColors.Danger)
                                }
                            }
                        }
                    }
                }
            }
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(
                Modifier.weight(1f).horizontalScroll(scroll).pointerInput(state) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressed = event.changes.count { it.pressed }
                            if (pressed >= 2) {
                                val zoom = event.calculateZoom()
                                if (zoom.isFinite() && zoom != 1f) {
                                    state.timelinePxPerFrame = (state.timelinePxPerFrame * zoom).coerceIn(1.5f, 40f)
                                }
                                event.changes.forEach { it.consume() }
                            }
                            if (pressed == 0) break
                        }
                    }
                }
            ) {
                Canvas(
                    Modifier.width(widthDp).height((28 + 42 * layerRows.size).dp + propertyBlockDp).background(StudioColors.Panel)
                        .pointerInput(ppf, selectedIndex, propertyBlockPx, state.session.history.revision) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                if (down.position.y < rulerPx) {
                                    state.playing = false
                                    state.seek(Math.rint(doc.inPoint + down.position.x / ppf))
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        if (event.changes.count { it.pressed } >= 2) { event.changes.forEach { it.consume() }; break }
                                        val change = event.changes.first()
                                        if (change.changedToUp()) { change.consume(); break }
                                        state.seek(Math.rint(doc.inPoint + change.position.x / ppf))
                                        change.consume()
                                    }
                                } else {
                                    if (hasInlineProperties && down.position.y >= insertTopPx && down.position.y < insertTopPx + propertyBlockPx) {
                                        return@awaitEachGesture
                                    }
                                    val mappedY = if (hasInlineProperties && down.position.y >= insertTopPx + propertyBlockPx) down.position.y - propertyBlockPx else down.position.y
                                    val row = ((mappedY - rulerPx) / rowPx).toInt()
                                    if (row in layerRows.indices) {
                                        val layerRow = layerRows[row]
                                        val layer = layerRow.layer
                                        val ref = layerRow.ref
                                        val markerTracks = layerKeyframes.getOrNull(row).orEmpty()
                                        val markerHit = markerTracks.mapIndexedNotNull { propertyIndex, track ->
                                            val rowTop = rulerPx + row * rowPx + if (hasInlineProperties && row > selectedIndex) propertyBlockPx else 0f
                                            val laneY = rowTop + rowPx * ((propertyIndex + 1f) / (markerTracks.size + 1f))
                                            val keyIndex = track.second.indexOfFirst { keyTime ->
                                                val keyX = ((keyTime - doc.inPoint) * ppf).toFloat()
                                                kotlin.math.abs(keyX - down.position.x) <= 14f * density &&
                                                    kotlin.math.abs(laneY - down.position.y) <= 12f * density
                                            }
                                            if (keyIndex >= 0) propertyIndex else null
                                        }.firstOrNull()
                                        if (markerHit != null) {
                                            selectLayer(ref)
                                            layer.index?.let { id -> state.expandedAnimationLayers = state.expandedAnimationLayers + id }
                                            state.selectedPropertyRow = markerHit
                                            state.selectedKey = null
                                            state.selectedKeys = emptySet()
                                            state.changed()
                                            return@awaitEachGesture
                                        }
                                        val timing = state.session.layerTiming(ref)
                                        val xIn = ((layer.inPoint - doc.inPoint) * ppf).toFloat()
                                        val xOut = ((layer.outPoint - doc.inPoint) * ppf).toFloat()
                                        val edgeTolerance = 16f * density
                                        val editIn = timing != null && kotlin.math.abs(down.position.x - xIn) <= edgeTolerance
                                        val editOut = timing != null && !editIn && kotlin.math.abs(down.position.x - xOut) <= edgeTolerance
                                        if (editIn || editOut) {
                                            state.session.beginGesture(if (editIn) "Trim layer in point" else "Trim layer out point")
                                            var changed = false
                                            while (true) {
                                                val event = awaitPointerEvent()
                                                if (event.changes.count { it.pressed } >= 2) { event.changes.forEach { it.consume() }; break }
                                                val change = event.changes.first()
                                                if (change.changedToUp()) { change.consume(); break }
                                                val deltaFrames = (change.position.x - down.position.x) / ppf
                                                val next = if (editIn) {
                                                    timing!!.copy(inPoint = (timing.inPoint + deltaFrames).coerceIn(doc.inPoint, timing.outPoint - 1.0))
                                                } else {
                                                    timing!!.copy(outPoint = (timing.outPoint + deltaFrames).coerceIn(timing.inPoint + 1.0, doc.outPoint))
                                                }
                                                if (next != timing) {
                                                    state.session.setLayerTiming(ref, next)
                                                    state.changed()
                                                    changed = true
                                                }
                                                change.consume()
                                            }
                                            state.session.endGesture()
                                            if (changed) state.changed()
                                        } else {
                                            selectLayer(ref)
                                            val onClip = down.position.x >= xIn && down.position.x <= xOut
                                            if (timing != null && onClip) {
                                                var gestureStarted = false
                                                var changedClip = false
                                                while (true) {
                                                    val event = awaitPointerEvent()
                                                    if (event.changes.count { it.pressed } >= 2) { event.changes.forEach { it.consume() }; break }
                                                    val change = event.changes.first()
                                                    if (change.changedToUp()) { change.consume(); break }
                                                    val rawDelta = Math.rint(((change.position.x - down.position.x) / ppf).toDouble())
                                                    if (kotlin.math.abs(change.position.x - down.position.x) > 6f * density) {
                                                        if (!gestureStarted) {
                                                            state.session.beginGesture("Move layer")
                                                            gestureStarted = true
                                                        }
                                                        val delta = rawDelta.coerceIn(
                                                            doc.inPoint - timing.inPoint,
                                                            doc.outPoint - timing.outPoint,
                                                        )
                                                        val next = timing.copy(
                                                            inPoint = timing.inPoint + delta,
                                                            outPoint = timing.outPoint + delta,
                                                        )
                                                        if (next != timing) {
                                                            state.session.setLayerTiming(ref, next)
                                                            state.changed()
                                                            changedClip = true
                                                        }
                                                    }
                                                    change.consume()
                                                }
                                                if (gestureStarted) state.session.endGesture()
                                                if (changedClip) state.changed()
                                            } else {
                                                val first = awaitPointerEvent()
                                                first.changes.first().consume()
                                            }
                                        }
                                    }
                                }
                            }
                        },
                ) {
                    val step = niceStep(ppf, density)
                    var f = Math.ceil(doc.inPoint / step) * step
                    while (f <= doc.outPoint) {
                        val x = ((f - doc.inPoint) * ppf).toFloat()
                        drawLine(StudioColors.Divider, Offset(x, 0f), Offset(x, size.height), 1f)
                        drawContext.canvas.nativeCanvas.drawText(f.toInt().toString(), x + 3f * density, rulerPx - 6f * density, textPaint(density))
                        f += step
                    }
                    layerRows.forEachIndexed { index, row ->
                        val layer = row.layer
                        val ref = row.ref
                        val top = rulerPx + index * rowPx + if (hasInlineProperties && index > selectedIndex) propertyBlockPx else 0f
                        if (index % 2 == 1) drawRect(StudioColors.PanelRaised.copy(alpha = 0.28f), Offset(0f, top), Size(size.width, rowPx))
                        drawLine(StudioColors.Divider, Offset(0f, top + rowPx), Offset(size.width, top + rowPx), 1f)
                        val start = (layer.inPoint - doc.inPoint).coerceAtLeast(0.0)
                        val end = (layer.outPoint - doc.inPoint).coerceAtMost(doc.outPoint - doc.inPoint)
                        val x0 = (start * ppf).toFloat()
                        val x1 = (end * ppf).toFloat()
                        if (x1 > x0) {
                            val selected = state.session.selection.any { it.layer == ref }
                            drawRoundRect(
                                if (selected) layerTrackColor(index).copy(alpha = 0.95f) else layerTrackColor(index).copy(alpha = if (layer.hidden) 0.22f else 0.58f),
                                Offset(x0, top + 6f * density),
                                Size(x1 - x0, rowPx - 12f * density),
                                androidx.compose.ui.geometry.CornerRadius(5f * density),
                            )
                            drawLine(Color.White.copy(alpha = 0.55f), Offset(x0 + 2f * density, top + 9f * density), Offset(x0 + 2f * density, top + rowPx - 9f * density), 2f * density)
                            drawLine(Color.White.copy(alpha = 0.55f), Offset(x1 - 2f * density, top + 9f * density), Offset(x1 - 2f * density, top + rowPx - 9f * density), 2f * density)
                            val clipName = timelineLayerLabel(doc, layer, index)
                            drawContext.canvas.nativeCanvas.save()
                            drawContext.canvas.nativeCanvas.clipRect(x0 + 6f * density, top + 3f * density, (x1 - 6f * density).coerceAtLeast(x0 + 6f * density), top + rowPx - 3f * density)
                            drawContext.canvas.nativeCanvas.drawText(clipName, x0 + 9f * density, top + rowPx * 0.64f, android.graphics.Paint(textPaint(density)).apply { color = android.graphics.Color.WHITE; textSize = 10f * density; typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD) })
                            drawContext.canvas.nativeCanvas.restore()
                            val propertyTracks = layerKeyframes.getOrNull(index).orEmpty()
                            val keyframeCount = propertyTracks.sumOf { it.second.size }
                            if (keyframeCount > 0) {
                                propertyTracks.forEachIndexed { propertyIndex, track ->
                                    val (property, keyTimes) = track
                                    val laneY = top + rowPx * ((propertyIndex + 1f) / (propertyTracks.size + 1f))
                                    if (keyTimes.size >= 2) {
                                        val firstX = ((keyTimes.first() - doc.inPoint) * ppf).toFloat()
                                        val lastX = ((keyTimes.last() - doc.inPoint) * ppf).toFloat()
                                        if (lastX > firstX) {
                                            drawRoundBar(
                                                Offset(firstX, laneY - 1.5f * density),
                                                Offset(lastX, laneY + 1.5f * density),
                                                barColor(property.key),
                                            )
                                        }
                                    }
                                    keyTimes.forEach { keyTime ->
                                        val keyX = ((keyTime - doc.inPoint) * ppf).toFloat()
                                        if (keyX >= x0 && keyX <= x1) {
                                            drawDiamond(Offset(keyX, laneY), 6f * density, barColor(property.key), false)
                                        }
                                    }
                                }
                                val countPaint = android.graphics.Paint(textPaint(density)).apply {
                                    color = android.graphics.Color.WHITE
                                    textSize = 9f * density
                                    typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
                                    textAlign = android.graphics.Paint.Align.RIGHT
                                }
                                drawContext.canvas.nativeCanvas.drawText(
                                    keyframeCount.toString(),
                                    (x1 - 7f * density).coerceAtLeast(x0 + 34f * density),
                                    top + rowPx * 0.38f,
                                    countPaint,
                                )
                            }
                        }
                    }
                    val px = ((state.frame - doc.inPoint) * ppf).toFloat()
                    drawLine(StudioColors.Warning, Offset(px, 0f), Offset(px, size.height), 1.5f * density)
                    drawCircle(StudioColors.Warning, 5f * density, Offset(px, rulerPx / 2f))
                }
                if (hasInlineProperties) {
                    Box(Modifier.offset(y = insertTopDp)) {
                        TimelineCanvas(state, rows, scope, widthDp)
                    }
                }
            }
            }
        }
        }
    }
}

private fun layerTrackColor(index: Int): Color = listOf(
    Color(0xFF4F8CFF), Color(0xFF23BFA5), Color(0xFFFFA24A), Color(0xFFB47CFF),
    Color(0xFFFF6F91), Color(0xFF62B6E7), Color(0xFFB4C84A), Color(0xFFE18BCE),
).let { it[index.mod(it.size)] }

@Composable
private fun TimelineCanvas(state: EditorState, rows: List<PropEntry>, scope: String?, widthDp: androidx.compose.ui.unit.Dp) {
    val density = LocalDensity.current.density
    val doc = state.session.doc
    val ppf = state.timelinePxPerFrame
    val ip = doc.inPoint
    val rowPx = ROW_H.value * density
    val rulerPx = 28f * density
    val heightDp = 28.dp + ROW_H * rows.size
    val frame = state.frame
    val tick = state.tick
    val latestRows by rememberUpdatedState(rows)
    val latestScope by rememberUpdatedState(scope)

    Canvas(
        Modifier.width(widthDp).height(heightDp).background(StudioColors.Panel)
            .pointerInput(ppf) {
                awaitEachGesture {
                    val activeRows = latestRows
                    val activeScope = latestScope
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val localOf = { f: Double -> Spaces.localFrame(state.session.index, activeScope, f) }
                    fun frameAt(x: Float) = ip + x / ppf
                    // which keyframe (if any) is under the finger?
                    var hitRow = -1; var hitKey = -1
                    val r = ((down.position.y - rulerPx) / rowPx).toInt()
                    if (down.position.y > rulerPx && r in activeRows.indices) {
                        KeyframeOps.times(activeRows[r].prop).forEachIndexed { i, t -> if (abs((t - ip) * ppf - down.position.x) <= 18f * density) { hitRow = r; hitKey = i } }
                    }
                    if (hitRow >= 0) {
                        val hit = hitRow to hitKey
                        if (state.multiKeyframeMode) {
                            // Keep the whole selection intact while dragging any selected diamond.
                            val group = if (hit in state.selectedKeys) state.selectedKeys else state.selectedKeys + hit
                            state.selectedKeys = group
                            state.selectedKey = hit
                            state.changed()
                            val primaryObject = KeyframeOps.list(activeRows[hitRow].prop).getOrNull(hitKey)
                            var currentSelection = group
                            var lastX = down.position.x
                            var gestureStarted = false
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.first()
                                if (ch.changedToUp()) { ch.consume(); break }
                                val step = Math.rint((ch.position.x - lastX).toDouble() / ppf.toDouble())
                                lastX = ch.position.x
                                if (step != 0.0) {
                                    val allowed = clampKeyframeGroupDelta(
                                        activeRows, currentSelection, step, ip, doc.outPoint
                                    )
                                    if (allowed != 0.0) {
                                        if (!gestureStarted) {
                                            state.session.beginGesture("Move selected keyframes")
                                            gestureStarted = true
                                        }
                                        currentSelection = moveKeyframeGroup(activeRows, currentSelection, allowed)
                                        state.selectedKeys = currentSelection
                                        val primaryIndex = primaryObject?.let { obj ->
                                            KeyframeOps.list(activeRows[hitRow].prop).indexOfFirst { it === obj }
                                        } ?: -1
                                        state.selectedKey = if (primaryIndex >= 0) hitRow to primaryIndex else currentSelection.firstOrNull()
                                        state.changed()
                                    }
                                }
                                ch.consume()
                            }
                            if (gestureStarted) state.session.endGesture()
                            state.selectedKeys = currentSelection
                            state.changed()
                        } else {
                            state.selectedKey = hit
                            state.selectedKeys = setOf(hit)
                            state.changed()
                            state.session.beginGesture("Move keyframe")
                            var moved = false
                            var curIndex = hitKey
                            while (true) {
                                val ev = awaitPointerEvent(); val ch = ev.changes.first()
                                if (ch.changedToUp()) { ch.consume(); break }
                                val f = Math.rint(frameAt(ch.position.x))
                                val t0 = KeyframeOps.times(activeRows[hitRow].prop).getOrNull(curIndex) ?: break
                                if (abs(f - t0) >= 1.0 && abs(ch.position.x - down.position.x) > 6f * density || moved) {
                                    moved = true
                                    val ni = KeyframeOps.move(activeRows[hitRow].prop, curIndex, f.coerceIn(ip, doc.outPoint))
                                    curIndex = ni
                                    state.selectedKey = hitRow to ni
                                    state.selectedKeys = setOf(hitRow to ni)
                                    state.changed()
                                }
                                ch.consume()
                            }
                            state.session.endGesture(); state.changed()
                        }
                    } else {
                        // scrub the playhead
                        state.playing = false
                        state.seek(Math.rint(frameAt(down.position.x)))
                        while (true) {
                            val ev = awaitPointerEvent(); val ch = ev.changes.first()
                            if (ch.changedToUp()) { ch.consume(); break }
                            state.seek(Math.rint(frameAt(ch.position.x))); ch.consume()
                        }
                        state.selectedKey = null
                    }
                }
            },
    ) {
        // ruler
        val step = niceStep(ppf, density)
        var f = Math.ceil(ip / step) * step
        while (f <= doc.outPoint) {
            val x = ((f - ip) * ppf).toFloat()
            drawLine(StudioColors.Divider, Offset(x, rulerPx - 8f * density), Offset(x, size.height), 1f)
            drawContext.canvas.nativeCanvas.drawText(f.toInt().toString(), x + 3f * density, rulerPx - 10f * density, textPaint(density))
            f += step
        }
        // rows
        rows.forEachIndexed { i, r ->
            val top = rulerPx + i * rowPx
            drawLine(StudioColors.Divider, Offset(0f, top + rowPx), Offset(size.width, top + rowPx), 1f)
            val kfs = KeyframeOps.times(r.prop)
            if (kfs.size >= 2) drawRoundBar(Offset(((kfs.first() - ip) * ppf).toFloat(), top + rowPx * 0.28f), Offset(((kfs.last() - ip) * ppf).toFloat(), top + rowPx * 0.72f), barColor(r.key))
            kfs.forEachIndexed { k, t ->
                val sel = state.selectedKey == (i to k) || (i to k) in state.selectedKeys
                drawDiamond(Offset(((t - ip) * ppf).toFloat(), top + rowPx / 2), (if (sel) 9f else 7f) * density, if (sel) Color.White else Color(0xFFDCE6FF), sel)
            }
        }
        // playhead
        val px = ((frame - ip) * ppf).toFloat()
        drawLine(StudioColors.Accent, Offset(px, 0f), Offset(px, size.height), 2f * density)
        drawCircle(StudioColors.Accent, 6f * density, Offset(px, 6f * density))
    }
}

private fun barColor(key: String) = when (key) { "c", "o" -> StudioColors.Violet; "path", "w" -> StudioColors.Green; else -> StudioColors.Accent }.copy(alpha = 0.55f)

private fun niceStep(ppf: Float, density: Float): Double {
    val minPx = 44f * density
    for (s in listOf(1.0, 2.0, 5.0, 10.0, 15.0, 30.0, 60.0, 120.0)) if (s * ppf >= minPx) return s
    return 120.0
}

private fun textPaint(density: Float) = android.graphics.Paint().apply { color = 0xFF8795B4.toInt(); textSize = 10f * density; isAntiAlias = true }

private fun DrawScope.drawRoundBar(a: Offset, b: Offset, c: Color) { drawRoundRect(c, a, Size(b.x - a.x, b.y - a.y), androidx.compose.ui.geometry.CornerRadius(6f)) }

private fun DrawScope.drawDiamond(c: Offset, r: Float, color: Color, outline: Boolean) {
    val p = Path().apply { moveTo(c.x, c.y - r); lineTo(c.x + r, c.y); lineTo(c.x, c.y + r); lineTo(c.x - r, c.y); close() }
    drawPath(p, color, style = Fill)
    if (outline) drawPath(p, StudioColors.Accent, style = Stroke(2f))
}

/** Actions for the selected keyframe: interpolation, easing, copy/paste, delete, value. */
@Composable
private fun KeyframeBar(state: EditorState, entry: PropEntry, index: Int) {
    val mode = KeyframeOps.interpolation(entry.prop, index)
    val times = KeyframeOps.times(entry.prop)
    if (index !in times.indices) return
    val canEase = KeyframeOps.hasOutgoingSegment(entry.prop, index)   // the last keyframe has no segment after it
    Column(Modifier.fillMaxWidth().background(StudioColors.PanelRaised).padding(horizontal = 10.dp, vertical = 6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${propLabel(entry.key)} · ${tr("frame", "فریم")} ${fmt(times[index], 0)}", color = StudioColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
            IconBtn(Ic.Copy, { state.copiedKeyframe = KeyframeOps.copy(entry.prop, index); state.message = if (state.isFa) "کیفریم کپی شد" else "Keyframe copied"; state.changed() }, size = 36.dp, iconSize = 18.dp)
            IconBtn(Ic.Add, { state.copiedKeyframe?.let { kf -> state.act { pasteKeyframe(entry, kf) } } }, enabled = state.copiedKeyframe != null, size = 36.dp, iconSize = 18.dp)
            IconBtn(Ic.Trash, { state.act { removeKeyframe(entry, index) }; state.selectedKey = null }, size = 36.dp, iconSize = 18.dp)
        }
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallButton(tr("Linear", "خطی"), { state.act { setInterpolation(entry, index, Interp.LINEAR) } }, primary = canEase && mode == Interp.LINEAR, enabled = canEase)
            SmallButton(tr("Hold", "ثابت"), { state.act { setInterpolation(entry, index, Interp.HOLD) } }, primary = canEase && mode == Interp.HOLD, enabled = canEase)
            SmallButton(tr("Ease", "نرم"), { state.act { setInterpolation(entry, index, Interp.BEZIER) } }, primary = canEase && mode == Interp.BEZIER, enabled = canEase)
        }
        if (canEase && mode == Interp.BEZIER) {
            val e = KeyframeOps.easing(entry.prop, index) ?: Easing.EASE_IN_OUT
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallButton(tr("In-Out", "ورود-خروج"), { state.act { setEasing(entry, index, Easing.EASE_IN_OUT) } })
                SmallButton(tr("In", "ورود"), { state.act { setEasing(entry, index, Easing.EASE_IN) } })
                SmallButton(tr("Out", "خروج"), { state.act { setEasing(entry, index, Easing.EASE_OUT) } })
            }
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NumberField(e.ox, { state.act { setEasing(entry, index, e.copy(ox = it)) } }, Modifier.weight(1f), decimals = 2, label = "x1")
                NumberField(e.oy, { state.act { setEasing(entry, index, e.copy(oy = it)) } }, Modifier.weight(1f), decimals = 2, label = "y1")
                NumberField(e.ix, { state.act { setEasing(entry, index, e.copy(ix = it)) } }, Modifier.weight(1f), decimals = 2, label = "x2")
                NumberField(e.iy, { state.act { setEasing(entry, index, e.copy(iy = it)) } }, Modifier.weight(1f), decimals = 2, label = "y2")
            }
            var showGraph by remember(entry.prop, index) { mutableStateOf(false) }
            SmallButton(tr("Open visual graph editor", "باز کردن ویرایشگر گرافیکی"), { showGraph = true }, modifier = Modifier.padding(top = 6.dp), ic = Ic.Effects)
            if (showGraph) GraphEditorDialog(e, { next -> state.act { setEasing(entry, index, next) } }) { showGraph = false }
        }
        if (entry.kind != ir.sina.tgsstudio.editor.PropKind.PATH) {
            val vals = (KeyframeOps.list(entry.prop).getOrNull(index)?.get("s") as? ir.sina.tgsstudio.document.json.JsonArr)?.items?.mapNotNull { (it as? ir.sina.tgsstudio.document.json.JsonNum)?.value?.toDouble() }?.toDoubleArray()
            if (vals != null) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                vals.take(4).forEachIndexed { i, d -> NumberField(d, { nv -> val c = vals.copyOf(); c[i] = nv; state.act { setKeyframeValue(entry, index, c) } }, Modifier.weight(1f), decimals = 2) }
            }
        }
    }
}


/** Clamp a group drag so selected keyframes cannot collide with unselected keys in any property row. */
private fun clampKeyframeGroupDelta(
    rows: List<PropEntry>,
    selection: Set<Pair<Int, Int>>,
    requested: Double,
    minFrame: Double,
    maxFrame: Double,
): Double {
    if (requested == 0.0) return 0.0
    var allowed = requested
    selection.groupBy({ it.first }, { it.second }).forEach { (row, selectedIndices) ->
        val prop = rows.getOrNull(row)?.prop ?: return@forEach
        val times = KeyframeOps.times(prop)
        val selected = selectedIndices.toSet()
        selectedIndices.forEach keyLoop@{ index ->
            val time = times.getOrNull(index) ?: return@keyLoop
            if (requested > 0.0) {
                val nextUnselected = times.indices.asSequence()
                    .filter { it !in selected }
                    .map { times[it] }
                    .filter { it > time + 0.5 }
                    .minOrNull()
                val boundary = nextUnselected?.minus(1.0) ?: maxFrame
                allowed = minOf(allowed, boundary - time)
            } else {
                val previousUnselected = times.indices.asSequence()
                    .filter { it !in selected }
                    .map { times[it] }
                    .filter { it < time - 0.5 }
                    .maxOrNull()
                val boundary = previousUnselected?.plus(1.0) ?: minFrame
                allowed = maxOf(allowed, boundary - time)
            }
        }
    }
    return allowed.toInt().toDouble()
}

/** Move selected keyframe objects as one group, preserving their identities as their indices change. */
private fun moveKeyframeGroup(
    rows: List<PropEntry>,
    selection: Set<Pair<Int, Int>>,
    delta: Double,
): Set<Pair<Int, Int>> {
    if (delta == 0.0) return selection
    val movedSelection = linkedSetOf<Pair<Int, Int>>()
    selection.groupBy({ it.first }, { it.second }).forEach { (row, indices) ->
        val prop = rows.getOrNull(row)?.prop ?: return@forEach
        val objects = indices.distinct().mapNotNull { index ->
            KeyframeOps.list(prop).getOrNull(index)?.let { index to it }
        }
        val ordered = if (delta > 0.0) objects.sortedByDescending { it.first } else objects.sortedBy { it.first }
        ordered.forEach { (_, keyframe) ->
            val currentIndex = KeyframeOps.list(prop).indexOfFirst { it === keyframe }
            if (currentIndex >= 0) {
                val currentTime = KeyframeOps.times(prop).getOrNull(currentIndex)
                if (currentTime != null) KeyframeOps.move(prop, currentIndex, currentTime + delta)
            }
        }
        objects.forEach { (_, keyframe) ->
            val newIndex = KeyframeOps.list(prop).indexOfFirst { it === keyframe }
            if (newIndex >= 0) movedSelection += row to newIndex
        }
    }
    return movedSelection
}

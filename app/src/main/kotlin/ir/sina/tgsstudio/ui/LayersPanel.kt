package ir.sina.tgsstudio.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.sina.tgsstudio.document.LayerNode
import ir.sina.tgsstudio.document.LayerRef
import ir.sina.tgsstudio.document.LayerType
import ir.sina.tgsstudio.document.ShapeKind
import ir.sina.tgsstudio.document.ShapeRef
import ir.sina.tgsstudio.document.json.JsonArr
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.editor.LayerTarget
import ir.sina.tgsstudio.editor.OpResult
import ir.sina.tgsstudio.editor.ShapeTarget
import ir.sina.tgsstudio.editor.Target
import kotlin.math.roundToInt

private class LayerRow(val target: Target, val depth: Int, val name: String, val icon: Ic, val hidden: Boolean, val expandable: Boolean, val key: String)

private fun buildRows(state: EditorState, expanded: Set<String>): List<LayerRow> {
    val doc = state.session.doc
    val assetsById = doc.root.arr("assets")?.items.orEmpty().filterIsInstance<JsonObj>().associateBy { it.string("id") }
    val rows = ArrayList<LayerRow>()
    fun shapes(layer: LayerRef, items: List<ir.sina.tgsstudio.document.ShapeItem>, prefix: List<Int>, depth: Int) {
        items.forEachIndexed { i, s ->
            if (s.kind == ShapeKind.TRANSFORM) return@forEachIndexed
            val path = prefix + i
            val key = "s:${layer.scope}:${layer.index}:${path.joinToString(".")}"
            val isGroup = s.kind == ShapeKind.GROUP
            val icon = when (s.kind) { ShapeKind.GROUP -> Ic.Folder; ShapeKind.PATH -> Ic.Path; ShapeKind.RECT -> Ic.Rect; ShapeKind.ELLIPSE -> Ic.Ellipse; ShapeKind.STAR -> Ic.Star; else -> Ic.Shape }
            rows += LayerRow(ShapeTarget(ShapeRef(layer, path)), depth, s.name.ifBlank { s.typeCode ?: "" }, icon, s.hidden, isGroup, key)
            if (isGroup && key in expanded) shapes(layer, s.children, path, depth + 1)
        }
    }
    fun layers(scope: String?, list: List<ir.sina.tgsstudio.document.Layer>, depth: Int) {
        // the parent/child tree: children sit under their parent (a layer's `parent` field), siblings keep document order
        fun emit(node: LayerNode, d: Int) {
            val l = node.layer
            val isFxController = l.type == LayerType.NULL && l.name.startsWith("Fx:")
            if (isFxController) {
                // Effect controllers are implementation details. Show the original artwork as
                // the visible layer and keep generated depth/glow pieces nested beneath it.
                val sourceChild = node.children.firstOrNull {
                    !it.layer.name.startsWith("Fx:") && it.layer.type != LayerType.NULL
                }
                if (sourceChild != null) {
                    val source = sourceChild.layer
                    val sourceIndex = list.indexOfFirst { it === source }
                    if (sourceIndex >= 0) {
                        val sourceRef = LayerRef(scope, sourceIndex)
                        val sourceKey = "l:$scope:$sourceIndex"
                        val generated = node.children.filterNot { it === sourceChild }
                        val sourceAsset = assetsById[source.refId]
                        val sourceIsVideo = source.type == LayerType.IMAGE && !sourceAsset?.string("sinaVideoPath").isNullOrBlank()
                        val sourceIcon = when (source.type) {
                            LayerType.SHAPE -> Ic.Shape
                            LayerType.NULL -> Ic.NullLayer
                            LayerType.PRECOMP -> Ic.Precomp
                            LayerType.AUDIO -> Ic.AudioWave
                            LayerType.IMAGE -> if (sourceIsVideo) Ic.Video else Ic.Svg
                            LayerType.TEXT -> Ic.Text
                            else -> Ic.Layers
                        }
                        val sourceName = source.name.ifBlank { "Layer ${source.index ?: sourceIndex}" }
                        val displayName = when {
                            source.type == LayerType.AUDIO && !sourceName.contains("audio", ignoreCase = true) -> "$sourceName · Audio"
                            sourceIsVideo && !sourceName.contains("video", ignoreCase = true) -> "$sourceName · Video"
                            else -> sourceName
                        }
                        rows += LayerRow(
                            LayerTarget(sourceRef), d, displayName, sourceIcon, source.hidden,
                            generated.isNotEmpty() || sourceChild.children.isNotEmpty(), sourceKey,
                        )
                        sourceChild.children.forEach { emit(it, d + 1) }
                        if (sourceKey in expanded) generated.forEach { emit(it, d + 1) }
                        return
                    }
                }
                val onlyChild = node.children.singleOrNull()
                if (onlyChild != null && onlyChild.layer.type == LayerType.NULL && onlyChild.layer.name.startsWith("Fx:")) {
                    emit(onlyChild, d)
                    return
                }
            }

            val i = list.indexOfFirst { it === l }
            if (i < 0) return
            val ref = LayerRef(scope, i)
            val key = "l:$scope:$i"
            val asset = assetsById[l.refId]
            val isVideo = l.type == LayerType.IMAGE && !asset?.string("sinaVideoPath").isNullOrBlank()
            val icon = when (l.type) {
                LayerType.SHAPE -> Ic.Shape
                LayerType.NULL -> Ic.NullLayer
                LayerType.PRECOMP -> Ic.Precomp
                LayerType.AUDIO -> Ic.AudioWave
                LayerType.IMAGE -> if (isVideo) Ic.Video else Ic.Svg
                LayerType.TEXT -> Ic.Text
                else -> Ic.Layers
            }
            val baseName = l.name.ifBlank { "Layer ${l.index ?: i}" }
            val displayName = when {
                l.type == LayerType.AUDIO && !baseName.contains("audio", ignoreCase = true) -> "$baseName · Audio"
                isVideo && !baseName.contains("video", ignoreCase = true) -> "$baseName · Video"
                else -> baseName
            }
            val expandable = l.type == LayerType.SHAPE || l.type == LayerType.PRECOMP
            rows += LayerRow(LayerTarget(ref), d, displayName, icon, l.hidden, expandable, key)
            node.children.forEach { emit(it, d + 1) }
            if (key in expanded) {
                if (l.type == LayerType.SHAPE) shapes(ref, l.shapes, emptyList(), d + 1)
                if (l.type == LayerType.PRECOMP) doc.precomps.firstOrNull { it.id == l.refId }?.let { layers(it.id, it.layers, d + 1) }
            }
        }
        LayerNode.build(list).forEach { emit(it, depth) }
    }
    layers(null, doc.layers, 0)
    return rows
}

/** Every actual layer in the root composition and its precompositions; shape groups are not layers. */
private fun allLayerTargets(state: EditorState): List<Target> {
    val targets = ArrayList<Target>()
    state.session.doc.layers.indices.forEach { index ->
        targets += LayerTarget(LayerRef(null, index))
    }
    state.session.doc.precomps.forEach { precomp ->
        precomp.layers.indices.forEach { index ->
            targets += LayerTarget(LayerRef(precomp.id, index))
        }
    }
    return targets
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LayersPanel(
    state: EditorState,
    onReplacePathFromSvg: (ShapeRef) -> Unit = {},
    onAddTextToTarget: (Target) -> Unit = {},
    onImportSvgToTarget: (Target) -> Unit = {},
    onEditText: (ShapeTarget) -> Unit = {},
    onConvertLiveTextLayer: (LayerTarget) -> Unit = {},
    onEditLiveTextLayer: (LayerTarget) -> Unit = {},
) {
    val tick = state.tick
    val expanded = remember { mutableStateListOf<String>() }
    val rows = remember(tick, expanded.toList()) { buildRows(state, expanded.toSet()) }
    var renaming by remember { mutableStateOf<Target?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf<List<LayerRef>?>(null) }
    var pathPickingFor by remember { mutableStateOf<ShapeRef?>(null) }
    val selectedLayers = state.session.selection.filterIsInstance<LayerTarget>().map { it.layer }
    val rowHeight = 48.dp
    val rowPx = with(LocalDensity.current) { rowHeight.toPx() }

    Column2 {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Ic.Layers, StudioColors.Accent, 20.dp)
            Text(tr("Layers", "لایه‌ها"), color = StudioColors.TextPrimary, fontSize = 16.sp, modifier = Modifier.padding(horizontal = 8.dp).weight(1f))
            SmallButton(tr(if (state.multiSelect) "Done" else "Multi-select", if (state.multiSelect) "پایان انتخاب" else "انتخاب چندگانه"), {
                state.multiSelect = !state.multiSelect
            }, ic = Ic.Check)
            Spacer(Modifier.width(6.dp))
            SmallButton(tr("Select all", "انتخاب همه"), {
                state.multiSelect = true
                state.act { select(allLayerTargets(state)) }
            }, ic = Ic.Check)
            Spacer(Modifier.width(6.dp))
            SmallButton(tr("Deselect", "لغو انتخاب"), {
                state.act { clearSelection() }
                state.multiSelect = false
            }, enabled = state.session.selection.isNotEmpty())
            IconBtn(
                Ic.Trash,
                {
                    val targets = selectedLayers.distinct().map { ir.sina.tgsstudio.editor.LayerTarget(it) }
                    if (targets.isNotEmpty()) {
                        state.act { select(targets); deleteSelection() }
                        state.multiSelect = false
                    }
                },
                enabled = selectedLayers.isNotEmpty(),
                size = 34.dp,
                iconSize = 17.dp,
                tint = StudioColors.Danger,
            )
        }
        if (rows.isEmpty()) Text(tr("No layers yet. Open the left tools menu to add an object.", "هنوز لایه‌ای نیست. از منوی ابزار سمت چپ یک آبجکت اضافه کنید."), color = StudioColors.TextMuted, modifier = Modifier.padding(16.dp))
        LazyColumn(Modifier.fillMaxWidth()) {
            items(rows, key = { it.key }) { row ->
                val selected = row.target in state.session.selection
                val locked = state.session.isLocked(row.target.layer) && row.target is LayerTarget
                var dragY by remember { mutableStateOf(0f) }
                Row(
                    Modifier.fillMaxWidth().height(rowHeight)
                        .background(if (selected) StudioColors.AccentSoft else StudioColors.Panel)
                        .combinedClickable(
                            onClick = {
                                val cur = state.session.selection
                                state.act { select(if (state.multiSelect) (if (row.target in cur) cur - row.target else cur + row.target) else listOf(row.target)) }
                                // A normal tap from the Layers tree must open the same inspector
                                // as a canvas long-press. Selection stays shared with the session,
                                // so Path rows feed Masks and multi-selected Layer rows feed Track Matte.
                                state.openToolSettingsForSelection()
                            },
                            onLongClick = {
                                state.multiSelect = false
                                state.act { select(listOf(row.target)) }
                                state.openToolSettingsForSelection()
                            },
                        )
                        .pointerInput(row.key) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { dragY = 0f },
                                onDrag = { _, d -> dragY += d.y },
                                onDragEnd = { val delta = (dragY / rowPx).roundToInt(); if (delta != 0) state.act { move(row.target, delta) } },
                            )
                        }
                        .padding(start = (8 + row.depth * 18).dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (row.expandable) {
                        IconBtn(if (row.key in expanded) Ic.ChevronDown else Ic.Chevron, { if (row.key in expanded) expanded.remove(row.key) else expanded.add(row.key) }, size = 32.dp, iconSize = 16.dp)
                    } else Spacer(Modifier.width(32.dp))
                    Checkbox(
                        checked = selected,
                        onCheckedChange = { checked ->
                            state.multiSelect = true
                            val current = state.session.selection
                            state.act { select(if (checked) current + row.target else current - row.target) }
                        },
                        modifier = Modifier.size(32.dp),
                    )
                    Icon(row.icon, if (row.hidden) StudioColors.TextMuted else StudioColors.TextPrimary, 20.dp)
                    Text(
                        row.name, color = if (row.hidden) StudioColors.TextMuted else StudioColors.TextPrimary, fontSize = 14.sp, maxLines = 1,
                        modifier = Modifier.padding(horizontal = 10.dp).weight(1f),
                    )
                    IconBtn(if (row.hidden) Ic.EyeOff else Ic.Eye, { state.setLayerVisibility(row.target, !row.hidden) }, size = 38.dp, iconSize = 18.dp)
                    if (row.target is LayerTarget) IconBtn(if (locked) Ic.Lock else Ic.Unlock, { state.act { toggleLock(row.target.layer) } }, size = 38.dp, iconSize = 18.dp, tint = if (locked) StudioColors.Warning else null)
                    Box {
                        IconBtn(Ic.More, { menuFor = row.key }, size = 38.dp, iconSize = 18.dp)
                        DropdownMenu(menuFor == row.key, { menuFor = null }, containerColor = StudioColors.PanelRaised) {
                            @Composable fun item(label: String, onClick: () -> Unit) = DropdownMenuItem(text = { Text(label, color = StudioColors.TextPrimary) }, onClick = { menuFor = null; onClick() })
                            item(tr("Rename", "تغییر نام")) { renaming = row.target }
                            item(tr("Add text inside", "افزودن متن داخل این مورد")) { onAddTextToTarget(row.target) }
                            item(tr("Import SVG inside", "واردکردن SVG داخل این مورد")) { onImportSvgToTarget(row.target) }
                            if (row.target is ShapeTarget && !state.session.index.shapeRaw(row.target.ref)?.string("sinaText").isNullOrBlank()) {
                                item(tr("Edit text", "ویرایش متن")) { onEditText(row.target) }
                                item(tr("Convert text to shapes", "تبدیل متن به شکل")) {
                                    state.act { convertEditableTextToShapes(row.target) }
                                }
                            }
                            if (row.target is LayerTarget) {
                                if (state.session.index.layerRaw(row.target.layer)?.int("ty") == 5) {
                                    item(tr("Edit live text", "ویرایش متن زنده")) { onEditLiveTextLayer(row.target) }
                                    item(tr("Convert text to shapes", "تبدیل متن به شکل")) { onConvertLiveTextLayer(row.target) }
                                }
                                item(tr("Copy layer + sublayers", "کپی لایه و زیرلایه‌ها")) {
                                    val copied = state.act { copyLayer(row.target.layer) }
                                    state.message = if (copied) (if (state.isFa) "لایه و زیرلایه‌ها کپی شدند." else "Layer and sublayers copied.") else (if (state.isFa) "کپی انجام نشد." else "Copy failed.")
                                }
                                if (state.session.canPasteLayer(row.target.layer)) {
                                    item(tr("Paste copied layer above", "چسباندن لایهٔ کپی‌شده در بالا")) {
                                        val pasted = state.act { pasteLayerAbove(row.target.layer) }
                                        state.message = if (pasted != null) (if (state.isFa) "لایه و زیرلایه‌ها چسبانده شدند." else "Layer and sublayers pasted.") else (if (state.isFa) "چسباندن انجام نشد." else "Paste failed.")
                                    }
                                }
                                if (state.session.canPasteLayer(row.target.layer)) {
                                    item(tr("Paste as sublayer", "چسباندن به‌عنوان زیرلایه")) {
                                        val pasted = state.act { pasteLayerAsChild(row.target.layer) }
                                        state.message = if (pasted != null) (if (state.isFa) "لایه و زیرلایه‌ها داخل این لایه چسبانده شدند." else "Layer subtree pasted as a child.") else (if (state.isFa) "چسباندن به‌عنوان زیرلایه انجام نشد." else "Paste as sublayer failed.")
                                    }
                                }
                                val childLayers = state.session.childrenOf(row.target.layer)
                                if (childLayers.isNotEmpty()) {
                                    item(tr("Ungroup sublayers", "بازکردن زیرلایه‌ها")) {
                                        val result = state.act { ungroupLayerHierarchy(row.target.layer, false) }
                                        state.message = when {
                                            result.refused != null -> if (state.isFa) "برای حفظ ظاهر، این گروه Transform غیرقابل‌انتقال یا انیمیشن‌دار دارد و بازکردن آن متوقف شد." else "Ungroup was refused to preserve appearance: this group has an animated or non-identity transform."
                                            else -> if (state.isFa) "زیرلایه‌ها به لایه‌های مستقل تبدیل شدند." else "Sublayers were promoted to independent layers."
                                        }
                                    }
                                    item(tr("Ungroup all recursively", "بازکردن تمام زیرلایه‌ها به‌صورت بازگشتی")) {
                                        val result = state.act { ungroupLayerHierarchy(row.target.layer, true) }
                                        state.message = when {
                                            result.refused != null -> if (state.isFa) "برای حفظ ظاهر، یکی از گروه‌های داخلی Transform غیرقابل‌انتقال یا انیمیشن‌دار دارد؛ هیچ تغییری اعمال نشد." else "Recursive ungroup was refused because a nested group has an animated or non-identity transform."
                                            else -> if (state.isFa) "تمام زیرلایه‌ها مستقل شدند." else "All nested sublayers were promoted."
                                        }
                                    }
                                }
                                item(tr("Exclude Reveal · Wipe", "آشکارسازی Exclude · Wipe")) {
                                    val count = state.act { applyWipeMatteToLayersBelow(row.target.layer, false) }
                                    state.message = if (count > 0) {
                                        if (state.isFa) "کنترل‌کننده مخفی شد و $count لایه زیرین به آن متصل شدند؛ با Transform همین لایه حرکت Wipe را انیمیت کن."
                                        else "Controller hidden; $count lower layers now follow its alpha wipe. Animate this layer's Transform to move the wipe."
                                    } else if (state.isFa) "لایه زیرین واجد شرایطی پیدا نشد یا یکی از آن‌ها Matte فعال دارد." else "No eligible lower layers found, or a target already has a matte."
                                }
                                item(tr("Mask Hide · Wipe", "پنهان‌سازی Mask · Wipe")) {
                                    val count = state.act { applyWipeMatteToLayersBelow(row.target.layer, true) }
                                    state.message = if (count > 0) {
                                        if (state.isFa) "Mask به‌عنوان کنترل‌کننده مخفی شد و $count لایه زیرین با ماسک معکوس متصل شدند؛ Transform این لایه را انیمیت کن."
                                        else "Mask controller hidden; $count lower layers now use an inverted alpha matte. Animate this layer's Transform."
                                    } else if (state.isFa) "لایه زیرین واجد شرایطی پیدا نشد یا یکی از آن‌ها Matte فعال دارد." else "No eligible lower layers found, or a target already has a matte."
                                }
                                if (state.session.index.layerRaw(row.target.layer)?.int("sinaWipeMode") != null) {
                                    item(tr("Remove Wipe Matte", "حذف Wipe Matte")) {
                                        val count = state.act { removeWipeMatte(row.target.layer) }
                                        state.message = if (count > 0) (if (state.isFa) "Wipe Matte از $count لایه حذف شد." else "Wipe Matte removed from $count layers.") else (if (state.isFa) "چیزی برای حذف نبود." else "Nothing to remove.")
                                    }
                                }
                                val sel = if (row.target.layer in selectedLayers) selectedLayers else listOf(row.target.layer)
                                item(tr("Set parent…", "تعیین والد…")) { picking = sel }
                                if (sel.any { state.session.parentOf(it) != null }) item(tr("Detach from parent", "جدا کردن از والد")) { reportParent(state, state.act { setParent(sel, null) }, expanded, null) }
                                item(tr("Create parent (Null)", "ساخت والد (Null)")) { state.act { createNullParent(sel) } }
                            }
                            item(tr("Duplicate", "تکثیر")) { state.act { select(listOf(row.target)); duplicateSelection() } }
                            item(tr("Move up", "بالا بردن")) { state.act { move(row.target, -1) } }
                            item(tr("Move down", "پایین بردن")) { state.act { move(row.target, 1) } }
                            if (row.target is ShapeTarget && state.session.index.shapeRaw(row.target.ref)?.string("ty") == "sh") {
                                item(tr("Replace Path…", "جایگزینی Path…")) { pathPickingFor = row.target.ref }
                                item(tr("Replace Path from SVG…", "جایگزینی Path از فایل SVG…")) { onReplacePathFromSvg(row.target.ref) }
                            }
                            if (row.target is ShapeTarget) {
                                val selectedShapeTargets = state.session.selection.filterIsInstance<ShapeTarget>()
                                val shapesToGroup = if (row.target in selectedShapeTargets) selectedShapeTargets else listOf(row.target)
                                item(tr("Group selected shapes", "گروه‌کردن اشکال انتخاب‌شده")) {
                                    val result = state.act {
                                        select(shapesToGroup)
                                        groupSelection()
                                    }
                                    handleResult(state, result)
                                }
                                if (row.icon == Ic.Folder) item(tr("Ungroup", "خارج کردن از گروه")) { state.act { select(listOf(row.target)); handleResult(state, ungroupSelection()) } }
                                if (row.target.ref.parent != null) item(tr("Move out of group", "انتقال به بیرون گروه")) { handleResult(state, state.act { moveShapeOut(row.target) }) }
                                val sel = state.session.selection.filterIsInstance<ShapeTarget>().filter { it != row.target }
                                if (row.icon == Ic.Folder && sel.isNotEmpty()) item(tr("Move selected into this group", "انتقال انتخاب‌شده‌ها به این گروه")) { sel.forEach { s -> handleResult(state, state.act { moveShapeInto(s, row.target) }) } }
                            }
                            item(tr("Delete", "حذف")) { state.act { select(listOf(row.target)); deleteSelection() } }
                        }
                    }
                }
            }
        }
    }

    picking?.let { kids ->
        ParentPickerDialog(state, kids, onPick = { parent ->
            picking = null
            reportParent(state, state.act { setParent(kids, parent) }, expanded, parent)
        }, onDismiss = { picking = null })
    }

    pathPickingFor?.let { destination ->
        val choices = remember(destination, state.tick) { allPathChoices(state).filter { it.first != destination } }
        AlertDialog(
            onDismissRequest = { pathPickingFor = null },
            containerColor = StudioColors.Panel,
            title = { Text(tr("Replace Path", "جایگزینی Path"), color = StudioColors.TextPrimary) },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    if (choices.isEmpty()) {
                        Text(tr("No other Path is available in this project.", "Path دیگری در این پروژه وجود ندارد."), color = StudioColors.TextMuted)
                    } else choices.forEach { (source, label) ->
                        TextButton(
                            onClick = {
                                val ok = state.act { replacePathGeometry(destination, source) }
                                state.message = if (ok) {
                                    if (state.isFa) "هندسه Path جایگزین شد؛ ظاهر و تبدیل‌های مقصد حفظ شدند."
                                    else "Path geometry replaced; destination styling and transforms were preserved."
                                } else if (state.isFa) "جایگزینی Path انجام نشد." else "Path replacement failed."
                                pathPickingFor = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(label, color = StudioColors.TextPrimary) }
                    }
                }
            },
            confirmButton = { TextButton({ pathPickingFor = null }) { Text(tr("Cancel", "انصراف"), color = StudioColors.TextMuted) } },
        )
    }

    renaming?.let { t ->
        var text by remember(t) { mutableStateOf(state.session.let { Targets2.name(it, t) }) }
        AlertDialog(
            onDismissRequest = { renaming = null }, containerColor = StudioColors.Panel,
            title = { Text(tr("Rename", "تغییر نام"), color = StudioColors.TextPrimary) },
            text = { OutlinedTextField(text, { text = it }, singleLine = true) },
            confirmButton = { TextButton({ state.act { rename(t, text.ifBlank { "Layer" }) }; renaming = null }) { Text(tr("OK", "تأیید"), color = StudioColors.Accent) } },
            dismissButton = { TextButton({ renaming = null }) { Text(tr("Cancel", "انصراف"), color = StudioColors.TextMuted) } },
        )
    }
}

internal fun handleResult(state: EditorState, r: OpResult) {
    if (r is OpResult.Refused) {
        state.message = when (r.reason) {
            OpResult.Reason.GROUP_HAS_TRANSFORM -> if (state.isFa) "این گروه تبدیل (Transform) دارد؛ اول آن را به حالت پیش‌فرض برگردانید." else "This group has a transform. Reset it before ungrouping."
            OpResult.Reason.WOULD_NEST_INTO_SELF -> if (state.isFa) "یک گروه را نمی‌توان داخل خودش گذاشت." else "A group can't be moved into itself."
            OpResult.Reason.NOT_FOUND -> if (state.isFa) "عنصر پیدا نشد." else "Element not found."
            OpResult.Reason.INCOMPATIBLE -> if (state.isFa) "جایگزینی فقط بین دو لایه برداری (Shape) در یک ترکیب ممکن است." else "Replace works only between two shape layers in the same composition."
            else -> if (state.isFa) "این کار روی انتخاب فعلی ممکن نیست." else "That isn't possible for the current selection."
        }
        state.changed()
    }
}

internal object Targets2 {
    fun name(s: ir.sina.tgsstudio.editor.EditorSession, t: Target): String = ir.sina.tgsstudio.editor.Targets.name(s.index, t)
}

@Composable
internal fun Column2(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) =
    androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth(), content = content)

/** Tells the user what a parent/detach operation did; opens the parent so the new hierarchy is visible. */
internal fun reportParent(state: EditorState, r: ir.sina.tgsstudio.editor.ParentResult, expanded: MutableList<String>, parent: LayerRef?) {
    if (r.refused != null) {
        state.message = when (r.refused) {
            OpResult.Reason.WOULD_NEST_INTO_SELF -> if (state.isFa) "این اتصال یک حلقه می‌سازد: یک لایه نمی‌تواند والدِ والدِ خودش باشد." else "That would create a loop: a layer can't be the parent of its own parent."
            else -> if (state.isFa) "این اتصال ممکن نیست." else "That link isn't possible."
        }
    } else {
        parent?.let { p -> val k = "l:${p.scope}:${p.index}"; if (k !in expanded) expanded.add(k) }
        state.message = when {
            r.movedLayers.isNotEmpty() -> if (state.isFa) "${r.movedLayers.size} لایه انیمیشن یا کجی دارند؛ مقدارهایشان حفظ شد و ممکن است جابه‌جا شوند." else "${r.movedLayers.size} layer(s) have animation or skew; their values were kept, so they may shift."
            parent == null -> if (state.isFa) "از والد جدا شد؛ جایش تغییر نکرد." else "Detached; position unchanged."
            else -> if (state.isFa) "وصل شد؛ جای لایه تغییر نکرد." else "Linked; position unchanged."
        }
    }
    state.changed()
}

@Composable
private fun ParentPickerDialog(state: EditorState, children: List<LayerRef>, onPick: (LayerRef?) -> Unit, onDismiss: () -> Unit) {
    val doc = state.session.doc
    val candidates = remember(state.tick, children) { state.session.parentCandidates(children) }
    val names = remember(state.tick) { doc.layers.map { it.name.ifBlank { "Layer" } } }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = StudioColors.Panel,
        title = { Text(tr("Choose a parent", "والد را انتخاب کنید"), color = StudioColors.TextPrimary) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    tr("The layer follows its parent's movement, rotation and scale and keeps its place. Opacity is not inherited.", "لایه حرکت، چرخش و اندازهٔ والد را دنبال می‌کند و جایش تغییر نمی‌کند. شفافیت منتقل نمی‌شود."),
                    color = StudioColors.TextMuted, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp),
                )
                Text(tr("None (detach)", "هیچ‌کدام (جدا کردن)"), color = StudioColors.Danger, modifier = Modifier.fillMaxWidth().clickable { onPick(null) }.padding(vertical = 12.dp))
                candidates.forEach { c ->
                    Text(names.getOrElse(c.index) { "Layer" }, color = StudioColors.TextPrimary, modifier = Modifier.fillMaxWidth().clickable { onPick(c) }.padding(vertical = 12.dp))
                }
                if (candidates.isEmpty()) Text(tr("No other layer can be a parent.", "لایهٔ دیگری برای والد شدن نیست."), color = StudioColors.TextMuted)
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onDismiss) { Text(tr("Cancel", "انصراف"), color = StudioColors.TextMuted) } },
    )
}

/** Lists editable path nodes across the main composition and imported precompositions. */
private fun allPathChoices(state: EditorState): List<Pair<ShapeRef, String>> {
    val result = mutableListOf<Pair<ShapeRef, String>>()
    fun scanShapes(layer: LayerRef, items: JsonArr?, prefix: List<Int>, label: String) {
        items?.items?.forEachIndexed { index, value ->
            val shape = value as? JsonObj ?: return@forEachIndexed
            val path = prefix + index
            val name = shape.string("nm")?.takeIf { it.isNotBlank() } ?: when (shape.string("ty")) {
                "sh" -> "Path"
                "gr" -> "Group"
                else -> shape.string("ty") ?: "Shape"
            }
            when (shape.string("ty")) {
                "sh" -> result += ShapeRef(layer, path) to "$label / $name"
                "gr" -> scanShapes(layer, shape.arr("it"), path, "$label / $name")
            }
        }
    }
    fun scanLayers(scope: String?, layers: JsonArr?, scopeLabel: String) {
        layers?.items?.forEachIndexed { index, value ->
            val layer = value as? JsonObj ?: return@forEachIndexed
            if (layer.int("ty") == 4) {
                val name = layer.string("nm")?.takeIf { it.isNotBlank() } ?: "Layer ${index + 1}"
                scanShapes(LayerRef(scope, index), layer.arr("shapes"), emptyList(), "$scopeLabel / $name")
            }
        }
    }
    scanLayers(null, state.session.doc.root.arr("layers"), "Main")
    state.session.doc.precomps.forEach { precomp ->
        scanLayers(precomp.id, precomp.raw.arr("layers"), precomp.raw.string("nm") ?: precomp.id ?: "Precomp")
    }
    return result
}

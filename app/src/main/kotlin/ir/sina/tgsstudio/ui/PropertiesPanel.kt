package ir.sina.tgsstudio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.rememberUpdatedState
import ir.sina.tgsstudio.editor.GradientOpacityStop
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.sina.tgsstudio.editor.AnimatedProps
import ir.sina.tgsstudio.editor.KeyframeOps
import ir.sina.tgsstudio.editor.GradientValues
import ir.sina.tgsstudio.editor.LayerTarget
import ir.sina.tgsstudio.editor.PathOps
import ir.sina.tgsstudio.editor.PropEntry
import ir.sina.tgsstudio.editor.PropKind
import ir.sina.tgsstudio.editor.PropWrite
import ir.sina.tgsstudio.editor.ShapeTarget
import ir.sina.tgsstudio.editor.Spaces
import ir.sina.tgsstudio.editor.Target
import ir.sina.tgsstudio.editor.TransformOps
import ir.sina.tgsstudio.editor.TrimAnim
import ir.sina.tgsstudio.renderer.PropEval
import ir.sina.tgsstudio.renderer.Rgba

@Composable
fun propLabel(key: String, owner: String? = null): String = when {
    key == "start" && owner?.contains("trim", ignoreCase = true) == true -> tr("Trim start %", "شروع برش ٪")
    key == "end" && owner?.contains("trim", ignoreCase = true) == true -> tr("Trim end %", "پایان برش ٪")
    key == "offset" && owner?.contains("trim", ignoreCase = true) == true -> tr("Trim offset °", "جابه‌جایی برش °")
    else -> when (key) {
        "a" -> tr("Anchor", "نقطهٔ لنگر"); "p", "position" -> tr("Position", "موقعیت"); "s" -> tr("Scale", "مقیاس"); "r" -> tr("Rotation", "چرخش")
        "o" -> tr("Opacity", "شفافیت"); "c" -> tr("Color", "رنگ"); "w" -> tr("Stroke width", "ضخامت خط"); "path" -> tr("Path", "مسیر")
        "gradient" -> tr("Gradient stops", "ایستگاه‌های گرادیان"); "start" -> tr("Gradient start", "شروع گرادیان"); "end" -> tr("Gradient end", "پایان گرادیان")
        "size" -> tr("Size", "اندازه"); "roundness" -> tr("Roundness", "گردی گوشه"); "points" -> tr("Points", "تعداد نقاط")
        "outer" -> tr("Outer radius", "شعاع بیرونی"); "inner" -> tr("Inner radius", "شعاع درونی")
        else -> key
    }
}

@Composable
fun ToolWindowProperties(state: EditorState) {
    // The session is a plain Kotlin model. Reading its revision here subscribes this
    // inspector to every EditorState.act()/changed() so newly-added properties render immediately.
    @Suppress("UNUSED_VARIABLE")
    val sessionRevision = state.tick

    val selection = state.session.selection
    val target = selection.firstOrNull() ?: return
    val maskTarget = selection.filterIsInstance<LayerTarget>().firstOrNull()
        ?: LayerTarget(target.layer)
    var activeSection by rememberSaveable { mutableStateOf("transform") }
    // Keep the most frequently used controls first; animation/effects remain in the dock.
    val sections = listOf(
        "transform" to tr("Transform", "تبدیل"),
        "appearance" to tr("Appearance", "ظاهر"),
        "shape" to tr("Shape", "شکل"),
        "path" to tr("Path", "مسیر"),
        "blend" to tr("Blend", "حالت ترکیب"),
    )
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        sections.forEach { (key, label) ->
            SmallButton(label, { activeSection = key }, primary = activeSection == key)
        }
        SmallButton(
            tr("Touchpad", "تاچ‌پد"),
            { state.touchpadWindowOpen = !state.touchpadWindowOpen },
            primary = state.touchpadWindowOpen,
        )
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        when (activeSection) {
            "transform" -> {
                TransformSection(state, target)
                if (target is LayerTarget) LayerTimingSection(state, target)
            }
            "appearance" -> AppearanceSection(state, target)
            "shape" -> {
                ShapeSection(state, target)
                TrimSection(state, target)
            }
            "path" -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                PathSection(state, target)
                MaskSection(state, maskTarget)
                TrackMatteSection(state, maskTarget)
            }
            "blend" -> if (target is LayerTarget) {
                BlendModeSection(state, target)
            } else {
                Text(
                    tr("Select a layer to change its blending mode.", "برای تغییر حالت ترکیب، یک لایه انتخاب کنید."),
                    color = StudioColors.TextMuted,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
private fun MaskSection(state: EditorState, target: LayerTarget) {
    val masks = state.session.maskInversions(target.layer)
    val modes = state.session.maskModes(target.layer)
    val enabledStates = state.session.maskEnabledStates(target.layer)
    val opacities = state.session.maskOpacities(target.layer)
    val feathers = state.session.maskFeathers(target.layer)
    val expansions = state.session.maskExpansions(target.layer)
    val selectedPaths = state.session.selection.filterIsInstance<ShapeTarget>()
        .map { it.ref }.distinct()
    var expandedMask by remember { mutableStateOf<Int?>(null) }
    val modeOptions = listOf(
        "n" to tr("None", "غیرفعال"),
        "a" to tr("Add", "افزودن"),
        "s" to tr("Subtract", "تفریق"),
        "i" to tr("Intersect", "اشتراک"),
        "f" to tr("Difference", "تفاضل"),
    )
    Section(tr("Masks", "ماسک‌ها"), defaultOpen = false) {
        SmallButton(
            tr("Create from selected shapes", "ساخت از شکل‌های انتخاب‌شده"),
            {
                val ok = state.act { addMasksFromPaths(target.layer, selectedPaths) }
                state.message = if (ok) (if (state.isFa) selectedPaths.size.toString() + " شکل به ماسک تبدیل شد" else "Mask created from selected shapes") else (if (state.isFa) "یک یا چند شکل برداری انتخاب کنید." else "Select one or more vector shapes.")
            },
            enabled = selectedPaths.isNotEmpty(),
            ic = Ic.Add,
        )
        if (masks.isEmpty()) {
            Text(tr("No masks in this layer.", "این لایه ماسکی ندارد."), color = StudioColors.TextMuted, fontSize = 12.sp)
        } else {
            masks.forEachIndexed { index, inverted ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr("Mask", "ماسک") + " " + (index + 1), color = StudioColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Box {
                            SmallButton(
                                (modeOptions.firstOrNull { it.first == modes.getOrNull(index) }?.second ?: tr("Add", "افزودن")) + " ▾",
                                { expandedMask = index },
                            )
                            DropdownMenu(expanded = expandedMask == index, onDismissRequest = { expandedMask = null }) {
                                modeOptions.forEach { (mode, label) ->
                                    DropdownMenuItem(
                                        text = { Text(label, color = StudioColors.TextPrimary) },
                                        onClick = { state.act { setMaskMode(target.layer, index, mode) }; expandedMask = null },
                                    )
                                }
                            }
                        }
                        Text(tr("Invert", "معکوس"), color = StudioColors.TextMuted, fontSize = 11.sp)
                        Switch(
                            checked = inverted,
                            onCheckedChange = { state.act { setMaskInverted(target.layer, index, it) } },
                            colors = SwitchDefaults.colors(checkedThumbColor = StudioColors.Accent),
                        )
                        IconBtn(Ic.Trash, { state.act { removeMask(target.layer, index) } }, size = 34.dp, iconSize = 17.dp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(tr("Enabled", "فعال"), color = StudioColors.TextMuted, fontSize = 11.sp)
                        Switch(
                            checked = enabledStates.getOrElse(index) { true },
                            onCheckedChange = { state.act { setMaskEnabled(target.layer, index, it) } },
                            colors = SwitchDefaults.colors(checkedThumbColor = StudioColors.Accent),
                        )
                        Text(tr("Opacity", "شفافیت") + " " + (opacities.getOrElse(index) { 1.0 } * 100).toInt() + "%",
                            color = StudioColors.TextMuted, fontSize = 11.sp)
                    }
                    Slider(
                        value = opacities.getOrElse(index) { 1.0 }.toFloat(),
                        onValueChange = { value -> state.act { setMaskOpacity(target.layer, index, value.toDouble()) } },
                        valueRange = 0f..1f,
                    )
                    Text(tr("Feather X", "نرمی افقی") + ": " + feathers.getOrElse(index) { 0.0 to 0.0 }.first.toInt(),
                        color = StudioColors.TextMuted, fontSize = 11.sp)
                    Slider(
                        value = feathers.getOrElse(index) { 0.0 to 0.0 }.first.toFloat().coerceIn(0f, 100f),
                        onValueChange = { value ->
                            val current = feathers.getOrElse(index) { 0.0 to 0.0 }
                            state.act { setMaskFeather(target.layer, index, value.toDouble(), current.second) }
                        },
                        valueRange = 0f..100f,
                    )
                    Text(tr("Feather Y", "نرمی عمودی") + ": " + feathers.getOrElse(index) { 0.0 to 0.0 }.second.toInt(),
                        color = StudioColors.TextMuted, fontSize = 11.sp)
                    Slider(
                        value = feathers.getOrElse(index) { 0.0 to 0.0 }.second.toFloat().coerceIn(0f, 100f),
                        onValueChange = { value ->
                            val current = feathers.getOrElse(index) { 0.0 to 0.0 }
                            state.act { setMaskFeather(target.layer, index, current.first, value.toDouble()) }
                        },
                        valueRange = 0f..100f,
                    )
                    Text(tr("Expansion", "گسترش") + ": " + expansions.getOrElse(index) { 0.0 }.toInt(),
                        color = StudioColors.TextMuted, fontSize = 11.sp)
                    Slider(
                        value = expansions.getOrElse(index) { 0.0 }.toFloat().coerceIn(-100f, 100f),
                        onValueChange = { value -> state.act { setMaskExpansion(target.layer, index, value.toDouble()) } },
                        valueRange = -100f..100f,
                    )
                }
            }
        }
    }
}

@Composable
private fun TrackMatteSection(state: EditorState, target: LayerTarget) {
    val selected = state.session.selection.filterIsInstance<LayerTarget>().map { it.layer }.distinct()
    val pair = selected.sortedBy { it.index }
    val source = pair.getOrNull(0)
    val destination = pair.getOrNull(1)
    Section(tr("Track Matte", "ترک مت"), defaultOpen = false) {
        Text(
            tr("Select two adjacent layers: the upper layer is the matte source and the lower layer is the target.",
               "دو لایهٔ مجاور انتخاب کنید: لایهٔ بالایی منبع مت و لایهٔ پایینی مقصد است."),
            color = StudioColors.TextMuted, fontSize = 11.sp,
        )
        val valid = source != null && destination != null && source.scope == destination.scope && destination.index == source.index + 1
        if (!valid) Text(tr("Select an adjacent layer pair.", "یک جفت لایهٔ مجاور انتخاب کنید."), color = StudioColors.Warning, fontSize = 11.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            SmallButton(tr("Alpha", "آلفا"), {
                if (valid) state.act { setTrackMatte(destination!!, source!!, 1) }
            }, enabled = valid)
            SmallButton(tr("Alpha Inverted", "آلفا معکوس"), {
                if (valid) state.act { setTrackMatte(destination!!, source!!, 2) }
            }, enabled = valid)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            SmallButton(tr("Luma", "لوما"), {
                if (valid) state.act { setTrackMatte(destination!!, source!!, 3) }
            }, enabled = valid)
            SmallButton(tr("Luma Inverted", "لوما معکوس"), {
                if (valid) state.act { setTrackMatte(destination!!, source!!, 4) }
            }, enabled = valid)
        }
        SmallButton(tr("Remove Track Matte", "حذف ترک مت"), {
            state.act { clearTrackMatte(destination ?: target.layer) }
        })
    }
}

@Composable
private fun BlendModeSection(state: EditorState, target: LayerTarget) {
    val modes = listOf(
        "Normal", "Multiply", "Screen", "Overlay", "Darken", "Lighten",
        "Color Dodge", "Color Burn", "Hard Light", "Soft Light",
        "Difference", "Exclude", "Hue", "Saturation", "Color", "Luminosity", "Add",
    )
    val selectedLayers = state.session.selection.filterIsInstance<LayerTarget>().distinctBy { it.layer }
    val targets = selectedLayers.ifEmpty { listOf(target) }
    val values = targets.map { state.session.layerBlendMode(it.layer).coerceIn(0, modes.lastIndex) }
    val active = values.firstOrNull() ?: 0
    val mixed = values.distinct().size > 1
    var expanded by rememberSaveable(targets.map { it.layer.scope to it.layer.index }) { mutableStateOf(false) }
    Section(tr("Blending mode", "حالت ترکیب"), defaultOpen = true) {
        Text(
            if (targets.size > 1) tr("Applied to all selected layers.", "روی تمام لایه‌های انتخاب‌شده اعمال می‌شود.")
            else tr("Choose how this layer combines with the layers below it.", "نحوه ترکیب این لایه با لایه‌های زیرین را انتخاب کنید."),
            color = StudioColors.TextMuted, fontSize = 11.sp,
        )
        Box {
            SmallButton((if (mixed) tr("Mixed", "ترکیبی") else modes[active]) + " ▾", { expanded = true }, primary = true)
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                modes.forEachIndexed { index, name ->
                    DropdownMenuItem(
                        text = { Text(name, color = if (!mixed && index == active) StudioColors.Accent else StudioColors.TextPrimary) },
                        onClick = {
                            state.act { targets.forEach { setLayerBlendMode(it.layer, index) } }
                            expanded = false
                        },
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallButton(tr("Exclude", "Exclude"), {
                val count = state.act { applyWipeMatteToLayersBelow(target.layer, false) }
                state.message = if (count > 0) {
                    if (state.isFa) "کنترل‌کننده مخفی شد و $count لایه زیرین به آن متصل شدند؛ با Transform همین لایه حرکت Wipe را انیمیت کن."
                    else "Controller hidden; $count lower layers now follow its alpha wipe. Animate this layer's Transform to move the wipe."
                } else if (state.isFa) "لایه زیرین واجد شرایطی پیدا نشد یا یکی از آن‌ها Matte فعال دارد."
                else "No eligible lower layers found, or a target already has a matte."
            })
            SmallButton(tr("Mask", "Mask"), {
                val count = state.act { applyWipeMatteToLayersBelow(target.layer, true) }
                state.message = if (count > 0) {
                    if (state.isFa) "Mask به‌عنوان کنترل‌کننده مخفی شد و $count لایه زیرین با ماسک معکوس متصل شدند؛ Transform این لایه را انیمیت کن."
                    else "Mask controller hidden; $count lower layers now use an inverted alpha matte. Animate this layer's Transform."
                } else if (state.isFa) "لایه زیرین واجد شرایطی پیدا نشد یا یکی از آن‌ها Matte فعال دارد."
                else "No eligible lower layers found, or a target already has a matte."
            })
        }
    }
}

@Composable
private fun LayerTimingSection(state: EditorState, target: LayerTarget) {
    val timing = state.session.layerTiming(target.layer) ?: return
    Section(tr("Layer timing", "زمان‌بندی لایه"), defaultOpen = false) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            NumberField(timing.inPoint, { state.act { setLayerTiming(target.layer, timing.copy(inPoint = it)) } }, Modifier.weight(1f), decimals = 0, label = "In")
            NumberField(timing.outPoint, { state.act { setLayerTiming(target.layer, timing.copy(outPoint = it)) } }, Modifier.weight(1f), decimals = 0, label = "Out")
        }
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField(timing.startTime, { state.act { setLayerTiming(target.layer, timing.copy(startTime = it)) } }, Modifier.weight(1f), decimals = 1, label = "Start")
            NumberField(timing.stretch, { state.act { setLayerTiming(target.layer, timing.copy(stretch = it)) } }, Modifier.weight(1f), decimals = 2, label = "Stretch")
        }
        Text(tr("Timing values are in composition frames; stretch 1.0 is normal speed.", "مقادیر زمان برحسب فریم کامپوزیشن هستند؛ ضریب ۱ سرعت عادی است."), color = StudioColors.TextMuted, fontSize = 11.sp)
    }
}

@Composable
private fun Section(name: String, defaultOpen: Boolean = true, content: @Composable () -> Unit) {
    var open by rememberSaveable(name) { mutableStateOf(defaultOpen) }
    SectionHeader(name, open) { open = !open }
    if (open) Column(Modifier.padding(bottom = 3.dp)) { content() }
}

@Composable
private fun TransformSection(state: EditorState, t: Target) {
    val v = state.session.transformOf(t) ?: return
    var linked by rememberSaveable { mutableStateOf(true) }
    val box = state.session.let { s -> if (t is LayerTarget) ir.sina.tgsstudio.editor.Hit.bounds(s.scene(), t.layer) else ir.sina.tgsstudio.editor.Hit.bounds(s.scene(), t.layer, (t as ShapeTarget).ref.path) }
    Section(tr("Transform", "تبدیل")) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            NumberField(v.x, { state.act { setPosition(t, it, v.y) } }, Modifier.weight(1f), label = "X")
            NumberField(v.y, { state.act { setPosition(t, v.x, it) } }, Modifier.weight(1f), label = "Y")
        }
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            NumberField(box?.width ?: 0.0, { nw ->
                val b = box ?: return@NumberField
                if (b.width > 0.01) { val f = nw / b.width; if (linked) state.act { scaleBy(b.centerX, b.centerY, f) } else state.act { setScale(t, v.scaleX * f, v.scaleY) } }
            }, Modifier.weight(1f), label = "W")
            NumberField(box?.height ?: 0.0, { nh ->
                val b = box ?: return@NumberField
                if (b.height > 0.01) { val f = nh / b.height; if (linked) state.act { scaleBy(b.centerX, b.centerY, f) } else state.act { setScale(t, v.scaleX, v.scaleY * f) } }
            }, Modifier.weight(1f), label = "H")
            IconBtn(if (linked) Ic.Lock else Ic.Unlock, { linked = !linked }, size = 38.dp, iconSize = 18.dp)
        }
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            NumberField(v.scaleX, { state.act { setScale(t, it, if (linked) it else v.scaleY) } }, Modifier.weight(1f), label = "Sx", suffix = "%")
            NumberField(v.scaleY, { state.act { setScale(t, if (linked) it else v.scaleX, it) } }, Modifier.weight(1f), label = "Sy", suffix = "%")
        }
        Labeled(tr("Rotation", "چرخش")) {
            StepperField(v.rotation, { state.act { setRotation(t, it) } }, Modifier.fillMaxWidth(), decimals = 1, suffix = "°", step = 1.0, min = -360.0, max = 360.0)
        }
        Row(Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            NumberField(v.anchorX, { state.act { setAnchor(t, it, v.anchorY) } }, Modifier.weight(1f), label = "Ax")
            NumberField(v.anchorY, { state.act { setAnchor(t, v.anchorX, it) } }, Modifier.weight(1f), label = "Ay")
        }
        AlignmentControls(state)
    }
}

@Composable
private fun AlignmentControls(state: EditorState) {
    val count = state.session.selection.size
    var toCanvas by rememberSaveable { mutableStateOf(false) }
    fun align(horizontal: String? = null, vertical: String? = null) {
        state.act {
            if (toCanvas) alignSelection(horizontal, vertical)
            else alignSelectionToSelection(horizontal, vertical)
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(tr("Alignment", "تراز کردن"), color = StudioColors.TextMuted, fontSize = 10.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            SmallButton(tr("Selection", "محدوده انتخاب"), { toCanvas = false }, primary = !toCanvas, modifier = Modifier.weight(1f), enabled = count > 1)
            SmallButton(tr("Canvas", "بوم"), { toCanvas = true }, primary = toCanvas, modifier = Modifier.weight(1f), enabled = count > 0)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            IconBtn(Ic.AlignLeft, { align(horizontal = "left") }, enabled = count > if (toCanvas) 0 else 1, size = 34.dp, iconSize = 19.dp, modifier = Modifier.semantics { contentDescription = "Align left" })
            IconBtn(Ic.AlignCenter, { align(horizontal = "center") }, enabled = count > if (toCanvas) 0 else 1, size = 34.dp, iconSize = 19.dp, modifier = Modifier.semantics { contentDescription = "Align horizontal center" })
            IconBtn(Ic.AlignRight, { align(horizontal = "right") }, enabled = count > if (toCanvas) 0 else 1, size = 34.dp, iconSize = 19.dp, modifier = Modifier.semantics { contentDescription = "Align right" })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            IconBtn(Ic.AlignTop, { align(vertical = "top") }, enabled = count > if (toCanvas) 0 else 1, size = 34.dp, iconSize = 19.dp, modifier = Modifier.semantics { contentDescription = "Align top" })
            IconBtn(Ic.AlignVerticalCenter, { align(vertical = "middle") }, enabled = count > if (toCanvas) 0 else 1, size = 34.dp, iconSize = 19.dp, modifier = Modifier.semantics { contentDescription = "Align vertical center" })
            IconBtn(Ic.AlignBottom, { align(vertical = "bottom") }, enabled = count > if (toCanvas) 0 else 1, size = 34.dp, iconSize = 19.dp, modifier = Modifier.semantics { contentDescription = "Align bottom" })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            IconBtn(Ic.DistributeH, { state.act { distributeSelectionHorizontally() } }, enabled = count >= 3, size = 34.dp, iconSize = 19.dp, modifier = Modifier.semantics { contentDescription = "Distribute horizontally" })
            IconBtn(Ic.DistributeV, { state.act { distributeSelectionVertically() } }, enabled = count >= 3, size = 34.dp, iconSize = 19.dp, modifier = Modifier.semantics { contentDescription = "Distribute vertically" })
        }
    }
}

@Composable
private fun AppearanceSection(state: EditorState, t: Target) {
    val v = state.session.transformOf(t) ?: return
    var picking by remember { mutableStateOf<String?>(null) }
    var pendingColor by remember { mutableStateOf<Rgba?>(null) }
    var selectedOpacityStop by remember { mutableStateOf<GradientOpacityStop?>(null) }
    var selectedColorStop by remember { mutableIntStateOf(0) }
    val fill = state.session.fillColor(t)
    val stroke = state.session.strokeColor(t)
    val gradient = state.session.gradientOf(t)
    Section(tr("Appearance", "ظاهر")) {
        Labeled(tr("Opacity", "شفافیت")) {
            StepperField(v.opacity, { state.act { setOpacity(t, it) } }, Modifier.fillMaxWidth(), decimals = 0, suffix = "%", step = 1.0, min = 0.0, max = 100.0)
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr("Fill", "پرکننده"), color = StudioColors.TextMuted, fontSize = 13.sp, modifier = Modifier.weight(1f))
            if (fill == null) SmallButton(tr("Add fill", "افزودن پرکننده"), { state.act { setFillColor(t, Rgba(0.12, 0.48, 1.0, 1.0)) } }, ic = Ic.Add)
            else { Swatch(fill.toColor(), { picking = "fill" }); IconBtn(Ic.Trash, { state.act { removeFill(t) } }, size = 36.dp, iconSize = 18.dp) }
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr("Stroke", "خط دور"), color = StudioColors.TextMuted, fontSize = 13.sp, modifier = Modifier.weight(1f))
            if (stroke == null) SmallButton(tr("Add stroke", "افزودن خط دور"), { state.act { setStrokeColor(t, Rgba(1.0, 1.0, 1.0, 1.0)); setStrokeWidth(t, 6.0) } }, ic = Ic.Add)
            else { Swatch(stroke.toColor(), { picking = "stroke" }); IconBtn(Ic.Trash, { state.act { removeStroke(t) } }, size = 36.dp, iconSize = 18.dp) }
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr("Gradient", "گرادیان"), color = StudioColors.TextMuted, fontSize = 13.sp, modifier = Modifier.weight(1f))
            if (gradient == null) SmallButton(tr("Add", "افزودن"), { state.act { addGradientFill(t) } }, ic = Ic.Add)
            else {
                SmallButton(
                    if (state.gradientEditTarget == t) tr("Done", "پایان") else tr("Edit", "ویرایش"),
                    {
                        state.gradientEditTarget = if (state.gradientEditTarget == t) null else t
                        state.tool = Tool.SELECT
                        state.changed()
                    },
                    primary = state.gradientEditTarget == t,
                )
                IconBtn(Ic.Trash, { state.act { removeGradientFill(t) }; state.gradientEditTarget = null }, size = 36.dp, iconSize = 18.dp)
            }
        }
        if (gradient != null) {
            val orderedColors = gradient.stops.sortedBy { it.position }
            val opacityStops = (gradient.opacityStops.ifEmpty {
                gradient.stops.map { GradientOpacityStop(it.position, it.color.a) }
            }).sortedBy { it.position }
            val editingGradient = state.gradientEditTarget == t
            if (editingGradient) {
                GradientEditorTrack(
                    colorPositions = orderedColors.map { it.position },
                    colorColors = orderedColors.map { it.color.toColor() },
                    opacityPositions = opacityStops.map { it.position },
                    opacityValues = opacityStops.map { it.opacity },
                    brush = Brush.horizontalGradient(*orderedColors.map { it.position.toFloat() to it.color.toColor() }.toTypedArray()),
                    onMoveColor = { fromPosition, position ->
                        val updated = gradient.stops.toMutableList()
                        val at = updated.indexOfFirst { kotlin.math.abs(it.position - fromPosition) < 1e-8 }
                        if (at >= 0) {
                            updated[at] = updated[at].copy(position = position)
                            state.session.setGradient(t, gradient.copy(stops = updated.sortedBy { it.position }))
                            state.changed()
                        }
                    },
                    onMoveOpacity = { fromPosition, opacity, position ->
                        val updated = opacityStops.toMutableList()
                        val at = updated.indexOfFirst { kotlin.math.abs(it.position - fromPosition) < 1e-8 && kotlin.math.abs(it.opacity - opacity) < 1e-8 }
                        if (at >= 0) {
                            val moved = updated[at].copy(position = position)
                            updated[at] = moved
                            if (selectedOpacityStop == opacityStops[at]) selectedOpacityStop = moved
                            state.session.setGradient(t, gradient.copy(opacityStops = updated.sortedBy { it.position }))
                            state.changed()
                        }
                    },
                    onDragStart = { state.session.beginGesture("Move gradient stop") },
                    onDragEnd = { state.session.endGesture(); state.changed() },
                    onSelectColor = { index -> selectedColorStop = index; picking = "gradientStop:$index" },
                    onSelectOpacity = { index -> selectedOpacityStop = opacityStops.getOrNull(index) },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton(tr("Add color", "افزودن رنگ"), {
                        val sorted = gradient.stops.sortedBy { it.position }
                        val gap = sorted.zipWithNext().maxByOrNull { (a, b) -> b.position - a.position }
                        if (gap != null) {
                            val pos = (gap.first.position + gap.second.position) / 2.0
                            val a = gap.first.color; val b = gap.second.color
                            val mixed = Rgba((a.r+b.r)/2, (a.g+b.g)/2, (a.b+b.b)/2, 1.0)
                            state.act { setGradient(t, gradient.copy(stops = (sorted + ir.sina.tgsstudio.editor.GradientColorStop(pos, mixed)).sortedBy { it.position })) }
                        }
                    }, ic = Ic.Add)
                    SmallButton(tr("Add opacity", "افزودن شفافیت"), {
                        val gap = opacityStops.zipWithNext().maxByOrNull { (a, b) -> b.position - a.position }
                        if (gap != null) {
                            val pos = (gap.first.position + gap.second.position) / 2.0
                            val alpha = (gap.first.opacity + gap.second.opacity) / 2.0
                            state.act { setGradient(t, gradient.copy(opacityStops = (opacityStops + GradientOpacityStop(pos, alpha)).sortedBy { it.position })) }
                        }
                    }, ic = Ic.Add)
                    SmallButton(tr("Linear", "خطی"), { state.act { setGradient(t, gradient.copy(radial = false)) } }, primary = !gradient.radial)
                    SmallButton(tr("Radial", "شعاعی"), { state.act { setGradient(t, gradient.copy(radial = true)) } }, primary = gradient.radial)
                }
                orderedColors.getOrNull(selectedColorStop.coerceIn(0, (orderedColors.size - 1).coerceAtLeast(0)))?.let { selected ->
                    Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(tr("Color stop", "توقف رنگ"), color = StudioColors.TextMuted, fontSize = 11.sp)
                        NumberField(selected.position * 100.0, { value ->
                            val oldPosition = selected.position
                            val nextPosition = (value / 100.0).coerceIn(0.0, 1.0)
                            val updated = gradient.stops.map { stop ->
                                if (kotlin.math.abs(stop.position - oldPosition) < 1e-8) stop.copy(position = nextPosition) else stop
                            }.sortedBy { it.position }
                            state.act { setGradient(t, gradient.copy(stops = updated)) }
                        }, Modifier.weight(1f), decimals = 1, suffix = "%")
                        if (orderedColors.size > 2) IconBtn(Ic.Trash, {
                            val position = selected.position
                            val updated = gradient.stops.filterNot { kotlin.math.abs(it.position - position) < 1e-8 }
                            state.act { setGradient(t, gradient.copy(stops = updated)) }
                            selectedColorStop = (selectedColorStop - 1).coerceAtLeast(0)
                        }, size = 32.dp, iconSize = 16.dp)
                    }
                }
                if (opacityStops.isNotEmpty()) {
                    val selected = selectedOpacityStop?.let { chosen -> opacityStops.firstOrNull { it == chosen } } ?: opacityStops.first()
                    val index = opacityStops.indexOf(selected).coerceAtLeast(0)
                    Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(tr("Opacity", "شفافیت"), color = StudioColors.TextMuted, fontSize = 11.sp)
                        NumberField(selected.opacity * 100.0, { value ->
                            val updated = opacityStops.toMutableList()
                            val changedStop = selected.copy(opacity = (value / 100.0).coerceIn(0.0, 1.0))
                            updated[index] = changedStop
                            selectedOpacityStop = changedStop
                            state.act { setGradient(t, gradient.copy(opacityStops = updated)) }
                        }, Modifier.weight(1f), decimals = 0, suffix = "%")
                        if (opacityStops.size > 2) IconBtn(Ic.Trash, {
                            val updated = opacityStops.toMutableList().also { it.removeAt(index) }
                            state.act { setGradient(t, gradient.copy(opacityStops = updated)) }
                            selectedOpacityStop = updated.getOrNull((index - 1).coerceAtLeast(0))
                        }, size = 32.dp, iconSize = 16.dp)
                    }
                }
            }
        }
        state.session.strokeWidth(t)?.let { width ->
            Labeled(tr("Stroke width", "ضخامت خط")) {
                StepperField(width, { state.act { setStrokeWidth(t, it) } }, Modifier.fillMaxWidth(), decimals = 1, step = 0.5, min = 0.0, max = 60.0)
            }
            val cap = state.session.strokeCap(t)
            Labeled(tr("Cap", "انتهای خط")) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    IconBtn(Ic.CapButt, { state.act { setStrokeCap(t, 1) } }, active = cap == 1, size = 38.dp, modifier = Modifier.semantics { contentDescription = "Butt cap" })
                    IconBtn(Ic.CapRound, { state.act { setStrokeCap(t, 2) } }, active = cap == 2, size = 38.dp, modifier = Modifier.semantics { contentDescription = "Round cap" })
                    IconBtn(Ic.CapSquare, { state.act { setStrokeCap(t, 3) } }, active = cap == 3, size = 38.dp, modifier = Modifier.semantics { contentDescription = "Square cap" })
                }
            }
            val join = state.session.strokeJoin(t)
            Labeled(tr("Join", "اتصال گوشه")) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    IconBtn(Ic.JoinMiter, { state.act { setStrokeJoin(t, 1) } }, active = join == 1, size = 38.dp, modifier = Modifier.semantics { contentDescription = "Miter join" })
                    IconBtn(Ic.JoinRound, { state.act { setStrokeJoin(t, 2) } }, active = join == 2, size = 38.dp, modifier = Modifier.semantics { contentDescription = "Round join" })
                    IconBtn(Ic.JoinBevel, { state.act { setStrokeJoin(t, 3) } }, active = join == 3, size = 38.dp, modifier = Modifier.semantics { contentDescription = "Bevel join" })
                }
            }
            val alignment = state.session.strokeAlignment(t)
            Labeled(tr("Stroke alignment", "تراز خط")) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    IconBtn(Ic.AlignCenter, { state.act { setStrokeAlignment(t, 0) } }, active = alignment == 0, size = 38.dp, modifier = Modifier.semantics { contentDescription = "Center stroke" })
                    IconBtn(Ic.AlignInside, { state.act { setStrokeAlignment(t, 1) } }, active = alignment == 1, size = 38.dp, modifier = Modifier.semantics { contentDescription = "Inside stroke" })
                    IconBtn(Ic.AlignOutside, { state.act { setStrokeAlignment(t, 2) } }, active = alignment == 2, size = 38.dp, modifier = Modifier.semantics { contentDescription = "Outside stroke" })
                }
            }
            Labeled(tr("Miter limit", "حد اتصال"),) {
                StepperField(state.session.strokeMiterLimit(t), { state.act { setStrokeMiterLimit(t, it) } }, Modifier.fillMaxWidth(), decimals = 1, step = 0.5, min = 1.0, max = 100.0)
            }
            val dash = state.session.strokeDashPattern(t)
            val dashOn = dash.getOrNull(0) ?: 0.0
            val dashOff = dash.getOrNull(1) ?: 0.0
            Row(Modifier.fillMaxWidth().padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                NumberField(dashOn, { value -> state.act { setStrokeDashPattern(t, value, dashOff, strokeDashOffset(t)) } }, Modifier.weight(1f), decimals = 1, label = tr("Dash", "خط"))
                NumberField(dashOff, { value -> state.act { setStrokeDashPattern(t, dashOn, value, strokeDashOffset(t)) } }, Modifier.weight(1f), decimals = 1, label = tr("Gap", "فاصله"))
                NumberField(state.session.strokeDashOffset(t), { value -> state.act { setStrokeDashPattern(t, dashOn, dashOff, value) } }, Modifier.weight(1f), decimals = 1, label = tr("Offset", "آفست"))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Ic.DashLine, { state.act { setStrokeDashPattern(t, 12.0, 8.0, 0.0) } }, active = dashOn > 0.0 && dashOff > 0.0, size = 38.dp, modifier = Modifier.semantics { contentDescription = "Dashed stroke" })
                IconBtn(Ic.SolidLine, { state.act { setStrokeDashPattern(t, 0.0, 0.0, 0.0) } }, active = dashOn <= 0.0 || dashOff <= 0.0, size = 38.dp, modifier = Modifier.semantics { contentDescription = "Solid stroke" })
            }
        }
    }
    picking?.let { which ->
        val orderedStops = gradient?.stops?.sortedBy { it.position }.orEmpty()
        val selectedStopIndex = which.substringAfter("gradientStop:", "").toIntOrNull() ?: -1
        val initial = when (which) {
            "fill" -> fill
            "stroke" -> stroke
            "gradientStart" -> gradient?.startColor
            "gradientEnd" -> gradient?.endColor
            else -> orderedStops.getOrNull(selectedStopIndex)?.color
        } ?: Rgba(0.12, 0.48, 1.0, 1.0)

        fun applyPickedColor(color: Rgba) {
            when (which) {
                "fill" -> state.session.setFillColor(t, color)
                "stroke" -> state.session.setStrokeColor(t, color)
                "gradientStart" -> gradient?.let { g -> state.session.setGradient(t, g.copy(stops = g.stops.mapIndexed { i, stop -> if (i == 0) stop.copy(color = color) else stop })) }
                "gradientEnd" -> gradient?.let { g -> state.session.setGradient(t, g.copy(stops = g.stops.mapIndexed { i, stop -> if (i == g.stops.lastIndex) stop.copy(color = color) else stop })) }
                else -> if (selectedStopIndex in orderedStops.indices) {
                    val selected = orderedStops[selectedStopIndex]
                    gradient?.let { g ->
                        state.session.setGradient(t, g.copy(stops = g.stops.map { stop ->
                            if (kotlin.math.abs(stop.position - selected.position) < 1e-8) stop.copy(color = color) else stop
                        }))
                    }
                }
            }
        }

        ColorPickerDialog(
            initial,
            onPick = { color -> pendingColor = color },
            onDone = {
                pendingColor?.let(::applyPickedColor)
                pendingColor = null
                picking = null
                state.changed()
            },
            onEyedropper = {
                state.eyedropperCallback = { sampled ->
                    applyPickedColor(sampled)
                    pendingColor = null
                    state.changed()
                }
                state.eyedropperActive = true
                picking = null
            },
            onCancel = {
                pendingColor = null
                picking = null
            },
        )
    }
}

@Composable
private fun GradientEditorTrack(
    colorPositions: List<Double>,
    colorColors: List<Color>,
    opacityPositions: List<Double>,
    opacityValues: List<Double>,
    brush: Brush,
    onMoveColor: (Double, Double) -> Unit,
    onMoveOpacity: (Double, Double, Double) -> Unit,
    onDragStart: () -> Unit,
    onDragEnd: () -> Unit,
    onSelectColor: (Int) -> Unit,
    onSelectOpacity: (Int) -> Unit,
) {
    val density = LocalDensity.current
    val moveColorLatest by rememberUpdatedState(onMoveColor)
    val moveOpacityLatest by rememberUpdatedState(onMoveOpacity)
    val startLatest by rememberUpdatedState(onDragStart)
    val endLatest by rememberUpdatedState(onDragEnd)
    val selectColorLatest by rememberUpdatedState(onSelectColor)
    val selectOpacityLatest by rememberUpdatedState(onSelectOpacity)
    BoxWithConstraints(Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 9.dp)) {
        val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        Box(Modifier.fillMaxWidth().height(16.dp).align(Alignment.TopCenter).clip(RoundedCornerShape(5.dp)).background(brush))
        colorPositions.forEachIndexed { index, position ->
            val color = colorColors.getOrElse(index) { Color.White }
            Box(
                Modifier.offset(x = maxWidth * position.coerceIn(0.0, 1.0).toFloat() - 8.dp, y = 18.dp)
                    .size(16.dp).clip(CircleShape).background(color).border(2.dp, StudioColors.TextPrimary, CircleShape)
                    .pointerInput(index, widthPx) {
                        var currentPosition = position
                        detectDragGestures(onDragStart = { startLatest() }, onDragEnd = endLatest, onDragCancel = endLatest) { change, dragAmount ->
                            change.consume()
                            val nextPosition = (currentPosition + dragAmount.x / widthPx).coerceIn(0.0, 1.0)
                            moveColorLatest(currentPosition, nextPosition)
                            currentPosition = nextPosition
                        }
                    }.clickable { selectColorLatest(index) },
            )
        }
        opacityPositions.forEachIndexed { index, position ->
            val alpha = opacityValues.getOrElse(index) { 1.0 }.toFloat().coerceIn(0f, 1f)
            Box(
                Modifier.offset(x = maxWidth * position.coerceIn(0.0, 1.0).toFloat() - 6.dp, y = 40.dp)
                    .size(12.dp).clip(RoundedCornerShape(3.dp)).background(Color.Black.copy(alpha = alpha))
                    .border(1.5.dp, StudioColors.Accent, RoundedCornerShape(3.dp))
                    .pointerInput(index, widthPx) {
                        var currentPosition = position
                        detectDragGestures(onDragStart = { startLatest() }, onDragEnd = endLatest, onDragCancel = endLatest) { change, dragAmount ->
                            change.consume()
                            val nextPosition = (currentPosition + dragAmount.x / widthPx).coerceIn(0.0, 1.0)
                            moveOpacityLatest(currentPosition, alpha.toDouble(), nextPosition)
                            currentPosition = nextPosition
                        }
                    }.clickable { selectOpacityLatest(index) },
            )
        }
    }
}

@Composable
private fun ShapeSection(state: EditorState, t: Target?) {
    val entries = t?.let { target ->
        state.session.animatedProps(target).filter {
            it.depth <= 3 && it.key in SHAPE_KEYS && it.kind != PropKind.COLOR && it.kind != PropKind.PATH
        }
    } ?: emptyList()
    val rectangleRadii = t?.let { state.session.rectangleCornerRadii(it) }
    val hasPolygonCorners = t?.let { state.session.supportsPolygonRoundness(it) } == true || entries.any { it.key in setOf("points", "outer", "inner") }
    if (entries.isEmpty() && rectangleRadii == null && !hasPolygonCorners) return

    Section(tr("Shape", "شکل")) {
        if (t != null && rectangleRadii != null) {
            var linked by rememberSaveable(t) { mutableStateOf(true) }
            val labels = listOf("TL", "TR", "BL", "BR")
            val order = listOf(0, 1, 3, 2)
            Box(Modifier.fillMaxWidth().height(100.dp)) {
                Column(Modifier.fillMaxWidth().align(Alignment.Center), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    listOf(0, 1).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            repeat(2) { col ->
                                val displayIndex = row * 2 + col
                                val cornerIndex = order[displayIndex]
                                NumberField(
                                    rectangleRadii[cornerIndex],
                                    { value ->
                                        val next = rectangleRadii.copyOf()
                                        if (linked) next.indices.forEach { next[it] = value.coerceIn(0.0, 120.0) }
                                        else next[cornerIndex] = value.coerceIn(0.0, 120.0)
                                        state.act { setRectangleCornerRadii(t, next) }
                                    },
                                    Modifier.weight(1f).height(40.dp),
                                    decimals = 0,
                                    label = labels[displayIndex],
                                    suffix = "px",
                                )
                            }
                        }
                    }
                }
                Box(
                    Modifier.align(Alignment.Center).size(34.dp).clip(CircleShape)
                        .background(StudioColors.Panel).padding(1.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    IconBtn(
                        if (linked) Ic.Lock else Ic.Unlock,
                        { linked = !linked },
                        active = linked,
                        size = 32.dp,
                        iconSize = 17.dp,
                        modifier = Modifier.semantics {
                            contentDescription = if (linked) "Unlock corners" else "Link all corners"
                        },
                    )
                }
            }
            Text(
                tr("Four independent corner radii", "شعاع مستقل برای هر گوشه"),
                color = StudioColors.TextMuted, fontSize = 10.sp,
            )
        }

        if (t != null && rectangleRadii == null && hasPolygonCorners) {
            val radius = state.session.shapeRoundness(t).toFloat().coerceIn(0f, 120f)
            var gestureOpen by remember(t) { mutableStateOf(false) }
            Labeled(tr("Round all vertices", "گردکردن همه رأس‌ها")) {
                Slider(
                    value = radius,
                    onValueChange = { value ->
                        if (!gestureOpen) {
                            state.session.beginGesture("Polygon corner roundness")
                            gestureOpen = true
                        }
                        state.act { setShapeRoundness(t, value.toDouble()) }
                    },
                    onValueChangeFinished = {
                        if (gestureOpen) state.session.endGesture()
                        gestureOpen = false
                        state.changed()
                    },
                    valueRange = 0f..120f,
                )
                Text("${radius.toInt()} px", color = StudioColors.TextMuted, fontSize = 11.sp)
            }
        }

        if (t != null) {
            for (entry in entries.filterNot { rectangleRadii != null && it.key == "roundness" }) {
                val vals = state.session.valueAt(entry) ?: continue
                Labeled("${propLabel(entry.key)}  ·  ${entry.owner}") {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        vals.forEachIndexed { i, d ->
                            if (i < 2 || entry.kind == PropKind.NUMBER) NumberField(d, { nv ->
                                val copy = vals.copyOf(); copy[i] = nv
                                state.act {
                                    edit("Shape property") {
                                        PropWrite.setValues(entry.prop, Spaces.localFrame(index, t.layer.scope, frame), copy)
                                    }
                                }
                            }, Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}
private val SHAPE_KEYS = setOf("size", "roundness", "points", "outer", "inner")

@Composable
private fun PathSection(state: EditorState, t: Target) {
    val ref = state.session.pathShape(); val conv = state.session.convertibleShape()
    if (ref == null && conv == null) return
    Section(tr("Path", "مسیر"), defaultOpen = false) {
        if (ref != null) {
            val b = state.session.pathBezier(ref)
            Text(tr("${b?.count ?: 0} points · ${if (b?.closed == true) "closed" else "open"}", "${b?.count ?: 0} نقطه · ${if (b?.closed == true) "بسته" else "باز"}"), color = StudioColors.TextMuted, fontSize = 13.sp)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallButton(tr("Edit nodes", "ویرایش نقاط"), { state.tool = Tool.NODE; state.changed() }, primary = true, ic = Ic.Node)
                SmallButton(if (b?.closed == true) tr("Open", "باز کردن") else tr("Close", "بستن"), { if (b != null) { state.act { edit("Open/close path") { writePath(ref, PathOps.setClosed(b, !b.closed)) } } } })
            }
            SmallButton(
                tr("Reverse direction", "معکوس‌کردن جهت مسیر"),
                {
                    val changed = state.act { structuralPathEdit(ref, "Reverse path direction") { PathOps.reverse(it) } }
                    if (changed) state.nodeIndex = -1
                },
                modifier = Modifier.padding(top = 6.dp),
                enabled = (b?.count ?: 0) >= 2,
                ic = Ic.Path,
            )
            val n = state.nodeIndex
            if (b != null && n in 0 until b.count) {
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton(tr("Smooth", "نرم"), { state.act { edit("Smooth node") { writePath(ref, PathOps.toSmooth(b, n)) } } })
                    SmallButton(tr("Corner", "گوشه"), { state.act { edit("Corner node") { writePath(ref, PathOps.toCorner(b, n)) } } })
                    SmallButton(tr("Delete point", "حذف نقطه"), { if (state.act { structuralPathEdit(ref, "Delete node") { PathOps.delete(it, n) } }) state.nodeIndex = -1 else state.message = if (state.isFa) "مسیر حداقل دو نقطه لازم دارد." else "A path needs at least two points." })
                }
            }
        } else if (conv != null) {
            Text(tr("Convert this shape to a path to edit its points. Animation of its size is baked at the current frame.", "برای ویرایش نقاط، شکل را به مسیر تبدیل کنید. انیمیشنِ اندازهٔ آن در فریم فعلی ثابت می‌شود."), color = StudioColors.TextMuted, fontSize = 13.sp)
            SmallButton(tr("Convert to path", "تبدیل به مسیر"), { state.act { convertToPath() }; state.tool = Tool.NODE }, primary = true, modifier = Modifier.padding(top = 8.dp), ic = Ic.Path)
        }
    }
}

@Composable
private fun AnimationSection(state: EditorState, t: Target) {
    val entries = state.session.animatedProps(t).filter { it.depth <= 3 }
    if (entries.isEmpty()) return
    Section(tr("Animation", "انیمیشن"), defaultOpen = false) {
        for (e in entries) {
            val times = KeyframeOps.times(e.prop)
            val hasHere = times.any { kotlin.math.abs(it - Spaces.localFrame(state.session.index, t.layer.scope, state.frame)) < 0.5 }
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${propLabel(e.key)}  (${times.size})", color = StudioColors.TextPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f))
                IconBtn(Ic.Key, {
                    state.act {
                        val lf = Spaces.localFrame(index, t.layer.scope, frame)
                        if (hasHere) removeKeyframe(e, times.indexOfFirst { kotlin.math.abs(it - lf) < 0.5 }) else addKeyframe(e, t.layer.scope)
                    }
                }, size = 38.dp, iconSize = 18.dp, active = hasHere)
            }
        }
    }
}

@Composable
private fun TrimSection(state: EditorState, t: Target) {
    val session = state.session
    if (!session.canTrim(t)) return
    var duration by rememberSaveable { mutableStateOf(45.0) }
    val has = session.hasTrim(t)
    Section(tr("Trim Paths", "برش مسیر"), defaultOpen = has) {
        if (!has) {
            Text(tr("Draws or erases a path gradually. Start, End and Offset can all be keyframed.", "مسیر را به‌تدریج می‌کشد یا پاک می‌کند. شروع، پایان و جابه‌جایی هر سه کیفریم‌پذیرند."), color = StudioColors.TextMuted, fontSize = 13.sp)
            SmallButton(tr("Add Trim Paths", "افزودن برش مسیر"), { state.act { addTrim(t) } }, primary = true, modifier = Modifier.padding(top = 8.dp), ic = Ic.Path)
            return@Section
        }
        val lf = Spaces.localFrame(session.index, t.layer.scope, state.frame)
        for (e in session.animatedProps(t).filter { it.key == "start" || it.key == "end" || it.key == "offset" }) {
            val v = session.valueAt(e)?.firstOrNull() ?: 0.0
            val here = KeyframeOps.times(e.prop).indexOfFirst { kotlin.math.abs(it - lf) < 0.5 }
            Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(when (e.key) { "start" -> tr("Trim start %", "شروع برش ٪"); "end" -> tr("Trim end %", "پایان برش ٪"); else -> tr("Trim offset °", "جابه‌جایی برش °") }, color = StudioColors.TextMuted, fontSize = 12.sp, modifier = Modifier.weight(0.9f))
                NumberField(v, { nv -> state.act { edit("Trim") { PropWrite.setValues(e.prop, lf, doubleArrayOf(nv)) } } }, Modifier.weight(1f), suffix = if (e.key == "offset") "°" else "%")
                IconBtn(Ic.Key, { state.act { if (here >= 0) removeKeyframe(e, here) else addKeyframe(e, t.layer.scope) } }, size = 38.dp, iconSize = 18.dp, active = here >= 0)
            }
        }
        Labeled(tr("Duration", "مدت")) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(duration, { duration = it.coerceAtLeast(2.0) }, Modifier.weight(1f), decimals = 0, suffix = tr("frames", "فریم"))
                Text("= ${fmt(duration / session.doc.frameRate, 2)} ${tr("s", "ثانیه")}", color = StudioColors.TextMuted, fontSize = 12.sp)
            }
        }
        Text(tr("Plays from the playhead (frame ${state.frame.toInt()}):", "از جای پخش‌کننده (فریم ${state.frame.toInt()}) اجرا می‌شود:"), color = StudioColors.TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallButton(tr("Draw on", "کشیده شدن"), { state.act { animateTrim(t, TrimAnim.DRAW_ON, state.frame, duration) }; state.seek(state.frame); state.playing = true }, primary = true)
            SmallButton(tr("Draw off", "جمع شدن"), { state.act { animateTrim(t, TrimAnim.DRAW_OFF, state.frame, duration) }; state.seek(state.frame); state.playing = true })
        }
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallButton(tr("Erase from start", "پاک شدن از ابتدا"), { state.act { animateTrim(t, TrimAnim.ERASE_FROM_START, state.frame, duration) }; state.seek(state.frame); state.playing = true })
            SmallButton(tr("Remove", "حذف برش"), { state.act { removeTrim(t) } })
        }
    }
}

@Composable
private fun EffectsSection(state: EditorState, t: Target) {
    val nulls = state.session.effectNullsOf(t.layer)
    Section(tr("Effects", "افکت‌ها"), defaultOpen = nulls.isNotEmpty()) {
        for (n in nulls) {
            val title = state.session.doc.layers.getOrNull(n.index)?.name.orEmpty().removePrefix(ir.sina.tgsstudio.editor.EffectEngine.FX_PREFIX)
            val label = ir.sina.tgsstudio.editor.EffectKind.entries.firstOrNull { it.title == title }?.let { kindLabel(it) } ?: title
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(Ic.Effects, StudioColors.Accent, 18.dp)
                Text(label, color = StudioColors.TextPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
                IconBtn(Ic.Trash, { state.act { removeEffectNull(n) } }, size = 38.dp, iconSize = 18.dp, tint = StudioColors.Danger)
            }
        }
        SmallButton(tr("Add effect…", "افزودن افکت…"), { state.updatePanel(PanelTab.EFFECTS) }, primary = true, modifier = Modifier.padding(top = 6.dp), ic = Ic.Effects)
    }
}

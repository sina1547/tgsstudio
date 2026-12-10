package ir.sina.tgsstudio.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.sina.tgsstudio.data.PresetStore
import ir.sina.tgsstudio.editor.EffectEngine
import ir.sina.tgsstudio.editor.EffectKind
import ir.sina.tgsstudio.editor.EffectNote
import ir.sina.tgsstudio.editor.EffectParams
import ir.sina.tgsstudio.editor.EffectPreset
import ir.sina.tgsstudio.editor.MotionPathPlacement
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.roundToInt
import ir.sina.tgsstudio.editor.EffectResult
import ir.sina.tgsstudio.editor.Targets
import ir.sina.tgsstudio.editor.RasterExtrudeMode
import ir.sina.tgsstudio.renderer.Rgba

@Composable
fun kindLabel(k: EffectKind): String = when (k) {
    EffectKind.FADE_IN -> tr("Fade In", "ظاهر شدن تدریجی")
    EffectKind.FADE_OUT -> tr("Fade Out", "محو شدن")
    EffectKind.ZOOM_IN -> tr("Zoom In", "بزرگ‌نمایی ورودی")
    EffectKind.ZOOM_OUT -> tr("Zoom Out", "کوچک شدن")
    EffectKind.SHAKE -> tr("Shake", "لرزش")
    EffectKind.BOUNCE -> tr("Bounce", "جهش")
    EffectKind.PULSE -> tr("Pulse", "ضربان")
    EffectKind.ROTATE -> tr("Rotation", "چرخش")
    EffectKind.SCALE -> tr("Scale", "تغییر اندازه")
    EffectKind.SLIDE_IN -> tr("Slide In", "ورود با لغزش")
    EffectKind.SLIDE_OUT -> tr("Slide Out", "خروج با لغزش")
    EffectKind.OPACITY -> tr("Opacity", "تغییر شفافیت")
    EffectKind.FLOAT -> tr("Float (loop)", "شناور (حلقه)")
    EffectKind.WIGGLE -> tr("Wiggle", "لرزش نرم")
    EffectKind.SWING -> tr("Swing", "تاب‌خوردن")
    EffectKind.BREATHE -> tr("Breathe", "تنفس")
    EffectKind.JELLY -> tr("Jelly", "ژله‌ای")
    EffectKind.HEARTBEAT -> tr("Heartbeat", "ضربان قلب")
    EffectKind.WOBBLE -> tr("Wobble", "تلوتلو")
    EffectKind.TADA -> tr("Tada", "تادا")
    EffectKind.HOP -> tr("Hop", "پرش")
    EffectKind.ORBIT -> tr("Orbit", "مدار")
    EffectKind.FLIP -> tr("Flip", "وارونه")
    EffectKind.ZOOM_POP -> tr("Zoom Pop", "بزرگ‌نمایی جهشی")
    EffectKind.MOVE_ALONG_PATH -> tr("Move Along Path", "حرکت روی مسیر")
    EffectKind.DRAW_ON -> tr("Draw On", "رسم تدریجی")
    EffectKind.SHAPE_DRAW -> tr("Shape Draw", "رسم شکل")
    EffectKind.DRAW_OFF -> tr("Draw Off", "جمع شدن مسیر")
    EffectKind.GLOW -> tr("Glow", "درخشش")
    EffectKind.FAKE_3D -> tr("Fake 3D · Hybrid", "سه‌بعدی کاذب · ترکیبی")
    EffectKind.RASTER_EXTRUDE -> tr("Raster Extrude", "اکسترود رستری")
    EffectKind.BLUR -> tr("Blur", "محو‌کردن (بلور)")
}


@Composable
private fun Fake3DValueControl(label: String, value: Double, range: ClosedFloatingPointRange<Float>, suffix: String = "", modifier: Modifier = Modifier, onValue: (Double) -> Unit) {
    Column(modifier.padding(vertical = 0.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = StudioColors.TextMuted, fontSize = 10.sp, maxLines = 1, modifier = Modifier.weight(1f))
            NumberField(value, { onValue(it.coerceIn(range.start.toDouble(), range.endInclusive.toDouble())) }, decimals = 0)
        }
        GestureSlider(value.toFloat().coerceIn(range.start, range.endInclusive), range, {}, { onValue(it.toDouble()) }, {}, Modifier.height(26.dp))
    }
}

@Composable
private fun Fake3DSection(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(StudioColors.PanelRaised).padding(horizontal = 8.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(title, color = StudioColors.Accent, fontSize = 11.sp)
        content()
    }
}

@Composable
private fun InteriorColorChip(label: String, color: Rgba, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(modifier.clip(RoundedCornerShape(8.dp)).background(StudioColors.PanelHigh).clickable(onClick = onClick).padding(horizontal = 7.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(21.dp).clip(RoundedCornerShape(5.dp)).background(color.toColor()))
        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            Text(label, color = StudioColors.TextPrimary, fontSize = 11.sp)
            Text("#%02X%02X%02X".format((color.r * 255).toInt(), (color.g * 255).toInt(), (color.b * 255).toInt()), color = StudioColors.TextMuted, fontSize = 9.sp)
        }
    }
}

private data class EffectCategoryUi(val id: String, val en: String, val fa: String, val kinds: List<EffectKind>)

private fun effectCategories() = listOf(
    EffectCategoryUi("draw", "Drawing & Edge", "طراحی و لبه", listOf(EffectKind.SHAPE_DRAW, EffectKind.DRAW_ON, EffectKind.DRAW_OFF)),
    EffectCategoryUi("color", "Color & Light", "رنگ و نور", listOf(EffectKind.GLOW)),
    EffectCategoryUi("depth", "3D & Depth", "سه‌بعدی و عمق", listOf(EffectKind.RASTER_EXTRUDE, EffectKind.FAKE_3D)),
    EffectCategoryUi("warp", "Distortion / Warp", "اعوجاج و تغییر شکل", listOf(EffectKind.SHAKE, EffectKind.BOUNCE)),
    EffectCategoryUi("blur", "Blur", "محو و بلور", listOf(EffectKind.BLUR)),
    EffectCategoryUi("move", "Move / Transform", "حرکت و تبدیل", listOf(EffectKind.ZOOM_IN, EffectKind.ZOOM_OUT, EffectKind.SCALE, EffectKind.ROTATE, EffectKind.SLIDE_IN, EffectKind.SLIDE_OUT, EffectKind.MOVE_ALONG_PATH)),
    EffectCategoryUi("opacity", "Opacity / Visibility", "شفافیت و نمایش", listOf(EffectKind.FADE_IN, EffectKind.FADE_OUT, EffectKind.OPACITY)),
    EffectCategoryUi("repeat", "Procedural / Repeat", "رویه‌ای و تکرار", listOf(EffectKind.PULSE, EffectKind.FLOAT, EffectKind.BREATHE)),
    EffectCategoryUi("organic", "Organic Motion", "حرکت طبیعی", listOf(EffectKind.WIGGLE, EffectKind.SWING, EffectKind.JELLY, EffectKind.WOBBLE, EffectKind.HOP, EffectKind.ORBIT)),
    EffectCategoryUi("dynamic", "Dynamic / Impact", "حرکت ضربه‌ای", listOf(EffectKind.HEARTBEAT, EffectKind.TADA, EffectKind.FLIP, EffectKind.ZOOM_POP)),
)

@Composable
private fun effectCategoryLabel(c: EffectCategoryUi) = tr(c.en, c.fa)

private fun noteText(state: EditorState, r: EffectResult): String? {
    val fa = state.isFa
    val parts = r.notes.mapNotNull { n ->
        when (n) {
            EffectNote.BLUR_UNSUPPORTED -> if (fa) "بلور در استیکر تلگرام مجاز نیست (افکت لایه در TGS ممنوع است)." else "Blur isn't allowed in Telegram stickers (TGS forbids layer effects)."
            EffectNote.SHORTENED_TO_TIMELINE -> if (fa) "مدت افکت کوتاه شد تا در خط زمان جا شود." else "The effect was shortened to fit the timeline."
            EffectNote.NOT_ENOUGH_TIME -> if (fa) "در خط زمان جایی برای این افکت نمانده است." else "There isn't enough room on the timeline for this effect."
            EffectNote.NO_STROKE -> if (fa) "این شکل خط دور ندارد؛ برش مسیر روی خط دور دیده می‌شود." else "This shape has no stroke; Trim Paths is most visible on strokes."
            EffectNote.NOT_A_SHAPE_LAYER -> if (fa) "این افکت فقط روی لایهٔ شکل کار می‌کند." else "This effect only works on shape layers."
            EffectNote.GLOW_ADDS_LAYERS -> if (fa) "درخشش با دو لایهٔ اضافه ساخته شد (حجم فایل کمی بیشتر می‌شود)." else "Glow was built with two extra layers (the file gets a little bigger)."
            EffectNote.FAKE_3D_ADDS_LAYERS -> if (fa) "اکستروژن سه‌بعدی با لایه‌های عمق، سایه، لبه و سطح داخلی ساخته شد؛ حجم فایل ممکن است بیشتر شود." else "The 3D extrusion uses editable depth, shadow, bevel and inset-face layers; file size may increase."
            EffectNote.FAKE_3D_INTERIOR_SHAPE_ONLY -> if (fa) "گرادیان Interior فقط روی لایه‌های Shape اعمال می‌شود؛ بقیه بخش‌های Fake 3D همچنان فعال‌اند." else "The Interior gradient is supported on Shape layers; the remaining Fake 3D geometry is still applied."
            EffectNote.NO_PATH_SELECTED -> if (fa) "مسیر حرکت انتخاب نشده است؛ مسیر بزیه و لایه آبجکت را هم‌زمان انتخاب کنید." else "No motion path selected. Select a Bézier path and the object layer together."
            EffectNote.NO_TARGET -> if (fa) "اول یک لایه را انتخاب کنید." else "Select a layer first."
        }
    }
    return parts.joinToString(" ").ifEmpty { null }
}

private fun effectStartFrame(state: EditorState, kind: EffectKind, params: EffectParams): Double {
    if (kind != EffectKind.RASTER_EXTRUDE) return params.startFrame
    return state.session.selection.mapNotNull { target ->
        state.session.index.layerRaw(target.layer)?.double("ip")
    }.minOrNull() ?: params.startFrame
}

private fun startPreview(state: EditorState, kind: EffectKind, p: EffectParams) {
    discardPreview(state)
    val sel = state.session.selection.toList()
    if (sel.isEmpty()) { state.message = if (state.isFa) "اول یک لایه را انتخاب کنید." else "Select a layer first."; return }
    state.fxSelectionBefore = sel
    state.session.beginGesture("Effect")            // everything the effect does stays undoable as one step until it is kept
    val r = state.session.applyEffect(kind, p)
    if (r.applied == 0) { state.session.cancelGesture(); state.session.select(sel); state.message = noteText(state, r); state.changed(); return }
    state.fxPreviewing = true
    state.message = noteText(state, r)
    state.seek(effectStartFrame(state, kind, p)); state.loop = true; state.playing = true
    state.changed()
}

/** Rebuild the uncommitted preview from the original selection whenever a control changes. */
private fun startEditPreview(state: EditorState, effectRef: ir.sina.tgsstudio.document.LayerRef, sourceRef: ir.sina.tgsstudio.document.LayerRef, kind: EffectKind, p: EffectParams) {
    discardPreview(state)
    val sourceId = state.session.index.layerRaw(sourceRef)?.int("ind") ?: return
    val rollbackSelection = listOf(ir.sina.tgsstudio.editor.LayerTarget(sourceRef))
    state.fxSelectionBefore = rollbackSelection
    state.session.beginGesture("Edit effect")
    if (!state.session.removeEffectNull(effectRef)) {
        state.session.cancelGesture()
        state.message = if (state.isFa) "ویرایش این افکت ممکن نیست." else "This effect could not be opened for editing."
        state.changed()
        return
    }
    val liveSource = EffectEngine.layerRefById(state.session.index, sourceRef.scope, sourceId)
    if (liveSource == null) {
        state.session.cancelGesture()
        state.message = if (state.isFa) "لایه منبع افکت پیدا نشد." else "The effect source layer could not be resolved."
        state.changed()
        return
    }
    state.session.select(listOf(ir.sina.tgsstudio.editor.LayerTarget(liveSource)))
    val result = state.session.applyEffect(kind, p)
    if (result.applied == 0) {
        state.session.cancelGesture()
        state.session.select(rollbackSelection)
        state.message = noteText(state, result)
        state.changed()
        return
    }
    state.fxPreviewing = true
    state.seek(effectStartFrame(state, kind, p)); state.loop = true; state.playing = true
    state.changed()
}

private fun refreshPreview(state: EditorState, kind: EffectKind, p: EffectParams, editingRef: ir.sina.tgsstudio.document.LayerRef? = null) {
    if (!state.fxPreviewing) return
    val originalSelection = state.fxSelectionBefore
    val sourceId = editingRef?.let { ref -> EffectEngine.effectSourceOf(state.session.index, ref)?.let { source -> state.session.index.layerRaw(source)?.int("ind") } }
    val sourceScope = editingRef?.scope
    state.session.cancelGesture()
    state.session.select(originalSelection)
    state.session.beginGesture(if (editingRef != null) "Edit effect" else "Effect")
    if (editingRef != null && !state.session.removeEffectNull(editingRef)) {
        state.session.cancelGesture()
        state.session.select(originalSelection)
        state.fxPreviewing = false
        state.message = if (state.isFa) "ویرایش افکت ناموفق بود." else "Could not update this effect."
        state.changed()
        return
    }
    val targetSelection = if (editingRef != null && sourceId != null && sourceScope != null) {
        EffectEngine.layerRefById(state.session.index, sourceScope, sourceId)?.let { listOf(ir.sina.tgsstudio.editor.LayerTarget(it)) }
    } else null
    if (editingRef != null && targetSelection == null) {
        state.session.cancelGesture()
        state.session.select(originalSelection)
        state.fxPreviewing = false
        state.message = if (state.isFa) "لایه منبع افکت پیدا نشد." else "The effect source layer could not be resolved."
        state.changed()
        return
    }
    state.session.select(targetSelection ?: originalSelection)
    val result = state.session.applyEffect(kind, p)
    if (result.applied == 0) {
        state.session.cancelGesture()
        state.session.select(originalSelection)
        state.fxPreviewing = false
        state.playing = false
        state.message = noteText(state, result)
        state.changed()
        return
    }
    state.message = noteText(state, result)
    state.seek(effectStartFrame(state, kind, p))
    state.loop = true
    state.playing = true
    state.changed()
}

private fun keepPreview(state: EditorState) { state.session.endGesture(); state.fxPreviewing = false; state.playing = false; state.changed() }

private fun discardPreview(state: EditorState) {
    if (!state.fxPreviewing) return
    state.session.cancelGesture(); state.session.select(state.fxSelectionBefore)
    state.fxPreviewing = false; state.playing = false; state.changed()
}

@Composable
private fun Chip(text: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        text, color = if (!enabled) StudioColors.TextMuted else if (selected) androidx.compose.ui.graphics.Color.White else StudioColors.TextPrimary, fontSize = 13.sp, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (selected) StudioColors.Accent else StudioColors.PanelHigh).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp),
    )
}

@Composable
private fun EffectMotionPreview(effect: EffectKind, rasterMode: RasterExtrudeMode = RasterExtrudeMode.STANDARD) {
    val transition = rememberInfiniteTransition(label = "effect-" + effect.id)
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(950, easing = FastOutSlowInEasing), repeatMode = RepeatMode.Reverse),
        label = "effect-preview-phase",
    )
    Canvas(Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(8.dp)).background(StudioColors.PanelHigh)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val wave = sin(phase * 6.28318f)
        var scale = 1f
        var scaleX = 1f
        var scaleY = 1f
        var alpha = 1f
        var dx = 0f
        var dy = 0f
        var extrusionX = 1.8f
        var extrusionY = 1.5f
        var angle = 0f
        when (effect) {
            EffectKind.FADE_IN -> alpha = phase
            EffectKind.FADE_OUT -> alpha = 1f - phase
            EffectKind.ZOOM_IN -> scale = 0.55f + phase * 0.55f
            EffectKind.ZOOM_OUT -> scale = 1.1f - phase * 0.55f
            EffectKind.SHAKE -> dx = sin(phase * 25.13f) * size.width * 0.055f
            EffectKind.BOUNCE -> dy = -abs(sin(phase * 3.14159f)) * size.height * 0.18f
            EffectKind.PULSE -> scale = 0.78f + abs(wave) * 0.32f
            EffectKind.ROTATE -> angle = phase * 360f
            EffectKind.SCALE -> scale = 0.65f + phase * 0.65f
            EffectKind.SLIDE_IN -> dx = (phase - 1f) * size.width * 0.22f
            EffectKind.SLIDE_OUT -> dx = phase * size.width * 0.22f
            EffectKind.OPACITY -> alpha = 0.18f + phase * 0.82f
            EffectKind.FLOAT -> dy = wave * size.height * 0.12f
            EffectKind.WIGGLE -> angle = sin(phase * 25.13f) * 11f
            EffectKind.SWING -> angle = sin(phase * 6.28318f) * 18f
            EffectKind.BREATHE -> scale = 0.94f + abs(wave) * 0.12f
            EffectKind.JELLY -> { scaleX = 1f + sin(phase * 12.566f) * 0.20f; scaleY = 1f - sin(phase * 12.566f) * 0.12f }
            EffectKind.HEARTBEAT -> scale = if (phase < 0.25f || phase in 0.4f..0.65f) 1.16f else 1f
            EffectKind.WOBBLE -> { angle = sin(phase * 18.85f) * 7f; scale = 1f + sin(phase * 18.85f + 1.57f) * 0.04f }
            EffectKind.TADA -> { angle = sin(phase * 25.13f) * 7f; scale = 1f + abs(wave) * 0.1f }
            EffectKind.HOP -> { dy = -abs(sin(phase * 18.85f)) * size.height * 0.18f; angle = sin(phase * 18.85f) * 5f }
            EffectKind.ORBIT -> { dx = cos(phase * 6.28318f) * size.width * 0.12f; dy = sin(phase * 6.28318f) * size.height * 0.12f }
            EffectKind.FLIP -> scale = maxOf(0.08f, abs(cos(phase * 6.28318f)))
            EffectKind.ZOOM_POP -> { scale = if (phase < 0.28f) 0.45f + phase * 2.2f else 1f; alpha = phase.coerceIn(0.1f, 1f) }
            EffectKind.MOVE_ALONG_PATH -> { dx = (phase - 0.5f) * size.width * 0.55f; dy = sin(phase * 6.28318f) * size.height * 0.18f; angle = wave * 12f }
            EffectKind.FAKE_3D -> {
                val theta = phase * 6.28318f
                scaleX = maxOf(0.08f, abs(cos(theta)))
                scaleY = maxOf(0.08f, abs(cos(phase * 3.14159f)))
                extrusionX = sin(theta) * 12f
                extrusionY = 1.5f
            }
            EffectKind.RASTER_EXTRUDE -> when (rasterMode) {
                RasterExtrudeMode.STANDARD -> {
                    scale = 0.92f + phase * 0.08f
                    scaleX = 1f - 0.12f * phase
                    angle = phase * 4f
                }
                RasterExtrudeMode.GENTLE_PERSPECTIVE -> {
                    scaleX = 1f - phase * 0.045f
                    scaleY = 1f - phase * 0.02f
                    angle = phase * 12f
                }
                RasterExtrudeMode.PRINTER_3D -> {
                    scale = 0.72f + phase * 0.28f
                    alpha = phase
                    dy = (1f - phase) * size.height * 0.08f
                }
                RasterExtrudeMode.SPIN_360 -> {
                    val theta = phase * 6.28318f
                    scaleX = maxOf(0.08f, abs(cos(theta)))
                    extrusionX = sin(theta) * 12f
                    extrusionY = 1.5f
                }
                RasterExtrudeMode.TRANSITION_IN_SPIN -> {
                    val theta = 6.28318f * (1f - phase)
                    scaleX = maxOf(0.08f, abs(cos(theta)))
                    extrusionX = sin(theta) * 12f
                    extrusionY = 1.5f
                    alpha = phase
                }
                RasterExtrudeMode.TRANSITION_IN_TUMBLE -> {
                    val theta = 3.14159f * (1f - phase)
                    scaleX = 1f
                    scaleY = maxOf(0.08f, abs(cos(theta)))
                    extrusionX = 1.5f
                    extrusionY = sin(theta) * 12f
                    alpha = phase
                }
            }
            EffectKind.DRAW_ON, EffectKind.DRAW_OFF, EffectKind.SHAPE_DRAW, EffectKind.GLOW, EffectKind.BLUR -> Unit
            else -> Unit
        }
        // Projected 3D flips can produce negative or zero scale; draw a positive, thin silhouette at edge-on poses.
        val w = 30f * scale * maxOf(0.08f, abs(scaleX))
        val h = 19f * scale * maxOf(0.08f, abs(scaleY))
        val left = cx - w / 2f + dx
        val top = cy - h / 2f + dy
        if (effect == EffectKind.GLOW) {
            drawCircle(StudioColors.Accent.copy(alpha = 0.12f + phase * 0.22f), radius = 25f + phase * 7f, center = Offset(cx, cy))
        }
        if (effect == EffectKind.FAKE_3D || effect == EffectKind.RASTER_EXTRUDE) {
            for (i in 6 downTo 1) drawRoundRect(
                color = StudioColors.Accent.copy(alpha = 0.16f + i * 0.035f),
                topLeft = Offset(left + i * extrusionX, top + i * extrusionY), size = Size(w, h),
                cornerRadius = CornerRadius(6f, 6f),
            )
        }
        if (effect == EffectKind.BLUR) {
            for (i in 1..3) {
                drawRoundRect(
                    color = StudioColors.Accent.copy(alpha = 0.10f * (4 - i)),
                    topLeft = Offset(left + (i - 2) * 4f, top),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(6f, 6f),
                )
            }
        }
        rotate(angle, pivot = Offset(cx, cy)) {
            drawRoundRect(
                color = StudioColors.Accent,
                topLeft = Offset(left, top),
                size = Size(w, h),
                cornerRadius = CornerRadius(6f, 6f),
                alpha = alpha.coerceIn(0.08f, 1f),
            )
        }
        if (effect == EffectKind.DRAW_ON || effect == EffectKind.DRAW_OFF || effect == EffectKind.SHAPE_DRAW) {
            val sweep = if (effect == EffectKind.DRAW_ON) 360f * phase else 360f * (1f - phase)
            drawArc(
                color = StudioColors.TextPrimary.copy(alpha = 0.85f),
                startAngle = -90f,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = Offset(cx - 21f, cy - 21f),
                size = Size(42f, 42f),
                style = Stroke(width = 2.5f),
            )
        }
    }
}
/** Ready-made effects: pick, tune, preview on the canvas, then keep. Stackable; custom presets can be saved. */
@Composable
fun EffectsPanel(state: EditorState) {
    val context = LocalContext.current
    val store = remember { PresetStore(context) }
    var presets by remember { mutableStateOf(store.load()) }
    var kindId by rememberSaveable { mutableStateOf(EffectKind.FADE_IN.id) }
    val kind = EffectKind.byId(kindId) ?: EffectKind.FADE_IN
    val fps = state.session.doc.frameRate
    var params by remember { mutableStateOf(kind.defaults(fps, state.frame)) }
    var naming by remember { mutableStateOf(false) }
    var showEffectSettings by rememberSaveable { mutableStateOf(false) }
    var effectWindowOffset by remember { mutableStateOf(IntOffset.Zero) }
    var effectWindowWidth by rememberSaveable { mutableStateOf(340f) }
    var editingEffectRef by remember { mutableStateOf<ir.sina.tgsstudio.document.LayerRef?>(null) }
    var showInteriorColorPicker by remember { mutableStateOf(false) }
    var showInteriorFadePicker by remember { mutableStateOf(false) }
    var showBackgroundColorPicker by remember { mutableStateOf(false) }
    var showBackgroundFadePicker by remember { mutableStateOf(false) }
    var showLightColorPicker by remember { mutableStateOf(false) }
    var showShadowColorPicker by remember { mutableStateOf(false) }
    var browseMode by rememberSaveable { mutableStateOf("categories") }
    var categoryId by rememberSaveable { mutableStateOf("draw") }
    val catalogPrefs = remember { context.getSharedPreferences("effect_catalog", 0) }
    var favorites by remember { mutableStateOf(catalogPrefs.getStringSet("favorites", emptySet())?.toSet() ?: emptySet()) }
    var recent by remember { mutableStateOf(catalogPrefs.getString("recent", "").orEmpty().split("|").filter { it.isNotBlank() }) }
    val tick = state.tick
    val selection = remember(tick) { state.session.selection }

    fun updateParams(next: EffectParams) {
        params = next
        if (state.fxPreviewing) refreshPreview(state, kind, next, editingEffectRef)
    }

    fun editAppliedEffect(effectRef: ir.sina.tgsstudio.document.LayerRef) {
        val preset = EffectEngine.effectPresetOf(state.session.index, effectRef)
        val sourceRef = EffectEngine.effectSourceOf(state.session.index, effectRef)
        if (preset == null || sourceRef == null) {
            state.message = if (state.isFa) "تنظیمات ذخیره‌شده این افکت در دسترس نیست؛ این افکت را می‌توانید حذف و دوباره اعمال کنید." else "This effect has no editable settings metadata. Remove and reapply it to change its settings."
            return
        }
        discardPreview(state)
        kindId = preset.kind.id
        params = preset.params
        editingEffectRef = effectRef
        showEffectSettings = true
        startEditPreview(state, effectRef, sourceRef, preset.kind, params)
    }

    val appliedEffectRefs = remember(tick) {
        selection.flatMap { state.session.effectNullsOf(it.layer) }.distinct()
    }

    fun rememberRecent(effect: EffectKind) {
        recent = (listOf(effect.id) + recent.filterNot { it == effect.id }).take(8)
        catalogPrefs.edit().putString("recent", recent.joinToString("|")).apply()
    }
    fun toggleFavorite(effect: EffectKind) {
        favorites = if (effect.id in favorites) favorites - effect.id else favorites + effect.id
        catalogPrefs.edit().putStringSet("favorites", favorites.toSet()).apply()
    }
    fun chooseEffect(effect: EffectKind) {
        discardPreview(state)
        kindId = effect.id
        val defaults = effect.defaults(fps, state.frame)
        params = defaults
        showEffectSettings = true
        if (effect.supported && selection.isNotEmpty()) {
            rememberRecent(effect)
            startPreview(state, effect, defaults)
        }
    }

    DisposableEffect(Unit) { onDispose { if (state.fxPreviewing) discardPreview(state) } }   // closing the panel drops an unkept preview

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Ic.Effects, StudioColors.Accent, 20.dp)
            Text(tr("Effects", "افکت‌ها"), color = StudioColors.TextPrimary, fontSize = 16.sp, modifier = Modifier.padding(horizontal = 8.dp).weight(1f))
            Text(if (selection.isEmpty()) tr("Select a layer", "یک لایه انتخاب کنید") else tr("${selection.map { it.layer }.distinct().size} layer(s)", "${selection.map { it.layer }.distinct().size} لایه"), color = if (selection.isEmpty()) StudioColors.Warning else StudioColors.TextMuted, fontSize = 12.sp)
        }
        if (!state.fxPreviewing && appliedEffectRefs.isNotEmpty()) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(StudioColors.PanelRaised).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(tr("Applied effects · tap trash to remove", "افکت‌های اعمال‌شده · برای حذف روی سطل بزنید"), color = StudioColors.Accent, fontSize = 11.sp)
                appliedEffectRefs.forEach { effectRef ->
                    val effectName = state.session.index.layerRaw(effectRef)?.string("nm").orEmpty()
                        .removePrefix(ir.sina.tgsstudio.editor.EffectEngine.FX_PREFIX)
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { editAppliedEffect(effectRef) }.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Ic.Effects, StudioColors.TextMuted, 16.dp)
                        Text(effectName.ifBlank { tr("3D effect", "افکت سه‌بعدی") }, color = StudioColors.TextPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(horizontal = 6.dp))
                        SmallButton(tr("Edit", "ویرایش"), { editAppliedEffect(effectRef) })
                        IconBtn(Ic.Trash, {
                            state.act { removeEffectNull(effectRef) }
                            state.message = if (state.isFa) "افکت حذف شد" else "Effect removed"
                        }, size = 34.dp, iconSize = 17.dp, tint = StudioColors.Danger)
                    }
                }
            }
        }
        if (!showEffectSettings) {
            Text(tr("Browse effects", "مرور افکت‌ها"), color = StudioColors.TextMuted, fontSize = 12.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(tr("Categories", "دسته‌بندی‌ها"), browseMode == "categories") { browseMode = "categories" }
                Chip(tr("Often used", "پراستفاده"), browseMode == "popular") { browseMode = "popular" }
                Chip(tr("Favorites", "علاقه‌مندی‌ها"), browseMode == "favorites") { browseMode = "favorites" }
                Chip(tr("Last added", "اخیر"), browseMode == "recent") { browseMode = "recent" }
            }
            if (browseMode == "categories") {
                effectCategories().chunked(2).forEach { rowCategories ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowCategories.forEach { category ->
                            Column(
                                Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                                    .background(if (category.id == categoryId) StudioColors.AccentSoft else StudioColors.PanelRaised)
                                    .clickable { categoryId = category.id; browseMode = "category" }
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                Icon(Ic.Effects, StudioColors.Accent, 22.dp)
                                Text(effectCategoryLabel(category), color = StudioColors.TextPrimary, fontSize = 12.sp, maxLines = 2)
                                Text("${category.kinds.size} ${tr("effects", "افکت")}", color = StudioColors.TextMuted, fontSize = 10.sp)
                            }
                        }
                        if (rowCategories.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            } else {
                if (browseMode == "category") {
                    val category = effectCategories().firstOrNull { it.id == categoryId }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBtn(Ic.Back, { browseMode = "categories" }, size = 36.dp, iconSize = 18.dp)
                        Text(if (category != null) effectCategoryLabel(category) else tr("Effects", "افکت‌ها"), color = StudioColors.TextPrimary, fontSize = 14.sp)
                    }
                }
                val visibleKinds = when (browseMode) {
                    "popular" -> listOf(EffectKind.FAKE_3D, EffectKind.ROTATE, EffectKind.JELLY, EffectKind.TADA, EffectKind.FADE_IN, EffectKind.GLOW, EffectKind.SHAKE, EffectKind.SCALE, EffectKind.DRAW_ON, EffectKind.SHAPE_DRAW, EffectKind.PULSE)
                    "favorites" -> EffectKind.entries.filter { it.id in favorites }
                    "recent" -> recent.mapNotNull { EffectKind.byId(it) }
                    else -> effectCategories().firstOrNull { it.id == categoryId }?.kinds.orEmpty()
                }
                if (visibleKinds.isEmpty()) {
                    Text(
                        if (browseMode == "favorites") tr("No favorites yet. Tap ☆ on an effect to save it here.", "هنوز افکتی ذخیره نشده؛ با ☆ کنار افکت آن را اضافه کنید.")
                        else if (browseMode == "recent") tr("Effects you open will appear here.", "افکت‌هایی که باز می‌کنید اینجا نمایش داده می‌شوند.")
                        else tr("No effects in this category yet.", "هنوز افکتی در این دسته وجود ندارد."),
                        color = StudioColors.TextMuted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 18.dp),
                    )
                } else {
                    visibleKinds.distinct().chunked(2).forEach { rowKinds ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowKinds.forEach { effect ->
                                Column(
                                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                         .background(if (effect == kind) StudioColors.AccentSoft else StudioColors.PanelRaised)
                                        .border(if (effect == kind) 1.5.dp else 1.dp, if (effect == kind) StudioColors.Accent else StudioColors.PanelHigh, RoundedCornerShape(12.dp))
                                        .clickable { chooseEffect(effect) }
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Ic.Effects, if (effect.supported) StudioColors.Accent else StudioColors.TextMuted, 21.dp)
                                        Spacer(Modifier.weight(1f))
                                        Text(
                                            if (effect.id in favorites) "★" else "☆",
                                            color = if (effect.id in favorites) StudioColors.Warning else StudioColors.TextMuted,
                                            modifier = Modifier.clickable { toggleFavorite(effect) }.padding(horizontal = 5.dp),
                                            fontSize = 18.sp,
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (effect.supported) tr("LIVE PREVIEW", "پیش‌نمایش زنده") else tr("TGS LIMITED", "محدود به TGS"), color = if (effect.supported) StudioColors.Accent else StudioColors.TextMuted, fontSize = 9.sp)
                                        Spacer(Modifier.weight(1f))
                                        if (effect == kind) Text(tr("SELECTED", "انتخاب‌شده"), color = StudioColors.Accent, fontSize = 9.sp)
                                    }
                                    EffectMotionPreview(effect, if (effect == EffectKind.RASTER_EXTRUDE) params.rasterExtrudeMode else RasterExtrudeMode.STANDARD)
                                    Text(kindLabel(effect), color = if (effect.supported) StudioColors.TextPrimary else StudioColors.TextMuted, fontSize = 12.sp, maxLines = 2)
                                    if (!effect.supported) Text(tr("Not supported by TGS", "در TGS پشتیبانی نمی‌شود"), color = StudioColors.Warning, fontSize = 9.sp)
                                }
                            }
                            if (rowKinds.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        } else {
            val configuration = LocalConfiguration.current
            val density = LocalDensity.current
            val maxWindowWidth = (configuration.screenWidthDp - 24).coerceAtLeast(280).coerceAtMost(440).toFloat()
            val maxWindowHeight = (configuration.screenHeightDp * 0.82f).coerceAtLeast(300f)
            Popup(alignment = Alignment.TopEnd, offset = effectWindowOffset, properties = PopupProperties(focusable = false, dismissOnClickOutside = false)) {
                Column(Modifier.width(effectWindowWidth.coerceIn(280f, maxWindowWidth).dp).heightIn(max = maxWindowHeight.dp)
                    .clip(RoundedCornerShape(16.dp)).background(StudioColors.PanelRaised).padding(12.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.pointerInput(configuration.screenWidthDp, configuration.screenHeightDp, effectWindowWidth) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val maxLeft = with(density) { -(configuration.screenWidthDp.dp - effectWindowWidth.coerceIn(280f, maxWindowWidth).dp).toPx() }
                        val maxTop = with(density) { (configuration.screenHeightDp.dp - 120.dp).toPx() }
                        effectWindowOffset = IntOffset((effectWindowOffset.x + dragAmount.x).roundToInt().coerceIn(maxLeft.roundToInt(), 0),
                            (effectWindowOffset.y + dragAmount.y).roundToInt().coerceIn(0, maxTop.roundToInt()))
                    }
                },
            ) {
                IconBtn(Ic.Back, { discardPreview(state); editingEffectRef = null; showEffectSettings = false }, size = 38.dp, iconSize = 20.dp)
                Text("⠿", color = StudioColors.TextMuted, fontSize = 16.sp)
                Text(kindLabel(kind), color = StudioColors.TextPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
                SmallButton(tr("All effects", "همه افکت‌ها"), { discardPreview(state); editingEffectRef = null; showEffectSettings = false })
            }
            if (!kind.supported) {
                Text(tr("Blur is a layer effect, and Telegram's TGS format forbids layer effects, so it can't be added. Glow gives a similar soft halo.", "بلور یک افکت لایه است و فرمت TGS تلگرام افکت لایه را ممنوع کرده؛ پس قابل افزودن نیست. «درخشش» حالت هالهٔ نرم مشابهی می‌دهد."), color = StudioColors.Warning, fontSize = 13.sp)
            } else {
                if (kind == EffectKind.SHAPE_DRAW) {
                    Text(tr("The shape remains fixed on the canvas. Its editable contour is revealed with Trim Paths from the selected edge.", "شکل روی بوم ثابت می‌ماند و مسیر قابل‌ویرایش آن با Trim Paths از ضلع انتخابی رسم می‌شود."), color = StudioColors.Accent, fontSize = 11.sp)
                }
                if (kind == EffectKind.MOVE_ALONG_PATH) {
                    Text(tr("Select the motion path (a Bézier path) and the object layer together. Along places the centre on the line; On/Under offset it along the local path normal.", "مسیر بزیه و لایهٔ آبجکت را هم‌زمان انتخاب کنید. Along مرکز را روی خط می‌گذارد؛ On و Under با فاصله قابل تنظیم در دو سمت مسیر حرکت می‌کنند."), color = StudioColors.Accent, fontSize = 11.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(MotionPathPlacement.ALONG, MotionPathPlacement.ON, MotionPathPlacement.UNDER).forEach { placement ->
                            val label = when (placement) {
                                MotionPathPlacement.ALONG -> tr("Move Along Path", "روی مسیر")
                                MotionPathPlacement.ON -> tr("Move On Path", "بالای مسیر")
                                MotionPathPlacement.UNDER -> tr("Move Under Path", "زیر مسیر")
                            }
                            Chip(label, params.motionPathPlacement == placement) { updateParams(params.copy(motionPathPlacement = placement)) }
                        }
                    }
                    if (params.motionPathPlacement != MotionPathPlacement.ALONG) {
                        Labeled(tr("Path Offset", "فاصله از مسیر")) {
                            NumberField(params.pathOffset, { updateParams(params.copy(pathOffset = it.coerceIn(0.0, 10000.0))) }, decimals = 1)
                        }
                    }
                    Text(
                        tr("Applying this effect creates editable Position keyframes on its effect controller. Orient to Path also creates Rotation keyframes.",
                           "با اعمال افکت، کی‌فریم‌های قابل‌ویرایش Position روی کنترل‌گر افکت ساخته می‌شود؛ حالت چرخش در امتداد مسیر، کی‌فریم‌های Rotation را هم ایجاد می‌کند."),
                        color = StudioColors.TextMuted,
                        fontSize = 11.sp,
                    )
                }
                if (kind == EffectKind.RASTER_EXTRUDE) {
                    Text(tr("Automatic timing · uses this layer's in/out frames", "زمان‌بندی خودکار · بر اساس فریم ورود و خروج همین لایه"), color = StudioColors.Accent, fontSize = 11.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        RasterExtrudeMode.entries.forEach { mode ->
                            Chip(tr(mode.title, when (mode) {
                                RasterExtrudeMode.STANDARD -> "استاندارد"
                                RasterExtrudeMode.GENTLE_PERSPECTIVE -> "پرسپکتیو ملایم"
                                RasterExtrudeMode.PRINTER_3D -> "چاپگر سه‌بعدی"
                                RasterExtrudeMode.SPIN_360 -> "چرخش ۳۶۰"
                                RasterExtrudeMode.TRANSITION_IN_SPIN -> "ورود چرخشی"
                                RasterExtrudeMode.TRANSITION_IN_TUMBLE -> "ورود غلتشی"
                            }), params.rasterExtrudeMode == mode) { updateParams(params.copy(rasterExtrudeMode = mode)) }
                        }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) { Labeled(tr("Start frame", "فریم شروع")) { NumberField(params.startFrame, { updateParams(params.copy(startFrame = it.coerceAtLeast(0.0))) }, decimals = 0) } }
                        Column(Modifier.weight(1f)) { Labeled(tr("Duration (frames)", "مدت (فریم)")) { NumberField(params.durationFrames, { updateParams(params.copy(durationFrames = it.coerceAtLeast(2.0))) }, decimals = 0) } }
                        SmallButton(tr("Playhead", "پخش‌کننده"), { updateParams(params.copy(startFrame = Math.rint(state.frame))) }, modifier = Modifier.padding(top = 18.dp))
                    }
                    Text("${tr("One cycle", "یک دور")} = ${fmt(params.durationFrames / fps, 2)} ${tr("s", "ثانیه")}", color = StudioColors.TextMuted, fontSize = 12.sp)
                }
                if (kind != EffectKind.FAKE_3D && kind != EffectKind.RASTER_EXTRUDE && kind != EffectKind.ROTATE) Labeled("${tr("Strength", "شدت")}  ${fmt(params.strength, 0)}%") {
                    GestureSlider(params.strength.toFloat(), 10f..300f, {}, { updateParams(params.copy(strength = it.toDouble())) }, {})
                }
                if (kind == EffectKind.ROTATE) {
                    Labeled("${tr("Rotation angle", "زاویه چرخش")}  ${fmt(params.rotationDegrees, 1)}°") {
                        GestureSlider(params.rotationDegrees.toFloat(), 0f..360f, {}, { updateParams(params.copy(rotationDegrees = it.toDouble().coerceIn(0.0, 360.0))) }, {})
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr("Exact angle (0°–360°)", "زاویه دقیق (۰ تا ۳۶۰ درجه)"), color = StudioColors.TextMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        NumberField(params.rotationDegrees, { updateParams(params.copy(rotationDegrees = it.coerceIn(0.0, 360.0))) }, decimals = 1)
                    }
                }
                if (kind == EffectKind.FAKE_3D || kind == EffectKind.RASTER_EXTRUDE) {
                    val rasterMode = params.rasterExtrudeMode
                    val isLegacyFake3D = kind == EffectKind.FAKE_3D
                    Text(
                        if (isLegacyFake3D) tr("Fake 3D · full editable geometry and lighting controls", "سه‌بعدی کاذب · کنترل کامل و قابل‌ویرایش هندسه و نور")
                        else when (rasterMode) {
                            RasterExtrudeMode.STANDARD -> tr("Standard · editable extrusion with manual geometry and lighting", "استاندارد · اکستروژن قابل‌ویرایش با کنترل دستی هندسه و نور")
                            RasterExtrudeMode.GENTLE_PERSPECTIVE -> tr("Gentle Perspective · subtle depth and perspective", "پرسپکتیو ملایم · عمق و پرسپکتیو ظریف")
                            RasterExtrudeMode.PRINTER_3D -> tr("3D Printer · progressive layer-by-layer reveal", "چاپگر سه‌بعدی · آشکارسازی مرحله‌ای لایه‌ها")
                            RasterExtrudeMode.SPIN_360 -> tr("Spin 360 · full turn around the vertical axis", "چرخش ۳۶۰ · یک دور کامل حول محور عمودی")
                            RasterExtrudeMode.TRANSITION_IN_SPIN -> tr("Transition In Spin · rotating entrance with fade", "ورود چرخشی · ورود همراه چرخش و محوشدن")
                            RasterExtrudeMode.TRANSITION_IN_TUMBLE -> tr("Transition In Tumble · tumbling entrance from an inverted pose", "ورود غلتشی · ورود چرخان از حالت وارونه")
                        },
                        color = StudioColors.TextMuted, fontSize = 11.sp,
                    )
                    if (isLegacyFake3D || rasterMode in setOf(RasterExtrudeMode.STANDARD, RasterExtrudeMode.PRINTER_3D, RasterExtrudeMode.GENTLE_PERSPECTIVE)) {
                        Fake3DSection(tr("Orientation · XYZ", "جهت‌گیری · سه‌محور")) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Fake3DValueControl("X", params.fake3dRotationX, 0f..360f, "°", Modifier.weight(1f)) { updateParams(params.copy(fake3dRotationX = it)) }
                                Fake3DValueControl("Y", params.fake3dRotationY, 0f..360f, "°", Modifier.weight(1f)) { updateParams(params.copy(fake3dRotationY = it)) }
                                Fake3DValueControl("Z", params.fake3dRotationZ, 0f..360f, "°", Modifier.weight(1f)) { updateParams(params.copy(fake3dRotationZ = it)) }
                            }
                        }
                    }
                    if (isLegacyFake3D || rasterMode == RasterExtrudeMode.STANDARD) {
                        Fake3DSection(tr("Interior · two-color", "سطح داخلی · دورنگ")) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                InteriorColorChip(tr("Color", "رنگ"), params.fake3dInteriorColor, Modifier.weight(1f)) { showInteriorColorPicker = true }
                                InteriorColorChip(tr("Fade", "فید"), params.fake3dInteriorFade, Modifier.weight(1f)) { showInteriorFadePicker = true }
                            }
                        }
                        Fake3DSection(tr("Motion accents", "تأکیدهای حرکتی")) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                    Text(tr("Jelly", "ژله‌ای"), color = StudioColors.TextPrimary, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                    Switch(params.fake3dJelly, { updateParams(params.copy(fake3dJelly = it)) }, colors = SwitchDefaults.colors(checkedTrackColor = StudioColors.Accent))
                                }
                                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                    Text(tr("Tada", "تادا"), color = StudioColors.TextPrimary, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                    Switch(params.fake3dTada, { updateParams(params.copy(fake3dTada = it)) }, colors = SwitchDefaults.colors(checkedTrackColor = StudioColors.Accent))
                                }
                            }
                            if (params.fake3dJelly || params.fake3dTada) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    if (params.fake3dJelly) Fake3DValueControl(tr("Jelly", "ژله‌ای"), params.fake3dJellyStrength, 0f..200f, "%", Modifier.weight(1f)) { updateParams(params.copy(fake3dJellyStrength = it)) }
                                    if (params.fake3dTada) Fake3DValueControl(tr("Tada", "تادا"), params.fake3dTadaStrength, 0f..200f, "%", Modifier.weight(1f)) { updateParams(params.copy(fake3dTadaStrength = it)) }
                                }
                            }
                        }
                    }
                    Fake3DSection(tr("Materials · backdrop and lighting", "متریال · پس‌زمینه و نورپردازی")) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("Enable 3D backdrop", "فعال‌سازی پس‌زمینه سه‌بعدی"), color = StudioColors.TextPrimary, fontSize = 11.sp, modifier = Modifier.weight(1f))
                            Switch(params.fake3dBackgroundEnabled, { updateParams(params.copy(fake3dBackgroundEnabled = it)) }, colors = SwitchDefaults.colors(checkedTrackColor = StudioColors.Accent))
                        }
                        if (params.fake3dBackgroundEnabled) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                InteriorColorChip(tr("Backdrop", "پس‌زمینه"), params.fake3dBackgroundColor, Modifier.weight(1f)) { showBackgroundColorPicker = true }
                                InteriorColorChip(tr("Backdrop fade", "گرادیان پس‌زمینه"), params.fake3dBackgroundFade, Modifier.weight(1f)) { showBackgroundFadePicker = true }
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            InteriorColorChip(tr("Light color", "رنگ نور"), params.fake3dLightColor, Modifier.weight(1f)) { showLightColorPicker = true }
                            InteriorColorChip(tr("Shadow color", "رنگ سایه"), params.fake3dShadowColor, Modifier.weight(1f)) { showShadowColorPicker = true }
                        }
                        val sourceName = selection.singleOrNull()?.let { Targets.name(state.session.index, it) } ?: tr("No source layer selected", "لایه منبع انتخاب نشده")
                        Text(tr("3D source: $sourceName · select an SVG, vector or image layer before applying.", "منبع سه‌بعدی: $sourceName · پیش از اعمال، یک لایه SVG، وکتور یا تصویر انتخاب کنید."), color = StudioColors.TextMuted, fontSize = 10.sp)
                    }
                    Fake3DSection(tr("Geometry · dimensions", "هندسه · ابعاد")) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Fake3DValueControl(tr("Width", "عرض"), params.fake3dWidth, 10f..300f, "%", Modifier.weight(1f)) { updateParams(params.copy(fake3dWidth = it)) }
                            Fake3DValueControl(tr("Height", "ارتفاع"), params.fake3dHeight, 10f..300f, "%", Modifier.weight(1f)) { updateParams(params.copy(fake3dHeight = it)) }
                            Fake3DValueControl(tr("Depth", "عمق"), params.depth, 2f..80f, " px", Modifier.weight(1f)) { updateParams(params.copy(depth = it)) }
                        }
                    }
                    if (isLegacyFake3D || rasterMode in setOf(RasterExtrudeMode.STANDARD, RasterExtrudeMode.GENTLE_PERSPECTIVE)) {
                        Fake3DSection(tr("Position · XYZ", "موقعیت · سه‌محور")) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Fake3DValueControl("X", params.fake3dPositionX, -500f..500f, " px", Modifier.weight(1f)) { updateParams(params.copy(fake3dPositionX = it)) }
                                Fake3DValueControl("Y", params.fake3dPositionY, -500f..500f, " px", Modifier.weight(1f)) { updateParams(params.copy(fake3dPositionY = it)) }
                                Fake3DValueControl("Z", params.fake3dPositionZ, -500f..1000f, " px", Modifier.weight(1f)) { updateParams(params.copy(fake3dPositionZ = it)) }
                            }
                        }
                    }
                    if (isLegacyFake3D || rasterMode in setOf(RasterExtrudeMode.STANDARD, RasterExtrudeMode.GENTLE_PERSPECTIVE, RasterExtrudeMode.SPIN_360, RasterExtrudeMode.TRANSITION_IN_SPIN)) {
                        Fake3DSection(tr("Scale · XYZ", "مقیاس · سه‌محور")) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Fake3DValueControl("X", params.fake3dScaleX, 10f..300f, "%", Modifier.weight(1f)) { updateParams(params.copy(fake3dScaleX = it)) }
                                Fake3DValueControl("Y", params.fake3dScaleY, 10f..300f, "%", Modifier.weight(1f)) { updateParams(params.copy(fake3dScaleY = it)) }
                                Fake3DValueControl("Z", params.fake3dScaleZ, 10f..250f, "%", Modifier.weight(1f)) { updateParams(params.copy(fake3dScaleZ = it)) }
                            }
                        }
                    }
                    if (isLegacyFake3D || rasterMode in setOf(RasterExtrudeMode.STANDARD, RasterExtrudeMode.GENTLE_PERSPECTIVE, RasterExtrudeMode.PRINTER_3D)) {
                        Fake3DSection(tr("Surface geometry", "هندسه سطح")) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Fake3DValueControl(tr("Perspective", "پرسپکتیو"), params.perspective, 0f..25f, "%", Modifier.weight(1f)) { updateParams(params.copy(perspective = it)) }
                                Fake3DValueControl(tr("Bevel", "لبه"), params.bevel, 0f..16f, " px", Modifier.weight(1f)) { updateParams(params.copy(bevel = it)) }
                            }
                        }
                    }
                    Fake3DSection(tr("Lighting · source and intensity", "نورپردازی · منبع و شدت")) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Fake3DValueControl("X", params.fake3dLightSourceX, -500f..500f, " px", Modifier.weight(1f)) { updateParams(params.copy(fake3dLightSourceX = it)) }
                            Fake3DValueControl("Y", params.fake3dLightSourceY, -500f..500f, " px", Modifier.weight(1f)) { updateParams(params.copy(fake3dLightSourceY = it)) }
                            Fake3DValueControl("Z", params.fake3dLightSourceZ, -500f..500f, " px", Modifier.weight(1f)) { updateParams(params.copy(fake3dLightSourceZ = it)) }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Fake3DValueControl(tr("Intensity", "شدت نور"), params.lightIntensity, 0f..100f, "%", Modifier.weight(1f)) { updateParams(params.copy(lightIntensity = it)) }
                            Fake3DValueControl(tr("Shadow", "سایه"), params.shadow, 0f..100f, "%", Modifier.weight(1f)) { updateParams(params.copy(shadow = it)) }
                            Fake3DValueControl(tr("Depth copies", "کپی عمق"), params.depthLayers, 2f..8f, "", Modifier.weight(1f)) { updateParams(params.copy(depthLayers = it.toInt().toDouble())) }
                        }
                    }
                    Text(tr("Only controls used by this mode are shown; the original Fake 3D keeps its full control set.", "فقط کنترل‌های مؤثر بر این حالت نمایش داده می‌شوند؛ تمام تنظیمات Fake 3D اصلی حفظ شده‌اند."), color = StudioColors.TextMuted, fontSize = 10.sp)
                }
                Fake3DSection(tr("Effect blend mode", "حالت ترکیب افکت")) {
                    Text(tr("Keep preserves the selected layer's current blend mode. Other modes are applied with the effect in the same undo step.", "حفظ یعنی حالت فعلی لایه تغییر نکند؛ سایر حالت‌ها همراه افکت و در همان مرحله واگرد اعمال می‌شوند."), color = StudioColors.TextMuted, fontSize = 10.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf(
                            -1 to tr("Keep", "حفظ"),
                            0 to tr("Normal", "عادی"),
                            1 to tr("Multiply", "ضرب"),
                            2 to tr("Screen", "اسکرین"),
                            3 to tr("Overlay", "روهم"),
                            4 to tr("Darken", "تیره"),
                            5 to tr("Lighten", "روشن"),
                            6 to tr("Dodge", "دوج"),
                            7 to tr("Burn", "برن"),
                            8 to tr("Hard Light", "نور سخت"),
                            9 to tr("Soft Light", "نور نرم"),
                            10 to tr("Difference", "تفاضل"),
                            11 to tr("Exclusion", "حذف"),
                            12 to tr("Hue", "فام"),
                            13 to tr("Saturation", "اشباع"),
                            14 to tr("Color", "رنگ"),
                            15 to tr("Luminosity", "درخشندگی"),
                        ).forEach { (mode, label) ->
                            Chip(label, params.effectBlendMode == mode) { updateParams(params.copy(effectBlendMode = mode)) }
                        }
                    }
                }
                if (kind.periodic) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Repeat until the end", "تکرار تا پایان"), color = StudioColors.TextPrimary, modifier = Modifier.weight(1f))
                    Switch(params.loop, { updateParams(params.copy(loop = it)) }, colors = SwitchDefaults.colors(checkedTrackColor = StudioColors.Accent))
                }
                if (kind.directional) {
                    val labels = when (kind) {
                        EffectKind.MOVE_ALONG_PATH -> listOf(tr("Keep rotation", "حفظ زاویه"), tr("Orient to path", "چرخش در امتداد مسیر"))
                        EffectKind.ROTATE -> listOf(tr("Anticlockwise", "پادساعتگرد"), tr("Clockwise", "ساعتگرد"))
                        EffectKind.SWING -> listOf(tr("Swing left", "تاب به چپ"), tr("Swing right", "تاب به راست"))
                        else -> listOf(tr("From left", "از چپ"), tr("From right", "از راست"), tr("From top", "از بالا"), tr("From bottom", "از پایین"))
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { labels.forEachIndexed { i, l -> Chip(l, params.direction == i) { updateParams(params.copy(direction = i)) } } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.fxPreviewing) {
                        SmallButton(tr("Keep", "نگه‌دار"), { keepPreview(state); editingEffectRef = null; showEffectSettings = false }, primary = true, ic = Ic.Check)
                        SmallButton(tr("Discard", "دور بینداز"), { discardPreview(state); editingEffectRef = null; showEffectSettings = false })
                        SmallButton(tr("Replay", "پخش دوباره"), { if (editingEffectRef != null) EffectEngine.effectSourceOf(state.session.index, editingEffectRef!!)?.let { startEditPreview(state, editingEffectRef!!, it, kind, params) } else startPreview(state, kind, params) })
                    } else {
                        SmallButton(tr("Preview", "پیش‌نمایش"), { rememberRecent(kind); if (editingEffectRef != null) EffectEngine.effectSourceOf(state.session.index, editingEffectRef!!)?.let { startEditPreview(state, editingEffectRef!!, it, kind, params) } else startPreview(state, kind, params) }, ic = Ic.Play, enabled = selection.isNotEmpty())
                        SmallButton(tr("Apply", "اعمال"), {
                            val r = state.act { applyEffect(kind, params) }
                            if (r.applied > 0) {
                                rememberRecent(kind)
                                editingEffectRef = null
                                showEffectSettings = false
                            }
                            state.message = noteText(state, r) ?: (if (state.isFa) "افکت اعمال شد" else "Effect applied")
                            if (r.applied > 0) { state.seek(effectStartFrame(state, kind, params)); state.playing = true }
                        }, primary = true, enabled = selection.isNotEmpty())
                        SmallButton(tr("Save preset", "ذخیره به‌عنوان پیش‌تنظیم"), { naming = true })
                    }
                }
            }
            if (state.fxPreviewing) Text(tr("Previewing: Keep it, or Discard to undo. Closing this panel discards it.", "در حال پیش‌نمایش: نگه دارید یا دور بیندازید. بستن پنل آن را دور می‌اندازد."), color = StudioColors.TextMuted, fontSize = 12.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Text("↘", color = StudioColors.TextMuted, modifier = Modifier.pointerInput(effectWindowWidth, maxWindowWidth) {
                    detectDragGestures { change, dragAmount -> change.consume(); effectWindowWidth = (effectWindowWidth + dragAmount.x / density.density).coerceIn(280f, maxWindowWidth) }
                }.padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 16.sp)
            }
                }
            }
        }
        if (presets.isNotEmpty()) {
            Text(tr("My presets", "پیش‌تنظیم‌های من"), color = StudioColors.TextMuted, fontSize = 13.sp)
            presets.forEach { p ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(StudioColors.PanelRaised)) {
                    Text("${p.name}  ·  ${kindLabel(p.kind)}", color = StudioColors.TextPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f).clickable { discardPreview(state); kindId = p.kind.id; params = p.params.copy(startFrame = Math.rint(state.frame)) }.padding(12.dp))
                    IconBtn(Ic.Trash, { presets = presets - p; store.save(presets) }, size = 40.dp, iconSize = 18.dp, tint = StudioColors.Danger)
                }
            }
        }
    }
    if (showInteriorColorPicker) ColorPickerDialog(params.fake3dInteriorColor, { updateParams(params.copy(fake3dInteriorColor = it)) }, { showInteriorColorPicker = false })
    if (showInteriorFadePicker) ColorPickerDialog(params.fake3dInteriorFade, { updateParams(params.copy(fake3dInteriorFade = it)) }, { showInteriorFadePicker = false })
    if (showBackgroundColorPicker) ColorPickerDialog(params.fake3dBackgroundColor, { updateParams(params.copy(fake3dBackgroundColor = it)) }, { showBackgroundColorPicker = false })
    if (showBackgroundFadePicker) ColorPickerDialog(params.fake3dBackgroundFade, { updateParams(params.copy(fake3dBackgroundFade = it)) }, { showBackgroundFadePicker = false })
    if (showLightColorPicker) ColorPickerDialog(params.fake3dLightColor, { updateParams(params.copy(fake3dLightColor = it)) }, { showLightColorPicker = false })
    if (showShadowColorPicker) ColorPickerDialog(params.fake3dShadowColor, { updateParams(params.copy(fake3dShadowColor = it)) }, { showShadowColorPicker = false })
    if (naming) NameDialog(tr("Preset name", "نام پیش‌تنظیم"), kindLabel(kind), { n -> presets = presets + EffectPreset(n, kind, params.copy(startFrame = 0.0)); store.save(presets); naming = false }, { naming = false })
}

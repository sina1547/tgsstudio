package ir.sina.tgsstudio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import ir.sina.tgsstudio.renderer.Bezier
import ir.sina.tgsstudio.editor.PathOps
import kotlin.math.hypot
import kotlin.math.sqrt

/** Tools that share the precision touch surface inside the floating tool-settings window. */
internal val PATH_TOUCHPAD_TOOLS = setOf(
    Tool.PEN, Tool.NODE, Tool.ADD_NODE, Tool.DELETE_NODE,
    Tool.SMOOTH_NODE, Tool.CORNER_NODE, Tool.LINE,
)

@Composable
internal fun PathTouchpad(state: EditorState, modifier: Modifier = Modifier, showHeader: Boolean = true) {
    val fa = state.isFa
    val toolLabel = when (state.tool) {
        Tool.PEN -> if (fa) "قلم بزیه · لمس: افزودن گره" else "Bezier Pen · tap to add anchor"
        Tool.NODE -> if (fa) "ویرایش گره · لمس: انتخاب، کشیدن: جابه‌جایی" else "Node Editor · tap to select, drag to move"
        Tool.ADD_NODE -> if (fa) "افزودن نقطه · نشانگر را روی قطعه ببرید و لمس کنید" else "Add point · position cursor on a segment and tap"
        Tool.DELETE_NODE -> if (fa) "حذف نقطه · نشانگر را روی گره ببرید و لمس کنید" else "Delete point · position cursor on a node and tap"
        Tool.SMOOTH_NODE -> if (fa) "نرم‌کردن گره · نشانگر را روی گره ببرید و لمس کنید" else "Smooth point · position cursor on a node and tap"
        Tool.CORNER_NODE -> if (fa) "گوشه‌کردن گره · نشانگر را روی گره ببرید و لمس کنید" else "Corner point · position cursor on a node and tap"
        Tool.LINE -> if (fa) "خط · دو بار لمس برای تعیین ابتدا و انتها" else "Line · tap twice to set start and end"
        Tool.SELECT -> if (state.touchpadMoveMode) {
            if (fa) "جابه‌جایی همه اشیای انتخاب‌شده" else "Move all selected objects"
        } else {
            if (fa) "انتخاب · برای جابه‌جایی، حالت حرکت را فعال کنید" else "Select · enable Move to move selected objects"
        }
        else -> ""
    }
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(StudioColors.Panel.copy(alpha = 0.97f)).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (showHeader) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (fa) "تاچ‌پد ابزار" else "Tool touchpad", color = StudioColors.TextPrimary, fontSize = 12.sp)
            Text(toolLabel, color = StudioColors.TextMuted, fontSize = 9.sp, maxLines = 1, modifier = Modifier.weight(1f).padding(start = 9.dp))
            SmallButton(if (state.touchpadMoveMode) (if (fa) "حرکت ✓" else "Move ✓") else (if (fa) "حرکت" else "Move"), { state.touchpadMoveMode = !state.touchpadMoveMode }, primary = state.touchpadMoveMode)
            if (state.tool == Tool.NODE) {
                val handleLabel = when (state.pathTouchHandleMode) {
                    1 -> if (fa) "دسته خروجی" else "Out"
                    2 -> if (fa) "دسته ورودی" else "In"
                    else -> if (fa) "گره" else "Node"
                }
                Text(handleLabel, color = StudioColors.Accent, fontSize = 9.sp, modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { state.pathTouchHandleMode = (state.pathTouchHandleMode + 1) % 3 }.padding(horizontal = 6.dp, vertical = 3.dp))
            }
        }
        }
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp))
                .background(StudioColors.PanelRaised)
                .border(1.5.dp, StudioColors.Accent.copy(alpha = 0.8f), RoundedCornerShape(10.dp))
                .pointerInput(state.tool, state.pathTouchSensitivity, state.nodeIndex, state.touchpadMoveMode) {
                    var movingNode = false
                    detectDragGestures(
                        onDragStart = {
                            movingNode = !state.touchpadMoveMode && state.tool == Tool.NODE && state.nodeIndex >= 0
                            if (movingNode || state.touchpadMoveMode) state.session.beginGesture(if (state.touchpadMoveMode) "Touchpad move selection" else "Touchpad move node")
                        },
                        onDragEnd = {
                            if ((movingNode || state.touchpadMoveMode) && state.session.history.isGestureOpen) {
                                state.session.endGesture()
                                state.changed()
                            }
                            movingNode = false
                        },
                        onDragCancel = {
                            if ((movingNode || state.touchpadMoveMode) && state.session.history.isGestureOpen) {
                                state.session.endGesture()
                                state.changed()
                            }
                            movingNode = false
                        },
                        onDrag = { change, amount ->
                            change.consume()
                            val dx = amount.x * state.pathTouchSensitivity / state.viewScale.coerceAtLeast(0.05f)
                            val dy = amount.y * state.pathTouchSensitivity / state.viewScale.coerceAtLeast(0.05f)
                            if (state.touchpadMoveMode) {
                                if (state.session.selection.isNotEmpty()) {
                                    state.session.dragBy(dx.toDouble(), dy.toDouble())
                                    state.changed()
                                }
                            } else if (movingNode) {
                                moveSelectedPathNode(state, dx.toDouble(), dy.toDouble())
                            } else {
                                movePathTouchCursor(state, dx, dy)
                            }
                        },
                    )
                }
                .pointerInput(state.tool) {
                    detectTapGestures { pathTouchTap(state) }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (fa) "برای حرکت، انگشت را روی سطح بکشید  ·  برای اجرا، لمس کنید"
                else "Slide to move the on-canvas cursor · tap to apply",
                color = StudioColors.TextMuted,
                fontSize = 10.sp,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (fa) "دقت" else "Precision", color = StudioColors.TextMuted, fontSize = 10.sp)
            Slider(
                value = state.pathTouchSensitivity,
                onValueChange = { state.pathTouchSensitivity = it },
                valueRange = 0.15f..2.5f,
                modifier = Modifier.weight(1f).height(25.dp).padding(horizontal = 8.dp),
            )
            Text("${"%.2f".format(state.pathTouchSensitivity)}×", color = StudioColors.Accent, fontSize = 10.sp)
        }

    }
}

@Composable
internal fun PathTouchpadWindow(
    state: EditorState,
    dockTop: androidx.compose.ui.unit.Dp,
    dockHeight: androidx.compose.ui.unit.Dp,
) {
    val fa = state.isFa
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            var measuredWindow by remember { mutableStateOf(IntSize.Zero) }
            val maxLeft = (constraints.maxWidth - measuredWindow.width).coerceAtLeast(0)
            val maxTop = (constraints.maxHeight - measuredWindow.height).coerceAtLeast(0)
            val baseLeft = ((constraints.maxWidth - measuredWindow.width) / 2).coerceAtLeast(0)
            val density = LocalDensity.current
            val dockTopPx = with(density) { dockTop.roundToPx() }
            val dockHeightPx = with(density) { dockHeight.roundToPx() }
            val baseTop = (dockTopPx + (dockHeightPx - measuredWindow.height) / 2).coerceIn(0, maxTop)
            val left = (baseLeft + state.touchpadWindowOffset.x.toInt()).coerceIn(0, maxLeft)
            val top = (baseTop + state.touchpadWindowOffset.y.toInt()).coerceIn(0, maxTop)
            Column(
                Modifier.absoluteOffset { androidx.compose.ui.unit.IntOffset(left, top) }
                    .onSizeChanged { measuredWindow = it }
                    .width(280.dp.coerceAtMost(maxWidth - 16.dp))
                    .zIndex(1200f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(StudioColors.Panel.copy(alpha = 0.99f))
                    .border(1.dp, StudioColors.Accent.copy(alpha = 0.55f), RoundedCornerShape(14.dp)),
            ) {
                Row(
                    Modifier.fillMaxWidth()
                        .pointerInput(maxLeft, maxTop) {
                            detectDragGestures { change, amount ->
                                change.consume()
                                state.touchpadWindowOffset = Offset(
                                    (state.touchpadWindowOffset.x + amount.x).coerceIn(-baseLeft.toFloat(), (maxLeft - baseLeft).toFloat()),
                                    (state.touchpadWindowOffset.y + amount.y).coerceIn(-baseTop.toFloat(), (maxTop - baseTop).toFloat()),
                                )
                            }
                        }
                        .background(StudioColors.PanelRaised)
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(if (fa) "تاچ‌پد · پنجرهٔ جدا" else "Touchpad · floating panel", color = StudioColors.TextPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    SmallButton(
                        if (state.touchpadMoveMode) (if (fa) "حرکت ✓" else "Move ✓") else (if (fa) "حرکت" else "Move"),
                        { state.touchpadMoveMode = !state.touchpadMoveMode },
                        primary = state.touchpadMoveMode,
                    )
                    IconBtn(Ic.Close, { state.touchpadWindowOpen = false }, size = 30.dp, iconSize = 16.dp)
                }
                PathTouchpad(state, Modifier.fillMaxWidth(), showHeader = false)
            }
        }
    }
}

private fun movePathTouchCursor(state: EditorState, dx: Float, dy: Float) {
    val next = state.pathTouchCursor + Offset(dx, dy)
    state.pathTouchCursor = Offset(
        next.x.coerceIn(0f, state.session.doc.width.toFloat()),
        next.y.coerceIn(0f, state.session.doc.height.toFloat()),
    )
    state.changed()
}

private fun moveSelectedPathNode(state: EditorState, dx: Double, dy: Double) {
    val ref = state.session.pathShape() ?: return
    val b = state.session.pathBezier(ref) ?: return
    val index = state.nodeIndex
    if (index !in 0 until b.count) return
    val inverse = state.session.pathToDoc(ref).inverse() ?: return
    val isHandle = state.pathTouchHandleMode != 0
    val isOut = state.pathTouchHandleMode == 1
    val x = b.v[2 * index] + if (isHandle && isOut) b.outT[2 * index] else if (isHandle) b.inT[2 * index] else 0.0
    val y = b.v[2 * index + 1] + if (isHandle && isOut) b.outT[2 * index + 1] else if (isHandle) b.inT[2 * index + 1] else 0.0
    val matrix = state.session.pathToDoc(ref)
    val docX = matrix.mapX(x, y)
    val docY = matrix.mapY(x, y)
    val nextX = inverse.mapX(docX + dx, docY + dy)
    val nextY = inverse.mapY(docX + dx, docY + dy)
    val updated = if (isHandle) PathOps.moveHandle(b, index, isOut, nextX, nextY) else PathOps.moveVertex(b, index, nextX, nextY)
    state.session.writePath(ref, updated)
    state.pathTouchCursor = Offset((state.pathTouchCursor.x + dx.toFloat()).coerceIn(0f, state.session.doc.width.toFloat()), (state.pathTouchCursor.y + dy.toFloat()).coerceIn(0f, state.session.doc.height.toFloat()))
    state.changed()
}

private fun pathTouchTap(state: EditorState) {
    val point = state.pathTouchCursor
    when (state.tool) {
        Tool.NODE -> {
            val ref = state.session.pathShape()
            val b = ref?.let { state.session.pathBezier(it) }
            val inverse = ref?.let { state.session.pathToDoc(it).inverse() }
            if (ref != null && b != null && inverse != null) {
                val x = inverse.mapX(point.x.toDouble(), point.y.toDouble())
                val y = inverse.mapY(point.x.toDouble(), point.y.toDouble())
                val scale = sqrt(kotlin.math.abs(state.session.pathToDoc(ref).determinant)).coerceAtLeast(1e-6)
                val hit = PathOps.hit(b, x, y, 18.0 / state.viewScale.coerceAtLeast(0.05f) / scale, state.nodeIndex)
                state.nodeIndex = when (hit?.type) {
                    PathOps.HitType.VERTEX -> { state.pathTouchHandleMode = 0; hit.index }
                    PathOps.HitType.OUT_HANDLE -> { state.pathTouchHandleMode = 1; hit.index }
                    PathOps.HitType.IN_HANDLE -> { state.pathTouchHandleMode = 2; hit.index }
                    PathOps.HitType.SEGMENT -> {
                        if (state.session.structuralPathEdit(ref, "Add node") { PathOps.insert(it, hit.index, hit.t) }) hit.index + 1 else state.nodeIndex
                    }
                    null -> state.nodeIndex
                }
                state.changed()
            } else {
                state.message = if (state.isFa) "ابتدا یک مسیر قابل ویرایش انتخاب کنید." else "Select an editable path first."
            }
        }
        Tool.PEN -> {
            val current = state.penPath ?: Bezier(false, DoubleArray(0), DoubleArray(0), DoubleArray(0))
            val first = if (current.count > 0) state.toScreen(current.v[0], current.v[1]) else null
            val target = state.toScreen(point.x.toDouble(), point.y.toDouble())
            if (first != null && current.count >= 3 && hypot((first.x - target.x).toDouble(), (first.y - target.y).toDouble()) <= 22f) {
                state.session.addFreeform(PathOps.setClosed(current, true))
                state.penPath = null
                state.tool = Tool.SELECT
            } else {
                state.penPath = PathOps.append(current, point.x.toDouble(), point.y.toDouble())
            }
            state.changed()
        }
        Tool.ADD_NODE, Tool.DELETE_NODE, Tool.SMOOTH_NODE, Tool.CORNER_NODE ->
            applyPathPointTool(state, state.tool, point, 22f)
        Tool.LINE -> {
            val start = state.pathTouchLineStart
            if (start == null) {
                state.pathTouchLineStart = point
                state.message = if (state.isFa) "نقطهٔ شروع ثبت شد؛ انتهای خط را مشخص کنید." else "Start set. Tap the end point."
            } else {
                if (hypot((point.x - start.x).toDouble(), (point.y - start.y).toDouble()) >= 1.0) {
                    state.act {
                        addFreeform(
                            Bezier(
                                false,
                                doubleArrayOf(start.x.toDouble(), start.y.toDouble(), point.x.toDouble(), point.y.toDouble()),
                                DoubleArray(4),
                                DoubleArray(4),
                            ),
                            filled = false,
                        )
                    }
                }
                state.pathTouchLineStart = null
            }
        }
        else -> Unit
    }
}

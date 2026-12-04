package ir.sina.tgsstudio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class Ic {
    Back, Play, Pause, Prev, Next, Loop, Eye, EyeOff, Lock, Unlock, Undo, Redo, Save, Export, More, Preview,
    Select, Hand, Pen, Node, AddNode, DeleteNode, SmoothNode, CornerNode, Line, RoundedRect, Arc, Spiral, Rect, Ellipse, Star, Polygon, Text, Svg, Layers, Props, Timeline, Add,
    Close, Plus, Minus, Trash, Copy, Group, Ungroup, Up, Down, Check, Solo, Diamond, Folder, Shape, NullLayer, Precomp, Fit, Split,
    Chevron, ChevronDown, Settings, Info, Path, Key, Link, Draw, Eraser, Effects, Tools, Home, AudioWave, Video,
    CapButt, CapRound, CapSquare, JoinMiter, JoinRound, JoinBevel, AlignCenter, AlignInside, AlignOutside, AlignLeft, AlignRight, AlignTop, AlignBottom, AlignVerticalCenter, DistributeH, DistributeV, DashLine, SolidLine,
}

/** Icons are drawn on a 24-unit grid so the whole set shares one stroke style. */
@Composable
fun Icon(ic: Ic, tint: Color, size: Dp = 22.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val u = this.size.minDimension / 24f
        drawIcon(ic, tint, u)
    }
}

private fun DrawScope.drawIcon(ic: Ic, c: Color, u: Float) {
    val st = Stroke(width = 2.0f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun p(x: Float, y: Float) = Offset(x * u, y * u)
    fun line(x0: Float, y0: Float, x1: Float, y1: Float) = drawLine(c, p(x0, y0), p(x1, y1), 2.0f * u, StrokeCap.Round)
    fun path(build: Path.() -> Unit, fill: Boolean = false) = drawPath(Path().apply(build), c, style = if (fill) androidx.compose.ui.graphics.drawscope.Fill else st)
    fun Path.m(x: Float, y: Float) = moveTo(x * u, y * u)
    fun Path.l(x: Float, y: Float) = lineTo(x * u, y * u)
    fun Path.cubic(a: Float, b: Float, cx: Float, d: Float, e: Float, f: Float) = cubicTo(a * u, b * u, cx * u, d * u, e * u, f * u)
    fun circle(x: Float, y: Float, r: Float, fill: Boolean = false) = drawCircle(c, r * u, p(x, y), style = if (fill) androidx.compose.ui.graphics.drawscope.Fill else st)
    fun rect(x: Float, y: Float, w: Float, h: Float, fill: Boolean = false) =
        drawRect(c, p(x, y), Size(w * u, h * u), style = if (fill) androidx.compose.ui.graphics.drawscope.Fill else st)

    when (ic) {
        Ic.Back -> { line(15f, 5f, 8f, 12f); line(8f, 12f, 15f, 19f) }
        Ic.Play -> path({ m(8f, 5f); l(19f, 12f); l(8f, 19f); close() }, fill = true)
        Ic.Pause -> { rect(6f, 5f, 4f, 14f, true); rect(14f, 5f, 4f, 14f, true) }
        Ic.Prev -> { rect(5f, 5f, 2.5f, 14f, true); path({ m(19f, 5f); l(9f, 12f); l(19f, 19f); close() }, fill = true) }
        Ic.Next -> { rect(16.5f, 5f, 2.5f, 14f, true); path({ m(5f, 5f); l(15f, 12f); l(5f, 19f); close() }, fill = true) }
        Ic.Loop -> { path({ m(5f, 12f); cubic(5f, 8f, 8f, 6f, 12f, 6f); l(18f, 6f) }); path({ m(15f, 3f); l(18f, 6f); l(15f, 9f) })
            path({ m(19f, 12f); cubic(19f, 16f, 16f, 18f, 12f, 18f); l(6f, 18f) }); path({ m(9f, 15f); l(6f, 18f); l(9f, 21f) }) }
        Ic.Eye -> { path({ m(2f, 12f); cubic(5f, 6f, 9f, 5f, 12f, 5f); cubic(15f, 5f, 19f, 6f, 22f, 12f); cubic(19f, 18f, 15f, 19f, 12f, 19f); cubic(9f, 19f, 5f, 18f, 2f, 12f) }); circle(12f, 12f, 3f) }
        Ic.EyeOff -> { path({ m(2f, 12f); cubic(5f, 6f, 9f, 5f, 12f, 5f); cubic(15f, 5f, 19f, 6f, 22f, 12f); cubic(19f, 18f, 15f, 19f, 12f, 19f); cubic(9f, 19f, 5f, 18f, 2f, 12f) }); line(4f, 20f, 20f, 4f) }
        Ic.Lock -> { rect(5f, 11f, 14f, 10f); path({ m(8f, 11f); l(8f, 8f); cubic(8f, 2f, 16f, 2f, 16f, 8f); l(16f, 11f) }) }
        Ic.Unlock -> { rect(5f, 11f, 14f, 10f); path({ m(8f, 11f); l(8f, 8f); cubic(8f, 2f, 16f, 2f, 16f, 6f) }) }
        Ic.Undo -> { path({ m(9f, 6f); l(4f, 11f); l(9f, 16f) }); path({ m(4f, 11f); l(14f, 11f); cubic(19f, 11f, 20f, 18f, 14f, 18f); l(10f, 18f) }) }
        Ic.Redo -> { path({ m(15f, 6f); l(20f, 11f); l(15f, 16f) }); path({ m(20f, 11f); l(10f, 11f); cubic(5f, 11f, 4f, 18f, 10f, 18f); l(14f, 18f) }) }
        Ic.Save -> { path({ m(5f, 4f); l(16f, 4f); l(20f, 8f); l(20f, 20f); l(5f, 20f); close() }); rect(8f, 4f, 7f, 5f); rect(8f, 13f, 8f, 7f) }
        Ic.Export -> { line(12f, 15f, 12f, 4f); path({ m(8f, 8f); l(12f, 4f); l(16f, 8f) }); path({ m(5f, 13f); l(5f, 20f); l(19f, 20f); l(19f, 13f) }) }
        Ic.More -> { circle(12f, 5f, 1.6f, true); circle(12f, 12f, 1.6f, true); circle(12f, 19f, 1.6f, true) }
        Ic.Preview -> { path({ m(7f, 5f); l(19f, 12f); l(7f, 19f); close() }); }
        Ic.Select -> path({ m(6f, 3f); l(6f, 19f); l(10f, 15f); l(13f, 21f); l(15.5f, 20f); l(12.5f, 14f); l(18f, 14f); close() })
        Ic.Hand -> { path({ m(8f, 13f); l(8f, 6f); cubic(8f, 4f, 11f, 4f, 11f, 6f); l(11f, 11f); l(11f, 4f); cubic(11f, 2f, 14f, 2f, 14f, 4f); l(14f, 11f); l(14f, 6f); cubic(14f, 4.5f, 17f, 4.5f, 17f, 6f); l(17f, 14f); cubic(17f, 19f, 14f, 21f, 12f, 21f); cubic(9f, 21f, 7f, 18f, 5f, 15f); cubic(4f, 13f, 6.5f, 12f, 8f, 13f) }) }
        Ic.Pen -> { path({ m(4f, 20f); l(5f, 15f); l(16f, 4f); l(20f, 8f); l(9f, 19f); close() }); line(13f, 7f, 17f, 11f) }
        Ic.Node -> { path({ m(4f, 18f); cubic(6f, 6f, 14f, 6f, 20f, 8f) }); rect(2.5f, 16.5f, 3.5f, 3.5f, true); rect(18.5f, 6f, 3.5f, 3.5f, true) }
        Ic.AddNode -> { path({ m(4f, 18f); cubic(6f, 6f, 14f, 6f, 20f, 8f) }); circle(4f, 18f, 2.5f); circle(20f, 8f, 2.5f); line(12f, 3f, 12f, 9f); line(9f, 6f, 15f, 6f) }
        Ic.DeleteNode -> { path({ m(4f, 18f); cubic(6f, 6f, 14f, 6f, 20f, 8f) }); circle(4f, 18f, 2.5f); circle(20f, 8f, 2.5f); line(9f, 6f, 15f, 6f) }
        Ic.SmoothNode -> { path({ m(3f, 16f); cubic(7f, 5f, 17f, 5f, 21f, 16f) }); circle(3f, 16f, 2f, true); circle(21f, 16f, 2f, true); line(12f, 4f, 12f, 9f); circle(12f, 4f, 1.5f, true) }
        Ic.CornerNode -> { path({ m(4f, 19f); l(4f, 9f); l(14f, 9f); l(20f, 3f) }); circle(4f, 19f, 2f, true); circle(4f, 9f, 2f, true); circle(14f, 9f, 2f, true) }
        Ic.Line -> { line(5f, 19f, 19f, 5f); circle(5f, 19f, 1.7f, true); circle(19f, 5f, 1.7f, true) }
        Ic.RoundedRect -> { path({ m(8f, 4f); l(16f, 4f); cubic(19f, 4f, 20f, 5f, 20f, 8f); l(20f, 16f); cubic(20f, 19f, 19f, 20f, 16f, 20f); l(8f, 20f); cubic(5f, 20f, 4f, 19f, 4f, 16f); l(4f, 8f); cubic(4f, 5f, 5f, 4f, 8f, 4f) }) }
        Ic.Arc -> { path({ m(4f, 19f); cubic(4f, 5f, 20f, 5f, 20f, 19f) }); circle(4f, 19f, 1.5f, true); circle(20f, 19f, 1.5f, true) }
        Ic.Spiral -> path({ m(12f, 12f); cubic(17f, 12f, 17f, 17f, 12f, 17f); cubic(6f, 17f, 6f, 7f, 13f, 7f); cubic(22f, 7f, 22f, 22f, 11f, 22f) })
        Ic.Rect -> rect(4f, 6f, 16f, 12f)
        Ic.Ellipse -> circle(12f, 12f, 8f)
        Ic.Star -> path({ m(12f, 3f); l(14.6f, 9f); l(21f, 9.5f); l(16f, 13.8f); l(17.7f, 20.3f); l(12f, 16.8f); l(6.3f, 20.3f); l(8f, 13.8f); l(3f, 9.5f); l(9.4f, 9f); close() })
        Ic.Polygon -> path({ m(12f, 3f); l(19f, 7f); l(19f, 17f); l(12f, 21f); l(5f, 17f); l(5f, 7f); close() })
        Ic.Text -> { line(5f, 6f, 19f, 6f); line(12f, 6f, 12f, 19f); line(9f, 19f, 15f, 19f) }
        Ic.Svg -> { rect(4f, 4f, 16f, 16f); path({ m(7f, 15f); cubic(9f, 7f, 14f, 7f, 17f, 15f) }) }
        Ic.Layers -> { path({ m(12f, 3f); l(21f, 8f); l(12f, 13f); l(3f, 8f); close() }); path({ m(3f, 12f); l(12f, 17f); l(21f, 12f) }); path({ m(3f, 16f); l(12f, 21f); l(21f, 16f) }) }
        Ic.Props -> { line(4f, 7f, 20f, 7f); line(4f, 17f, 20f, 17f); circle(9f, 7f, 2.2f); circle(15f, 17f, 2.2f) }
        Ic.Timeline -> { circle(12f, 12f, 8.5f); line(12f, 7f, 12f, 12f); line(12f, 12f, 16f, 14f) }
        Ic.Add -> { rect(4f, 4f, 16f, 16f); line(12f, 8f, 12f, 16f); line(8f, 12f, 16f, 12f) }
        Ic.Close -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
        Ic.Plus -> { line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f) }
        Ic.Minus -> line(5f, 12f, 19f, 12f)
        Ic.Split -> { line(5f, 6f, 19f, 6f); line(5f, 18f, 19f, 18f); line(12f, 3f, 12f, 9f); line(12f, 15f, 12f, 21f); line(9f, 12f, 15f, 12f) }
        Ic.Trash -> { line(4f, 7f, 20f, 7f); path({ m(6f, 7f); l(7f, 20f); l(17f, 20f); l(18f, 7f) }); path({ m(9f, 7f); l(9f, 4f); l(15f, 4f); l(15f, 7f) }) }
        Ic.Copy -> { rect(8f, 8f, 12f, 12f); path({ m(16f, 8f); l(16f, 4f); l(4f, 4f); l(4f, 16f); l(8f, 16f) }) }
        Ic.Group -> { rect(3f, 3f, 9f, 9f); rect(12f, 12f, 9f, 9f) }
        Ic.Ungroup -> { rect(3f, 3f, 9f, 9f); rect(12f, 12f, 9f, 9f); line(12f, 12f, 12f, 12f) }
        Ic.Up -> { path({ m(6f, 15f); l(12f, 8f); l(18f, 15f) }) }
        Ic.Down -> { path({ m(6f, 9f); l(12f, 16f); l(18f, 9f) }) }
        Ic.Check -> path({ m(5f, 13f); l(10f, 18f); l(19f, 7f) })
        Ic.Solo -> { circle(12f, 12f, 8f); circle(12f, 12f, 3f, true) }
        Ic.Diamond -> path({ m(12f, 3f); l(21f, 12f); l(12f, 21f); l(3f, 12f); close() }, fill = true)
        Ic.Folder -> path({ m(3f, 7f); l(10f, 7f); l(12f, 9f); l(21f, 9f); l(21f, 19f); l(3f, 19f); close() })
        Ic.Shape -> { circle(9f, 9f, 5f); rect(11f, 11f, 9f, 9f) }
        Ic.NullLayer -> { line(12f, 4f, 12f, 20f); line(4f, 12f, 20f, 12f); circle(12f, 12f, 3f) }
        Ic.Precomp -> { rect(4f, 7f, 13f, 13f); path({ m(8f, 7f); l(8f, 4f); l(20f, 4f); l(20f, 16f); l(17f, 16f) }) }
        Ic.Fit -> { path({ m(4f, 9f); l(4f, 4f); l(9f, 4f) }); path({ m(15f, 4f); l(20f, 4f); l(20f, 9f) }); path({ m(20f, 15f); l(20f, 20f); l(15f, 20f) }); path({ m(9f, 20f); l(4f, 20f); l(4f, 15f) }) }
        Ic.Chevron -> path({ m(9f, 6f); l(15f, 12f); l(9f, 18f) })
        Ic.ChevronDown -> path({ m(6f, 9f); l(12f, 15f); l(18f, 9f) })
        Ic.Settings -> { circle(12f, 12f, 3.2f); circle(12f, 12f, 8f) }
        Ic.Info -> { circle(12f, 12f, 9f); line(12f, 11f, 12f, 17f); circle(12f, 7.5f, 0.6f, true) }
        Ic.Path -> { path({ m(4f, 18f); cubic(8f, 4f, 16f, 4f, 20f, 18f) }); circle(4f, 18f, 1.8f, true); circle(20f, 18f, 1.8f, true) }
        Ic.Key -> path({ m(12f, 4f); l(19f, 12f); l(12f, 20f); l(5f, 12f); close() })
        Ic.Link -> { rect(3f, 9f, 11f, 6f); rect(10f, 9f, 11f, 6f) }
        Ic.Draw -> { path({ m(4f, 18f); cubic(7f, 6f, 10f, 22f, 13f, 12f); cubic(15f, 8f, 17f, 8f, 20f, 6f) }); circle(20f, 6f, 1.4f, true) }
        Ic.Eraser -> { path({ m(4f, 16f); l(11f, 5f); l(20f, 10f); l(13f, 21f); close() }); line(8f, 13f, 16f, 18f) }
        Ic.Effects -> path({ m(12f, 3f); l(14f, 10f); l(21f, 12f); l(14f, 14f); l(12f, 21f); l(10f, 14f); l(3f, 12f); l(10f, 10f); close() })
        Ic.Tools -> { line(4f, 6f, 20f, 6f); line(4f, 12f, 20f, 12f); line(4f, 18f, 20f, 18f); circle(9f, 6f, 2f, true); circle(15f, 12f, 2f, true); circle(7f, 18f, 2f, true) }
        Ic.Home -> path({ m(3f, 11f); l(12f, 3f); l(21f, 11f); m(6f, 9f); l(6f, 20f); l(18f, 20f); l(18f, 9f); m(10f, 20f); l(10f, 14f); l(14f, 14f); l(14f, 20f) })
        Ic.AudioWave -> path({ m(2f, 12f); l(5f, 12f); l(7f, 7f); l(9f, 17f); l(12f, 4f); l(15f, 20f); l(17f, 9f); l(19f, 14f); l(22f, 14f) })
        Ic.CapButt -> { line(4f, 12f, 20f, 12f); line(4f, 7f, 4f, 17f); line(20f, 7f, 20f, 17f) }
        Ic.CapRound -> { line(4f, 12f, 20f, 12f); circle(4f, 12f, 5f); circle(20f, 12f, 5f) }
        Ic.CapSquare -> { line(4f, 12f, 20f, 12f); rect(2f, 7f, 4f, 10f, true); rect(18f, 7f, 4f, 10f, true) }
        Ic.JoinMiter -> path({ m(4f, 19f); l(12f, 5f); l(20f, 19f) })
        Ic.JoinRound -> path({ m(4f, 19f); l(9f, 10f); cubic(11f, 7f, 13f, 7f, 15f, 10f); l(20f, 19f) })
        Ic.JoinBevel -> path({ m(4f, 19f); l(9f, 10f); l(15f, 10f); l(20f, 19f) })
        Ic.AlignCenter -> { rect(5f, 5f, 14f, 14f); line(2f, 12f, 22f, 12f) }
        Ic.AlignInside -> { rect(5f, 5f, 14f, 14f); line(7f, 8f, 17f, 8f); line(7f, 12f, 17f, 12f); line(7f, 16f, 17f, 16f) }
        Ic.AlignOutside -> { rect(5f, 5f, 14f, 14f); line(2f, 3f, 22f, 3f); line(2f, 21f, 22f, 21f) }
        Ic.AlignLeft -> { rect(8f, 5f, 12f, 5f); rect(8f, 14f, 8f, 5f); line(3f, 3f, 3f, 21f) }
        Ic.AlignRight -> { rect(4f, 5f, 12f, 5f); rect(8f, 14f, 8f, 5f); line(21f, 3f, 21f, 21f) }
        Ic.AlignTop -> { rect(5f, 8f, 5f, 12f); rect(14f, 8f, 5f, 8f); line(3f, 3f, 21f, 3f) }
        Ic.AlignBottom -> { rect(5f, 4f, 5f, 12f); rect(14f, 8f, 5f, 8f); line(3f, 21f, 21f, 21f) }
        Ic.AlignVerticalCenter -> { rect(5f, 4f, 5f, 7f); rect(14f, 13f, 5f, 7f); line(3f, 12f, 21f, 12f) }
        Ic.DistributeH -> { rect(3f, 7f, 4f, 10f); rect(10f, 7f, 4f, 10f); rect(17f, 7f, 4f, 10f); line(7f, 4f, 7f, 20f); line(17f, 4f, 17f, 20f) }
        Ic.DistributeV -> { rect(7f, 3f, 10f, 4f); rect(7f, 10f, 10f, 4f); rect(7f, 17f, 10f, 4f); line(4f, 7f, 20f, 7f); line(4f, 17f, 20f, 17f) }
        Ic.DashLine -> { line(2f, 12f, 6f, 12f); line(9f, 12f, 13f, 12f); line(16f, 12f, 22f, 12f) }
        Ic.SolidLine -> line(2f, 12f, 22f, 12f)
        Ic.Video -> { rect(3f, 6f, 13f, 12f); path({ m(16f, 10f); l(21f, 7f); l(21f, 17f); l(16f, 14f) }) }
    }
}

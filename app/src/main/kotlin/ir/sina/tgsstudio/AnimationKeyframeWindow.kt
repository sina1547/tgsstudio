package ir.sina.tgsstudio

import ir.sina.tgsstudio.document.json.*
import ir.sina.tgsstudio.renderer.Bezier
import ir.sina.tgsstudio.renderer.PropEval
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Clips animated properties to the visible layer interval without clamping their values.
 * Boundary keys are sampled from the original Lottie curve; temporal and spatial Beziers
 * are split so a layer that begins or ends inside a segment keeps the same trajectory.
 */
internal object AnimationKeyframeWindow {
    private data class Point(val x: Double, val y: Double)
    private data class TemporalCut(
        val progress: Double,
        val prefixOut: Point,
        val prefixIn: Point,
        val suffixOut: Point,
        val suffixIn: Point,
        val hold: Boolean,
    )

    fun forLayer(
        prop: JsonObj,
        ip: Double,
        op: Double,
        preserveSpatial: Boolean = false,
    ): List<JsonObj> {
        val all = (prop["k"] as? JsonArr)?.items?.filterIsInstance<JsonObj>()
            ?.filter { it.has("t") }?.sortedBy { it.double("t") ?: 0.0 }.orEmpty()
        if (all.isEmpty()) return emptyList()

        val exactStart = all.any { abs((it.double("t") ?: 0.0) - ip) < 1e-8 }
        val result = if (exactStart) {
            all.filter { (it.double("t") ?: 0.0) in ip..op }
                .mapTo(mutableListOf()) { it.deepCopy() as JsonObj }
        } else {
            val previous = all.lastOrNull { (it.double("t") ?: 0.0) < ip }
            val next = all.firstOrNull { (it.double("t") ?: 0.0) > ip }
            val sampled = sample(prop, ip, next ?: previous)
            val boundary = JsonObj(linkedMapOf(
                "t" to JsonNum(ip),
                "s" to jsonArray(sampled),
            ))
            if (previous != null && next != null) {
                val previousTime = previous.double("t") ?: ip
                val nextTime = next.double("t") ?: ip
                val fraction = if (nextTime > previousTime) ((ip - previousTime) / (nextTime - previousTime)).coerceIn(0.0, 1.0) else 0.0
                applySuffix(boundary, previous, next, fraction, preserveSpatial)
            } else if (previous?.int("h") == 1) {
                boundary["h"] = JsonNum(1)
            }
            if (next != null) next["s"]?.let { boundary["e"] = it.deepCopy() }
            mutableListOf(boundary).apply {
                addAll(all.filter { (it.double("t") ?: 0.0) > ip && (it.double("t") ?: 0.0) <= op }
                    .map { it.deepCopy() as JsonObj })
            }
        }

        val exactEnd = all.any { abs((it.double("t") ?: 0.0) - op) < 1e-8 }
        val nextAfterEnd = all.firstOrNull { (it.double("t") ?: 0.0) > op }
        val previousAtEnd = result.lastOrNull()
        if (!exactEnd && nextAfterEnd != null && previousAtEnd != null) {
            val previousTime = previousAtEnd.double("t") ?: op
            val nextTime = nextAfterEnd.double("t") ?: op
            if (previousTime < op && nextTime > previousTime) {
                val sampled = sample(prop, op, nextAfterEnd)
                val fraction = ((op - previousTime) / (nextTime - previousTime)).coerceIn(0.0, 1.0)
                val clipped = previousAtEnd.deepCopy() as JsonObj
                applyPrefix(clipped, nextAfterEnd, fraction, sampled, preserveSpatial)
                result[result.lastIndex] = clipped
                result += JsonObj(linkedMapOf(
                    "t" to JsonNum(op),
                    "s" to jsonArray(sampled),
                ))
            }
        }
        return result
    }

    private fun sample(prop: JsonObj, frame: Double, fallback: JsonObj?): DoubleArray =
        PropEval.values(prop, frame) ?: numbers(fallback?.get("s")) ?: doubleArrayOf()

    /** Clips animated Bézier paths using the renderer's path evaluator, not numeric-array sampling. */
    fun forPathLayer(prop: JsonObj, ip: Double, op: Double): List<JsonObj> {
        val all = (prop["k"] as? JsonArr)?.items?.filterIsInstance<JsonObj>()
            ?.filter { it.has("t") }?.sortedBy { it.double("t") ?: 0.0 }.orEmpty()
        if (all.isEmpty()) return emptyList()

        fun pathArray(frame: Double): JsonArr? =
            PropEval.path(prop, frame)?.let { path -> JsonArr(mutableListOf<JsonValue>(pathJson(path))) }

        val exactStart = all.any { abs((it.double("t") ?: 0.0) - ip) < 1e-8 }
        val result = if (exactStart) {
            all.filter { (it.double("t") ?: 0.0) in ip..op }
                .mapTo(mutableListOf()) { it.deepCopy() as JsonObj }
        } else {
            val previous = all.lastOrNull { (it.double("t") ?: 0.0) < ip }
            val next = all.firstOrNull { (it.double("t") ?: 0.0) > ip }
            val sampled = pathArray(ip) ?: return emptyList()
            val boundary = JsonObj(linkedMapOf(
                "t" to JsonNum(ip),
                "s" to sampled,
            ))
            if (previous != null && next != null) {
                val previousTime = previous.double("t") ?: ip
                val nextTime = next.double("t") ?: ip
                val fraction = if (nextTime > previousTime) ((ip - previousTime) / (nextTime - previousTime)).coerceIn(0.0, 1.0) else 0.0
                if (previous.int("h") == 1) boundary["h"] = JsonNum(1)
                else if (previous.obj("o") != null && previous.obj("i") != null) {
                    val cut = splitTemporal(previous, fraction)
                    setEasing(boundary, cut.suffixOut, cut.suffixIn)
                }
            } else if (previous?.int("h") == 1) {
                boundary["h"] = JsonNum(1)
            }
            mutableListOf(boundary).apply {
                addAll(all.filter { (it.double("t") ?: 0.0) > ip && (it.double("t") ?: 0.0) <= op }
                    .map { it.deepCopy() as JsonObj })
            }
        }

        val exactEnd = all.any { abs((it.double("t") ?: 0.0) - op) < 1e-8 }
        val nextAfterEnd = all.firstOrNull { (it.double("t") ?: 0.0) > op }
        val previousAtEnd = result.lastOrNull()
        if (!exactEnd && nextAfterEnd != null && previousAtEnd != null) {
            val previousTime = previousAtEnd.double("t") ?: op
            val nextTime = nextAfterEnd.double("t") ?: op
            if (previousTime < op && nextTime > previousTime) {
                val sampled = pathArray(op) ?: return result
                val fraction = ((op - previousTime) / (nextTime - previousTime)).coerceIn(0.0, 1.0)
                if (previousAtEnd.int("h") != 1 && previousAtEnd.obj("o") != null && previousAtEnd.obj("i") != null) {
                    val cut = splitTemporal(previousAtEnd, fraction)
                    setEasing(previousAtEnd, cut.prefixOut, cut.prefixIn)
                }
                previousAtEnd["e"] = sampled.deepCopy()
                result += JsonObj(linkedMapOf(
                    "t" to JsonNum(op),
                    "s" to sampled,
                ))
            }
        }
        return result
    }

    private fun pathJson(path: Bezier): JsonObj {
        fun pairs(values: DoubleArray): JsonArr {
            val out = mutableListOf<JsonValue>()
            var index = 0
            while (index + 1 < values.size) {
                out += JsonArr(mutableListOf<JsonValue>(JsonNum(values[index]), JsonNum(values[index + 1])))
                index += 2
            }
            return JsonArr(out)
        }
        return JsonObj(linkedMapOf(
            "c" to JsonBool(path.closed),
            "v" to pairs(path.v),
            "i" to pairs(path.inT),
            "o" to pairs(path.outT),
        ))
    }

    private fun applySuffix(
        boundary: JsonObj,
        previous: JsonObj,
        next: JsonObj,
        fraction: Double,
        preserveSpatial: Boolean,
    ) {
        if (previous.int("h") == 1) {
            boundary["h"] = JsonNum(1)
            next["s"]?.let { boundary["e"] = it.deepCopy() }
            return
        }
        val cut = splitTemporal(previous, fraction)
        // Missing Lottie temporal handles mean linear interpolation. Do not serialize
        // synthetic cubic handles for that case: a 1,1,1,1 curve is degenerate.
        if (previous.obj("o") != null && previous.obj("i") != null) {
            setEasing(boundary, cut.suffixOut, cut.suffixIn)
        }
        if (preserveSpatial) {
            spatialCut(previous, next, cut.progress, suffix = true)?.let { (to, ti) ->
                boundary["to"] = jsonArray(to)
                boundary["ti"] = jsonArray(ti)
            }
        }
        next["s"]?.let { boundary["e"] = it.deepCopy() }
    }

    private fun applyPrefix(
        previous: JsonObj,
        next: JsonObj,
        fraction: Double,
        sampled: DoubleArray,
        preserveSpatial: Boolean,
    ) {
        if (previous.int("h") == 1) {
            previous["h"] = JsonNum(1)
            previous["e"] = jsonArray(sampled)
            return
        }
        val cut = splitTemporal(previous, fraction)
        if (previous.obj("o") != null && previous.obj("i") != null) {
            setEasing(previous, cut.prefixOut, cut.prefixIn)
        }
        if (preserveSpatial) {
            spatialCut(previous, next, cut.progress, suffix = false)?.let { (to, ti) ->
                previous["to"] = jsonArray(to)
                previous["ti"] = jsonArray(ti)
            }
        }
        previous["e"] = jsonArray(sampled)
    }

    private fun splitTemporal(frame: JsonObj, fraction: Double): TemporalCut {
        if (frame.int("h") == 1) {
            val zero = Point(0.0, 0.0)
            val one = Point(1.0, 1.0)
            return TemporalCut(0.0, zero, zero, zero, one, true)
        }
        val out = frame.obj("o")
        val incoming = frame.obj("i")
        val p0 = Point(0.0, 0.0)
        val p1 = if (out != null && incoming != null) Point(component(out, "x", 0.0), component(out, "y", 0.0)) else p0
        val p2 = if (out != null && incoming != null) Point(component(incoming, "x", 1.0), component(incoming, "y", 1.0)) else Point(1.0, 1.0)
        val p3 = Point(1.0, 1.0)
        var low = 0.0
        var high = 1.0
        repeat(32) {
            val mid = (low + high) / 2.0
            if (bezier(p0.x, p1.x, p2.x, p3.x, mid) < fraction) low = mid else high = mid
        }
        val u = (low + high) / 2.0
        val a = lerp(p0, p1, u)
        val b = lerp(p1, p2, u)
        val c = lerp(p2, p3, u)
        val d = lerp(a, b, u)
        val e = lerp(b, c, u)
        val f = lerp(d, e, u)
        return TemporalCut(
            progress = f.y,
            prefixOut = relative(a, p0, f),
            prefixIn = relative(d, p0, f),
            suffixOut = relative(e, f, p3),
            suffixIn = relative(c, f, p3),
            hold = false,
        )
    }

    private fun spatialCut(
        start: JsonObj,
        end: JsonObj,
        progress: Double,
        suffix: Boolean,
    ): Pair<DoubleArray, DoubleArray>? {
        val p0 = numbers(start["s"]) ?: return null
        val p3 = numbers(start["e"] ?: end["s"]) ?: return null
        val to = numbers(start["to"]) ?: return null
        val ti = numbers(start["ti"]) ?: return null
        val dimensions = min(min(p0.size, p3.size), min(to.size, ti.size))
        if (dimensions < 2) return null
        val startPoint = DoubleArray(dimensions) { p0[it] }
        val endPoint = DoubleArray(dimensions) { p3[it] }
        val control1 = DoubleArray(dimensions) { p0[it] + to[it] }
        val control2 = DoubleArray(dimensions) { p3[it] + ti[it] }
        val u = spatialParameter(startPoint, control1, control2, endPoint, progress)
        fun mix(a: DoubleArray, b: DoubleArray) = DoubleArray(dimensions) { a[it] + (b[it] - a[it]) * u }
        val a = mix(startPoint, control1)
        val b = mix(control1, control2)
        val c = mix(control2, endPoint)
        val d = mix(a, b)
        val e = mix(b, c)
        val f = mix(d, e)
        return if (suffix) {
            DoubleArray(dimensions) { e[it] - f[it] } to DoubleArray(dimensions) { c[it] - endPoint[it] }
        } else {
            DoubleArray(dimensions) { a[it] - startPoint[it] } to DoubleArray(dimensions) { d[it] - f[it] }
        }
    }

    /** Match PropEval's arc-length reparameterization before splitting spatial Beziers. */
    private fun spatialParameter(
        start: DoubleArray,
        control1: DoubleArray,
        control2: DoubleArray,
        end: DoubleArray,
        progress: Double,
    ): Double {
        val dimensions = min(start.size, end.size)
        fun at(u: Double) = DoubleArray(dimensions) { d ->
            val w = 1.0 - u
            w * w * w * start[d] + 3.0 * w * w * u * control1[d] +
                3.0 * w * u * u * control2[d] + u * u * u * end[d]
        }
        val steps = 32
        val cumulative = DoubleArray(steps + 1)
        var previous = at(0.0)
        for (i in 1..steps) {
            val current = at(i.toDouble() / steps)
            var squared = 0.0
            for (d in 0 until dimensions) {
                val delta = current[d] - previous[d]
                squared += delta * delta
            }
            cumulative[i] = cumulative[i - 1] + sqrt(squared)
            previous = current
        }
        val total = cumulative[steps]
        if (total <= 0.0) return 0.0
        val target = progress.coerceIn(0.0, 1.0) * total
        var index = 1
        while (index < steps && cumulative[index] < target) index++
        val span = cumulative[index] - cumulative[index - 1]
        val fraction = if (span > 0.0) (target - cumulative[index - 1]) / span else 0.0
        return (index - 1 + fraction) / steps
    }

    private fun setEasing(frame: JsonObj, out: Point, incoming: Point) {
        frame["o"] = JsonObj(linkedMapOf(
            "x" to jsonArray(doubleArrayOf(out.x)),
            "y" to jsonArray(doubleArrayOf(out.y)),
        ))
        frame["i"] = JsonObj(linkedMapOf(
            "x" to jsonArray(doubleArrayOf(incoming.x)),
            "y" to jsonArray(doubleArrayOf(incoming.y)),
        ))
    }

    private fun component(obj: JsonObj, key: String, fallback: Double): Double = when (val value = obj[key]) {
        is JsonNum -> value.value.toDouble()
        is JsonArr -> (value.items.firstOrNull() as? JsonNum)?.value?.toDouble() ?: fallback
        else -> fallback
    }

    private fun numbers(value: JsonValue?): DoubleArray? = when (value) {
        is JsonNum -> doubleArrayOf(value.value.toDouble())
        is JsonArr -> if (value.items.all { it is JsonNum }) {
            DoubleArray(value.items.size) { (value.items[it] as JsonNum).value.toDouble() }
        } else null
        else -> null
    }

    private fun jsonArray(values: DoubleArray) =
        JsonArr(values.mapTo(mutableListOf<JsonValue>()) { JsonNum(it) })

    private fun lerp(a: Point, b: Point, t: Double) =
        Point(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)

    private fun relative(point: Point, start: Point, end: Point) = Point(
        if (abs(end.x - start.x) < 1e-9) 0.0 else (point.x - start.x) / (end.x - start.x),
        if (abs(end.y - start.y) < 1e-9) 0.0 else (point.y - start.y) / (end.y - start.y),
    )

    private fun bezier(p0: Double, p1: Double, p2: Double, p3: Double, t: Double): Double {
        val u = 1.0 - t
        return u * u * u * p0 + 3.0 * u * u * t * p1 + 3.0 * u * t * t * p2 + t * t * t * p3
    }
}

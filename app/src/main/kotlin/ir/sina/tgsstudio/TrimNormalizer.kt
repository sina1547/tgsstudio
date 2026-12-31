package ir.sina.tgsstudio

import ir.sina.tgsstudio.document.json.JsonArr
import ir.sina.tgsstudio.document.json.JsonNum
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonValue

internal object TrimNormalizer {
    fun apply(root: JsonObj): List<String> {
        val warnings = ArrayList<String>()
        fun layers(array: JsonArr?) {
            for (layer in array?.items?.filterIsInstance<JsonObj>().orEmpty()) {
                val shapes = layer.arr("shapes") ?: continue
                push(shapes, emptyList(), layer.string("nm") ?: "Unnamed layer", warnings)
            }
        }
        layers(root.arr("layers"))
        root.arr("assets")?.items?.filterIsInstance<JsonObj>()?.forEach { layers(it.arr("layers")) }
        return warnings.distinct()
    }

    private fun push(array: JsonArr, outer: List<JsonObj>, layer: String, warnings: MutableList<String>) {
        val items = array.items.filterIsInstance<JsonObj>()
        val own = items.withIndex().filter { it.value.string("ty") == "tm" }
        items.withIndex().forEach { (index, item) ->
            if (item.string("ty") != "gr") return@forEach
            val inherited = own.filter { it.index > index }.map { it.value } + outer
            val children = item.arr("it") ?: return@forEach
            push(children, inherited, layer, warnings)
        }
        val hasGeometry = items.any { it.string("ty") in setOf("sh", "rc", "el", "sr") }
        val hasGroups = items.any { it.string("ty") == "gr" }
        array.items.removeAll { it is JsonObj && it.string("ty") == "tm" }
        if (!hasGeometry) return
        val active = (own.map { it.value } + outer).filterNot(::isFullRange)
        if (active.isEmpty()) return
        if (hasGroups) warnings += "$layer: a Trim Path covers both loose paths and groups; only the loose paths keep it."
        val merged = active.reduce { first, second -> combine(first, second, layer, warnings) }
        val end = array.items.indexOfFirst { it is JsonObj && it.string("ty") == "tr" }
        array.items.add(if (end < 0) array.items.size else end, merged)
    }

    private fun static(trim: JsonObj, key: String, fallback: Double): Double? {
        val property = trim.obj(key) ?: return fallback
        if (property.int("a") == 1) return null
        val value = property["k"]
        val number = (value as? JsonArr)?.items?.firstOrNull() ?: value
        return (number as? JsonNum)?.value?.toDouble()
    }

    private fun isFullRange(trim: JsonObj): Boolean {
        val start = static(trim, "s", 0.0) ?: return false
        val end = static(trim, "e", 100.0) ?: return false
        return kotlin.math.abs(end - start) >= 100.0
    }

    private fun combine(first: JsonObj, second: JsonObj, layer: String, warnings: MutableList<String>): JsonObj {
        val start = static(second, "s", 0.0)
        val end = static(second, "e", 100.0)
        if (start == null || end == null || static(second, "o", 0.0) != 0.0) {
            warnings += "$layer: two animated Trim Paths cannot be combined; the second one was dropped."
            return first
        }
        val low = minOf(start, end) / 100.0
        val high = maxOf(start, end) / 100.0
        val from = first.obj("s") ?: return first
        val to = first.obj("e") ?: return first
        val a = static(first, "s", 0.0)
        val b = static(first, "e", 100.0)
        if (a == null || b == null) {
            warnings += "$layer: an animated Trim Path under a partial Trim Path was kept without the outer range."
            return first
        }
        from["k"] = JsonNum(a + (b - a) * low)
        to["k"] = JsonNum(a + (b - a) * high)
        return first
    }
}

internal object SeparatedPosition {
    fun apply(root: JsonObj) {
        val compositions = listOfNotNull(root.arr("layers")) +
            root.arr("assets")?.items?.filterIsInstance<JsonObj>().orEmpty().mapNotNull { it.arr("layers") }
        for (layer in compositions.flatMap { it.items.filterIsInstance<JsonObj>() }) {
            val transform = layer.obj("ks") ?: continue
            val position = transform.obj("p") ?: continue
            if (position.bool("s") != true) continue
            transform["p"] = join(position.obj("x"), position.obj("y"))
        }
    }

    private fun number(value: JsonValue?): Double =
        (((value as? JsonArr)?.items?.firstOrNull() ?: value) as? JsonNum)?.value?.toDouble() ?: 0.0

    private fun frames(axis: JsonObj?): List<JsonObj> =
        if (axis?.int("a") == 1) axis.arr("k")?.items?.filterIsInstance<JsonObj>().orEmpty() else emptyList()

    private fun sample(axis: JsonObj?, time: Double): Double {
        val keys = frames(axis)
        if (keys.isEmpty()) return number(axis?.fields?.get("k"))
        fun at(key: JsonObj) = number(key.fields["t"])
        if (time <= at(keys.first())) return number(keys.first().fields["s"])
        val index = keys.indexOfLast { at(it) <= time }
        val from = keys[index]
        if (index == keys.lastIndex) return number(from.fields["s"] ?: keys[index - 1].fields["e"])
        val start = number(from.fields["s"])
        if (from.int("h") == 1) return start
        val to = keys[index + 1]
        val end = number(from.fields["e"] ?: to.fields["s"])
        val progress = (time - at(from)) / (at(to) - at(from))
        return start + (end - start) * ease(from, progress)
    }

    private fun ease(key: JsonObj, progress: Double): Double {
        val out = key.obj("o") ?: return progress
        val into = key.obj("i") ?: return progress
        fun curve(a: Double, b: Double, t: Double) = 3 * a * t * (1 - t) * (1 - t) + 3 * b * t * t * (1 - t) + t * t * t
        val x1 = number(out.fields["x"])
        val x2 = number(into.fields["x"])
        var low = 0.0
        var high = 1.0
        repeat(30) {
            val middle = (low + high) / 2
            if (curve(x1, x2, middle) < progress) low = middle else high = middle
        }
        return curve(number(out.fields["y"]), number(into.fields["y"]), low)
    }

    private fun pair(x: Double, y: Double) = JsonArr(mutableListOf<JsonValue>(JsonNum(x), JsonNum(y), JsonNum(0)))

    private fun join(x: JsonObj?, y: JsonObj?): JsonObj {
        val times = (frames(x) + frames(y)).map { number(it.fields["t"]) }
        if (times.isEmpty()) return JsonObj(linkedMapOf<String, JsonValue>("a" to JsonNum(0), "k" to pair(sample(x, 0.0), sample(y, 0.0))))
        val first = times.min()
        val last = times.max()
        val steps = generateSequence(first) { it + 1.0 }.takeWhile { it < last }.toList() + last
        val keys = steps.map { time ->
            JsonObj(linkedMapOf<String, JsonValue>("t" to JsonNum(time), "s" to pair(sample(x, time), sample(y, time))))
        }
        return JsonObj(linkedMapOf<String, JsonValue>("a" to JsonNum(1), "k" to JsonArr(keys.toMutableList<JsonValue>())))
    }
}

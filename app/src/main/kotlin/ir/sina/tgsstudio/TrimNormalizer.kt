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

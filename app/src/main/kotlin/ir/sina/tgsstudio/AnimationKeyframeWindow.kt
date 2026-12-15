package ir.sina.tgsstudio

import ir.sina.tgsstudio.document.json.*
import ir.sina.tgsstudio.renderer.PropEval
import kotlin.math.abs

/**
 * Rebases Lottie properties whose keyframes precede a layer's visible in-point.
 * Without this, XML time-zero clamping starts opacity and transforms at stale values.
 */
internal object AnimationKeyframeWindow {
    fun forLayer(prop: JsonObj, ip: Double, op: Double, preserveSpatial: Boolean = false): List<JsonObj> {
        val all = (prop["k"] as? JsonArr)?.items?.filterIsInstance<JsonObj>()
            ?.filter { it.has("t") }?.sortedBy { it.double("t") ?: 0.0 }.orEmpty()
        if (all.isEmpty()) return emptyList()
        val inRange = all.filter { (it.double("t") ?: 0.0) in ip..op }
        if (inRange.any { abs((it.double("t") ?: 0.0) - ip) < 1e-8 }) return inRange

        val previous = all.lastOrNull { (it.double("t") ?: 0.0) < ip }
        if (previous != null && preserveSpatial && (previous.has("to") || previous.has("ti"))) return all

        val sampled = if (previous != null) PropEval.values(prop, ip) else {
            (all.first()["s"] as? JsonArr)?.items
                ?.mapNotNull { (it as? JsonNum)?.value?.toDouble() }?.toDoubleArray()
        } ?: return inRange

        val synthetic = JsonObj(linkedMapOf(
            "t" to JsonNum(ip),
            "s" to JsonArr(sampled.mapTo(mutableListOf<JsonValue>()) { JsonNum(it) }),
        ))
        if (previous != null) {
            if (previous.int("h") == 1) synthetic["h"] = JsonNum(1)
            else {
                previous["o"]?.let { synthetic["o"] = it.deepCopy() }
                previous["i"]?.let { synthetic["i"] = it.deepCopy() }
            }
        }
        return listOf(synthetic) + inRange.filter { (it.double("t") ?: 0.0) > ip }
    }
}

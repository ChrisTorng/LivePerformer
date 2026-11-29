package tw.idv.christorng.liveperformer

import kotlin.math.roundToInt

/** Rolling average of at most four tap points (three intervals). */
class TapTempoTracker {
    private val taps = ArrayList<Long>(4)
    val tapCount: Int get() = taps.size
    val meanIntervalMillis: Double get() = if (taps.size < 2) 0.0 else
        (taps.last() - taps.first()).toDouble() / (taps.size - 1)
    fun reset() = taps.clear()

    fun tap(elapsedMillis: Long): Int? {
        if (taps.isNotEmpty()) {
            val delta = elapsedMillis - taps.last()
            if (delta <= 0 || delta > 2_000L) taps.clear()
        }
        if (taps.size == 4) taps.removeAt(0)
        taps += elapsedMillis
        if (taps.size < 2) return null
        val mean = taps.zipWithNext { a, b -> b - a }.average()
        return (60_000.0 / mean).roundToInt().coerceIn(40, 240)
    }
}

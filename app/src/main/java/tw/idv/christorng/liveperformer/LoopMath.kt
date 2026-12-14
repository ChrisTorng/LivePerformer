package tw.idv.christorng.liveperformer

import kotlin.math.floor
import kotlin.math.roundToInt

/** Musical timing uses 960 ticks per quarter note; quantization never delays live audio. */
object LoopMath {
    const val PPQ = 960
    val supportedQuantization = listOf(4, 8, 16, 32)

    fun beatTicks(denominator: Int): Int = PPQ * 4 / denominator
    fun barTicks(numerator: Int, denominator: Int): Int = numerator * beatTicks(denominator)
    fun loopTicks(bars: Int, numerator: Int = 4, denominator: Int = 4): Int =
        bars.coerceIn(1, 8) * barTicks(numerator, denominator)

    fun quantizeStep(division: Int): Int {
        require(division in supportedQuantization) { "Unsupported quantization grid" }
        return PPQ * 4 / division
    }

    /** A note within the last half-grid of count-in starts the coming take. */
    fun isCountInPreRoll(progress: Double, duration: Int, division: Int): Boolean =
        progress >= duration - preRollTicks(division) && progress < duration

    /** Half a subdivision before the downbeat may legitimately round to tick zero. */
    fun preRollTicks(division: Int): Int = quantizeStep(division) / 2

    fun quantize(position: Double, division: Int, length: Int, wrap: Boolean = false): Int {
        require(length > 0)
        val nearest = (position / quantizeStep(division)).roundToInt() * quantizeStep(division)
        return if (wrap && nearest >= length) 0 else nearest.coerceIn(0, length - 1)
    }

    /** Align the release after applying the onset's displacement. Short articulations
     * whose rounded duration would be zero retain their played duration. */
    fun quantizeNoteEnd(start: Int, rawStart: Double, rawEnd: Double, division: Int, length: Int): Int =
        quantizeNoteEndUnwrapped(start, rawStart, rawEnd, division, length).coerceAtMost(length - 1)

    /** A loop note may release in the next cycle. Limit a single repeated note to
     * less than one loop so its next occurrence can always retrigger safely. */
    fun quantizeNoteEndUnwrapped(start: Int, rawStart: Double, rawEnd: Double, division: Int, length: Int): Int {
        require(length > 1 && start in 0 until length)
        val duration = (rawEnd - rawStart).coerceAtLeast(0.0)
        val step = quantizeStep(division)
        val rounded = (duration / step).roundToInt() * step
        val ticks = if (rounded == 0) duration.roundToInt().coerceAtLeast(1) else rounded
        return start + ticks.coerceIn(1, length - 1)
    }

    /** A NoteOn in the final half-grid belongs to tick zero of the next pass. */
    fun isNextPassPreRoll(position: Double, length: Int, division: Int): Boolean =
        isCountInPreRoll(position, length, division)

    fun nextBoundary(position: Double, length: Int): Double {
        val cycle = floor(position / length)
        return if (position - cycle * length < 0.001) cycle * length else (cycle + 1) * length
    }

    /** Returns the next absolute occurrence strictly after [previous]. */
    fun nextOccurrence(previous: Double, eventTick: Int, length: Int): Double =
        (floor((previous - eventTick) / length) + 1.0) * length + eventTick

    fun recordedTick(absolute: Double, start: Double, length: Int): Int =
        (absolute - start).toInt().coerceIn(0, length - 1)
}

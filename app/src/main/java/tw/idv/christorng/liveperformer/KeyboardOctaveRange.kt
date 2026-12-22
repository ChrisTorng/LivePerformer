package tw.idv.christorng.liveperformer

/** Align the visible keyboard to musical C boundaries instead of starting at B. */
object KeyboardOctaveRange {
    fun floorC(note: Int): Int = (note.coerceIn(0, 127) / 12) * 12
    fun ceilC(note: Int): Int = (((note.coerceIn(0, 127) + 11) / 12) * 12).coerceAtMost(127)

    /** A playable keyboard covers two complete octaves (C to C). */
    fun playBase(recorded: IntRange?, manualBase: Int, bassOrDrums: Boolean): Int {
        val defaultBase = if (bassOrDrums) 36 else 48 // C2 / C3
        return floorC(if (manualBase >= 0) manualBase else recorded?.first ?: defaultBase)
            .coerceAtMost(96) // Leave room for C + two octaves.
    }

    /** Fixed span, moving only when a newly pressed pitch falls outside it. */
    fun monitorBase(defaultBase: Int, octaves: Int): Int =
        floorC(defaultBase).coerceAtMost(127 - octaves.coerceIn(2, 4) * 12)

    fun shiftMonitorBase(base: Int, newlyPressed: Set<Int>, octaves: Int): Int {
        val span = octaves.coerceIn(2, 4) * 12
        val start = base.coerceIn(0, 127 - span)
        val low = newlyPressed.minOrNull()
        val high = newlyPressed.maxOrNull()
        // If a wide chord exceeds both edges, choose the lower side once.
        return when {
            low != null && low < start -> floorC(low)
            high != null && high > start + span ->
                ((high - span + 11) / 12 * 12).coerceAtMost(127 - span)
            else -> start
        }
    }

    /** A monitor expands to all recorded/held pitches with whole-octave boundaries. */
    fun monitorBounds(low: Int?, high: Int?, playBase: Int): IntRange {
        if (low == null || high == null) {
            val start = floorC(playBase).coerceAtMost(96)
            return start..(start + 24)
        }
        val start = floorC(low)
        val end = maxOf(ceilC(high), start + 12).coerceAtMost(127)
        return start..end
    }
}

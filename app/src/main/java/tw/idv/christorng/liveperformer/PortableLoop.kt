package tw.idv.christorng.liveperformer

/** The v1 MIDI event encoding, shared with Android project files. */
data class PortableMidiEvent(val tick: Int, val type: Int, val a: Int, val b: Int) {
    init { require(tick >= 0 && type in 0..2 && a in 0..127 && b in 0..127) }
}

/** Events in the interval (previous, current], including tick zero at start.
 * No catch-up after more than one cycle: caller must silence playback and restart.
 */
object PortableLoop {
    fun eventsBetween(events: List<PortableMidiEvent>, length: Int, previous: Long, current: Long): List<Pair<Long, PortableMidiEvent>> {
        require(length > 0 && previous >= -1 && current >= previous)
        require(current - previous <= length.toLong()) { "Transport discontinuity" }
        require(events.all { it.tick < length })
        val firstCycle = maxOf(0L, Math.floorDiv(previous, length.toLong()))
        val lastCycle = current / length
        val result = mutableListOf<Pair<Long, PortableMidiEvent>>()
        for (cycle in firstCycle..lastCycle) {
            for (event in events) {
                val at = cycle * length + event.tick
                if (at > previous && at <= current) result.add(at to event)
            }
        }
        return result.sortedWith(compareBy<Pair<Long, PortableMidiEvent>> { it.first }.thenBy {
            val e = it.second
            if (e.type == 1 || e.type == 0 && e.b == 0) 0 else if (e.type == 2) 1 else 2
        })
    }

    /** Ensure a replacement take cannot leave held notes across the boundary. */
    fun closeTake(events: List<PortableMidiEvent>, length: Int): List<PortableMidiEvent> {
        require(length > 0 && events.all { it.tick < length })
        val held = mutableSetOf<Int>()
        val sorted = events.sortedBy { it.tick }
        for (e in sorted) when {
            e.type == 0 && e.b > 0 -> held.add(e.a)
            e.type == 1 || e.type == 0 && e.b == 0 -> held.remove(e.a)
        }
        return (sorted + held.map { PortableMidiEvent(length - 1, 1, it, 0) }).sortedBy { it.tick }
    }
}

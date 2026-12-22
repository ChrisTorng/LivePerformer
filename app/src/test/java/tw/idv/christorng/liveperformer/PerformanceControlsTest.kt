package tw.idv.christorng.liveperformer

import org.junit.Assert.*
import org.junit.Test

class PerformanceControlsTest {
    @Test fun relativeTempoUsesExactEndpointsAndCentreAndIsMonotonic() {
        assertEquals(.5, PerformanceControls.tempoRatio(0), 0.0001)
        assertEquals(1.0, PerformanceControls.tempoRatio(127), 0.0001)
        assertEquals(2.0, PerformanceControls.tempoRatio(255), 0.0001)
        assertTrue((0..254).all { PerformanceControls.tempoRatio(it) < PerformanceControls.tempoRatio(it + 1) })
        assertEquals(.5, PerformanceControls.midiTempoRatio(0), 0.0001)
        assertEquals(1.0, PerformanceControls.midiTempoRatio(64), 0.0001)
        assertEquals(2.0, PerformanceControls.midiTempoRatio(127), 0.0001)
        assertTrue((0..126).all { PerformanceControls.midiTempoRatio(it) < PerformanceControls.midiTempoRatio(it + 1) })
    }

    @Test fun externalNoteOnFloorDoesNotAffectReleaseOrCc() {
        assertEquals(64, PerformanceControls.inputVelocity(0x90, 1, 64))
        assertEquals(100, PerformanceControls.inputVelocity(0x90, 100, 64))
        assertEquals(0, PerformanceControls.inputVelocity(0x90, 0, 64))
        assertEquals(1, PerformanceControls.inputVelocity(0x80, 1, 64))
        assertEquals(1, PerformanceControls.inputVelocity(0xb0, 1, 64))
    }

    @Test fun monitorRemainsFixedWhenNotesReleasedAndHitsMidiLimits() {
        for (count in 2..4) {
            val span = count * 12
            val initial = KeyboardOctaveRange.monitorBase(48, count)
            val high = KeyboardOctaveRange.shiftMonitorBase(initial, setOf(120), count)
            assertTrue(120 in high..(high + span))
            assertEquals(high, KeyboardOctaveRange.shiftMonitorBase(high, emptySet(), count))
            val top = KeyboardOctaveRange.shiftMonitorBase(high, setOf(127), count)
            assertEquals(127, top + span)
            assertEquals(0, KeyboardOctaveRange.shiftMonitorBase(top, setOf(0), count))
            assertEquals(0, KeyboardOctaveRange.shiftMonitorBase(0, emptySet(), count))
        }
    }
}

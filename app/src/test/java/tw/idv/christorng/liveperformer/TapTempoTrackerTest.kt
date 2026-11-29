package tw.idv.christorng.liveperformer

import org.junit.Assert.*
import org.junit.Test

class TapTempoTrackerTest {
    @Test fun progressivelyUpdatesAndKeepsRollingFourPoints() {
        val taps = TapTempoTracker()
        assertNull(taps.tap(1000))
        assertEquals(120, taps.tap(1500))
        assertEquals(119, taps.tap(2010))
        assertEquals(120, taps.tap(2500))
        assertEquals(4, taps.tapCount)
        assertEquals(138, taps.tap(2800))
    }
    @Test fun staleIntervalsRestartCollection() {
        val taps = TapTempoTracker()
        assertNull(taps.tap(1000))
        assertNull(taps.tap(4001))
        assertEquals(1, taps.tapCount)
        assertEquals(120, taps.tap(4501))
        assertEquals(120, taps.tap(5001))
        assertEquals(120, taps.tap(5501))
    }
    @Test fun boundsAreClamped() {
        val taps = TapTempoTracker()
        taps.tap(1000)
        assertEquals(240, taps.tap(1100))
        taps.reset()
        taps.tap(1000)
        assertEquals(40, taps.tap(2900))
    }
}

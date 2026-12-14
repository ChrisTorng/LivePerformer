package tw.idv.christorng.liveperformer

import org.junit.Assert.*
import org.junit.Test

class LoopMathTest {
    @Test fun defaultsAreTwoBars() {
        assertEquals(7680, LoopMath.loopTicks(2))
    }
    @Test fun commonMetersHaveCorrectCycleLength() {
        assertEquals(3840, LoopMath.loopTicks(2, 2, 4))
        assertEquals(5760, LoopMath.loopTicks(2, 3, 4))
        assertEquals(7680, LoopMath.loopTicks(2, 4, 4))
        assertEquals(5760, LoopMath.loopTicks(2, 6, 8))
        assertEquals(480, LoopMath.beatTicks(8))
        assertEquals(960, LoopMath.beatTicks(4))
    }
    @Test fun quantizeRecordingToNextCycle() {
        assertEquals(7680.0, LoopMath.nextBoundary(1.0, 7680), 0.001)
        assertEquals(0.0, LoopMath.nextBoundary(0.0, 7680), 0.001)
    }
    @Test fun wrapPlaybackEvents() {
        assertEquals(7680.0, LoopMath.nextOccurrence(7679.0, 0, 7680), 0.001)
        assertEquals(960.0, LoopMath.nextOccurrence(0.0, 960, 7680), 0.001)
        assertEquals(0.0, LoopMath.nextOccurrence(-0.01, 0, 7680), 0.001)
    }
    @Test fun earlyDownbeatIsRetainedBySixteenthNoteGrid() {
        val length = LoopMath.loopTicks(2)
        assertEquals(240, LoopMath.quantizeStep(16))
        assertEquals(120, LoopMath.preRollTicks(16))
        assertEquals(0, LoopMath.quantize(-110.0, 16, length))
        assertEquals(0, LoopMath.quantize(110.0, 16, length))
        assertEquals(240, LoopMath.quantize(130.0, 16, length))
        assertEquals(0, LoopMath.quantize(length - 80.0, 16, length, wrap = true))
        assertEquals(length - 1, LoopMath.quantize(length - 10.0, 16, length))
    }

    @Test fun countInLateNotesAreIncludedAtEveryGridSize() {
        val duration = LoopMath.barTicks(4, 4)
        for (division in LoopMath.supportedQuantization) {
            val margin = LoopMath.preRollTicks(division)
            assertFalse(LoopMath.isCountInPreRoll(duration - margin - 1.0, duration, division))
            assertTrue(LoopMath.isCountInPreRoll(duration - margin.toDouble(), duration, division))
            assertTrue(LoopMath.isCountInPreRoll(duration - 1.0, duration, division))
            assertFalse(LoopMath.isCountInPreRoll(duration.toDouble(), duration, division))
            assertEquals(0, LoopMath.quantize(-margin + 1.0, division, LoopMath.loopTicks(2)))
        }
    }

    @Test fun durationQuantizationAvoidsDoubleTrimmingAndStretching() {
        val length = LoopMath.loopTicks(2)
        // Same duration, different phase relative to the grid.
        assertEquals(480, LoopMath.quantizeNoteEnd(240, 130.0, 350.0, 16, length))
        assertEquals(240, LoopMath.quantizeNoteEnd(0, 110.0, 370.0, 16, length))
        // A very short played note must not disappear or become a full sixteenth.
        assertEquals(270, LoopMath.quantizeNoteEnd(240, 245.0, 275.0, 16, length))
        // Count-in pickup and end of fixed-length take.
        assertEquals(240, LoopMath.quantizeNoteEnd(0, -100.0, 140.0, 16, length))
        assertEquals(length - 1, LoopMath.quantizeNoteEnd(length - 240, length - 250.0, length - 5.0, 16, length))
    }

    @Test fun nextPassStartsExactlyAtTheLastHalfGrid() {
        for (meter in listOf(2 to 4, 3 to 4, 4 to 4, 6 to 8)) {
            val length = LoopMath.loopTicks(1, meter.first, meter.second)
            for (division in LoopMath.supportedQuantization) {
                val edge = length - LoopMath.preRollTicks(division).toDouble()
                assertFalse(LoopMath.isNextPassPreRoll(edge - 0.01, length, division))
                assertTrue(LoopMath.isNextPassPreRoll(edge, length, division))
                assertTrue(LoopMath.isNextPassPreRoll(length - 0.01, length, division))
                assertFalse(LoopMath.isNextPassPreRoll(length.toDouble(), length, division))
                assertEquals(0, LoopMath.quantize(edge - length, division, length))
            }
        }
    }

    @Test fun heldNoteAlwaysStopsAtLoopEndEvenWhenOnsetShiftedBackward() {
        val length = LoopMath.loopTicks(1)
        assertEquals(length - 1, LoopMath.quantizeNoteEnd(length - 480,
            length - 241.0, length + 1.0, 8, length))
        assertEquals(480, LoopMath.quantizeNoteEnd(0, -192.0, 288.0, 8, length))
    }

    @Test fun supportedQuantizationsProduceCorrectStep() {
        assertEquals(960, LoopMath.quantizeStep(4))
        assertEquals(480, LoopMath.quantizeStep(8))
        assertEquals(240, LoopMath.quantizeStep(16))
        assertEquals(120, LoopMath.quantizeStep(32))
    }

    @Test(expected = IllegalArgumentException::class)
    fun unsupportedQuantizationIsRejected() {
        LoopMath.quantizeStep(13)
    }

    @Test fun expressionAutomationKeepsSubGridTiming() {
        val length = LoopMath.loopTicks(2)
        assertEquals(39, LoopMath.recordedTick(139.4, 100.0, length))
        assertEquals(0, LoopMath.recordedTick(96.0, 100.0, length))
        assertEquals(length - 1, LoopMath.recordedTick(10000.0, 100.0, length))
    }

    @Test fun endOfTakeNeverLeaksIntoNextBar() {
        assertEquals(7679, LoopMath.recordedTick(8000.0, 0.0, 7680))
    }
}

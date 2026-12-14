package tw.idv.christorng.liveperformer

import org.junit.Assert.*
import org.junit.Test

class MidiInputProfileTest {
    @Test fun sharedProfileOnlyTransformsMatchingDeviceAndChannel() {
        val p = MidiInputProfile.parse(MidiInputProfile().json())
        assertEquals(127, p.expression("MPKmini2", 0, 0))
        assertEquals(95, p.expression("MPK mini MKII", 0, 32))
        assertEquals(0, p.expression("MPK mini MKII", 0, 127))
        assertEquals(0, p.expression("MPKmini2", 1, 0))
        assertEquals(64, p.expression("Expression Pedal", 0, 64))
        assertEquals(0, p.copy(invertExpression=false).expression("MPKmini2", 0, 0))
    }
    @Test fun invalidProfileRejected() {
        assertTrue(runCatching { MidiInputProfile.parse("{}") }.isFailure)
        assertTrue(runCatching { MidiInputProfile(channel=0) }.isFailure)
    }
}

package tw.idv.christorng.liveperformer

import org.junit.Test
import org.junit.Assert.*

class PortableLoopTest {
    @Test fun downbeatAndWrap() {
        val on = PortableMidiEvent(0,0,60,100)
        val off = PortableMidiEvent(500,1,60,0)
        val events = listOf(on,off)
        assertEquals(listOf(0L to on),PortableLoop.eventsBetween(events,960,-1,0))
        assertEquals(listOf(500L to off,960L to on),PortableLoop.eventsBetween(events,960,0,960))
        assertTrue(PortableLoop.eventsBetween(events,960,960,960).isEmpty())
        assertTrue(runCatching { PortableLoop.eventsBetween(events,960,0,961) }.isFailure)
    }
    @Test fun closeHeldNotes() {
        val on = PortableMidiEvent(3,0,64,100)
        assertEquals(listOf(on,PortableMidiEvent(959,1,64,0)),PortableLoop.closeTake(listOf(on),960))
    }
}

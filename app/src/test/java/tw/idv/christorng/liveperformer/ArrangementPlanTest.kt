package tw.idv.christorng.liveperformer

import org.junit.Test
import org.junit.Assert.*
import tw.idv.christorng.liveperformer.ArrangementAction.*

class ArrangementPlanTest {
    private val loop = LoopMath.barTicks(4, 4).toLong() * 4

    @Test fun layeredLivePerformance() {
        val plan = ArrangementPlan(loop*3, setOf(1,2,3), listOf(
            ArrangementCue(0, BeginCapture(1,"bass")),
            ArrangementCue(0, SelectLiveTracks(setOf(1))),
            ArrangementCue(loop, BeginCapture(2,"drums")),
            ArrangementCue(loop, PlayClip(1,"bass")),
            ArrangementCue(loop, FinishCapture(1,"bass")),
            ArrangementCue(loop*2, FinishCapture(2,"drums")),
            ArrangementCue(loop*2, PlayClip(2,"drums")),
            ArrangementCue(loop*2, SelectLiveTracks(setOf(3)))
        ))
        val cursor = ArrangementCursor(plan)
        assertEquals(listOf(SelectLiveTracks(setOf(1)), BeginCapture(1,"bass")), cursor.advanceTo(0).map { it.action })
        assertTrue(cursor.advanceTo(0).isEmpty())
        assertEquals(listOf(FinishCapture(1,"bass"),PlayClip(1,"bass"),BeginCapture(2,"drums")),
            cursor.advanceTo(loop+1).map { it.action })
        assertEquals(3, cursor.advanceTo(loop*3).size)
        assertTrue(cursor.finished)
        assertTrue(runCatching { cursor.advanceTo(0) }.isFailure)
        assertTrue(ArrangementCursor(plan).advanceTo(0).isNotEmpty())
    }

    @Test fun terminalCaptureAndStop() {
        val plan = ArrangementPlan(loop, setOf(1), listOf(
            ArrangementCue(0, BeginCapture(1,"take")),
            ArrangementCue(loop, StopPlayback(1)),
            ArrangementCue(loop, FinishCapture(1,"take"))
        ))
        val cursor = ArrangementCursor(plan)
        assertEquals(listOf(BeginCapture(1,"take"), FinishCapture(1,"take"), StopPlayback(1)),
            cursor.advanceTo(loop).map { it.action })
        assertTrue(cursor.advanceTo(loop).isEmpty())
    }

    @Test fun invalidArrangements() {
        assertTrue(runCatching { ArrangementPlan(loop,setOf(1),listOf(ArrangementCue(0,BeginCapture(1,"x")))) }.isFailure)
        assertTrue(runCatching { ArrangementPlan(loop,setOf(1),listOf(ArrangementCue(0,FinishCapture(1,"x")))) }.isFailure)
        assertTrue(runCatching { ArrangementPlan(loop,setOf(1),listOf(ArrangementCue(0,PlayClip(2,"x")))) }.isFailure)
        assertTrue(runCatching { ArrangementPlan(loop,setOf(1),listOf(ArrangementCue(loop,PlayClip(1,"x")))) }.isFailure)
    }
}

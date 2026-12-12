package tw.idv.christorng.liveperformer

/** Absolute musical ticks (960 PPQ), never wall-clock time or modulo loop position. */
sealed interface ArrangementAction {
    data class FinishCapture(val trackId: Int, val clipId: String) : ArrangementAction
    data class StopPlayback(val trackId: Int) : ArrangementAction
    data class PlayClip(val trackId: Int, val clipId: String, val repeat: Boolean = true) : ArrangementAction
    data class SelectLiveTracks(val trackIds: Set<Int>) : ArrangementAction
    data class BeginCapture(val trackId: Int, val clipId: String) : ArrangementAction
}

data class ArrangementCue(val tick: Long, val action: ArrangementAction)

private fun ArrangementAction.phase(): Int = when (this) {
    is ArrangementAction.FinishCapture -> 0
    is ArrangementAction.StopPlayback -> 1
    is ArrangementAction.PlayClip -> 2
    is ArrangementAction.SelectLiveTracks -> 3
    is ArrangementAction.BeginCapture -> 4
}

/** Fixed-length arrangement; an end cue may finalize recording or stop playback. */
class ArrangementPlan(val lengthTicks: Long, trackIds: Set<Int>, cues: List<ArrangementCue>) {
    val trackIds = trackIds.toSet()
    val cues: List<ArrangementCue> = cues.map { cue ->
        val a = cue.action
        if (a is ArrangementAction.SelectLiveTracks) cue.copy(action = a.copy(trackIds = a.trackIds.toSet())) else cue
    }.sortedWith(compareBy<ArrangementCue> { it.tick }.thenBy { it.action.phase() })

    init {
        require(lengthTicks > 0)
        require(this.trackIds.all { it > 0 })
        val captures = mutableMapOf<Int, String>()
        for ((tick, action) in this.cues) {
            require(tick in 0..lengthTicks)
            when (action) {
                is ArrangementAction.FinishCapture -> {
                    require(captures[action.trackId] == action.clipId) { "Finish without matching capture" }
                    captures.remove(action.trackId)
                }
                is ArrangementAction.StopPlayback -> require(action.trackId in this.trackIds)
                is ArrangementAction.PlayClip -> {
                    require(tick < lengthTicks && action.trackId in this.trackIds && action.clipId.isNotBlank())
                }
                is ArrangementAction.SelectLiveTracks -> require(tick < lengthTicks && this.trackIds.containsAll(action.trackIds))
                is ArrangementAction.BeginCapture -> {
                    require(tick < lengthTicks && action.trackId in this.trackIds && action.clipId.isNotBlank())
                    require(action.trackId !in captures) { "Overlapping capture on track" }
                    captures[action.trackId] = action.clipId
                }
            }
        }
        require(captures.isEmpty()) { "Capture must finish within arrangement" }
    }
}

/** One forward pass. Pause leaves this cursor intact; replay requires a new cursor.
 * Returns every crossed cue once, including tick zero and cues at the end.
 * A caller must apply returned actions in order at their own scheduled tick.
 */
class ArrangementCursor(private val plan: ArrangementPlan) {
    private var next = 0
    private var position = -1L
    val finished: Boolean get() = position == plan.lengthTicks

    fun advanceTo(tick: Long): List<ArrangementCue> {
        require(tick in 0..plan.lengthTicks && tick >= position) { "Invalid or backward transport position" }
        val start = next
        while (next < plan.cues.size && plan.cues[next].tick <= tick) next++
        position = tick
        return plan.cues.subList(start, next).toList()
    }
}

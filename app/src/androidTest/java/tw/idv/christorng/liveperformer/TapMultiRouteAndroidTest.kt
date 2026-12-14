package tw.idv.christorng.liveperformer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TapMultiRouteAndroidTest {
    private fun controller() = LoopController(
        InstrumentationRegistry.getInstrumentation().targetContext)

    @Test fun tapArmedRecordingStartsOnNextBeatWhileNormalPlayUsesCountIn() {
        val loop = controller()
        try {
            loop.newProject(true)
            assertTrue(loop.state.value.countInEnabled)
            loop.recordPause()
            assertTrue(loop.state.value.armed)
            assertFalse(loop.state.value.playing)
            listOf(1_000L, 1_500L, 2_000L, 2_500L).forEach { loop.tapTempo(it) }
            assertEquals(120, loop.state.value.bpm)
            assertTrue(loop.state.value.tapStartPending)
            assertFalse(loop.state.value.recording)
            Thread.sleep(540)
            assertTrue(loop.state.value.recording)
            assertEquals(0, loop.state.value.countInBeatsLeft)
            loop.recordPause()
            loop.playStop()
            loop.recordPause()
            assertTrue(loop.state.value.armed)
            assertFalse(loop.state.value.playing)
            loop.playStop()
            Thread.sleep(35)
            assertTrue(loop.state.value.countInBeatsLeft > 0)
        } finally {
            loop.newProject(false)
            loop.close()
        }
    }

    @Test fun tapFirstDownbeatIsTickZeroAndDoesNotJoinSecondNote() {
        val loop = controller()
        try {
            loop.newProject(true)
            listOf(1_000L, 1_250L, 1_500L, 1_750L).let { taps ->
                loop.recordPause()
                taps.forEach { loop.tapTempo(it) }
            }
            assertTrue(loop.state.value.tapStartPending)
            assertFalse(loop.state.value.recording)
            // Wait for the actual transport transition rather than tap four.
            val deadline = System.nanoTime() + 1_000_000_000L
            while (!loop.state.value.recording && System.nanoTime() < deadline) Thread.sleep(2)
            assertTrue(loop.state.value.recording)
            loop.onMidi(NativeEngine.NOTE_ON, 0, 60, 100)
            Thread.sleep(100)
            loop.onMidi(NativeEngine.NOTE_OFF, 0, 60, 0)
            Thread.sleep(150)
            loop.onMidi(NativeEngine.NOTE_ON, 0, 62, 100)
            Thread.sleep(100)
            loop.onMidi(NativeEngine.NOTE_OFF, 0, 62, 0)
            loop.recordPause()
            val tracks = org.json.JSONObject(loop.exportDocument(false)).getJSONArray("tracks")
            val piano = (0 until tracks.length()).map { tracks.getJSONObject(it) }
                .first { it.getString("name") == "鋼琴" }
            val events = piano.getJSONArray("events")
            val notes = (0 until events.length()).map { events.getJSONArray(it) }
            val first = notes.first { it.getInt(1) == NativeEngine.NOTE_ON && it.getInt(2) == 60 }
            val second = notes.first { it.getInt(1) == NativeEngine.NOTE_ON && it.getInt(2) == 62 }
            val release = notes.first { it.getInt(1) == NativeEngine.NOTE_OFF && it.getInt(2) == 60 }
            assertEquals(0, first.getInt(0))
            assertTrue(second.getInt(0) >= LoopMath.PPQ / 2)
            assertTrue(release.getInt(0) < second.getInt(0))
        } finally {
            loop.newProject(false)
            loop.close()
        }
    }

    @Test fun switchingTracksWhileRecordingFollowsInputImmediately() {
        val loop = controller()
        try {
            loop.newProject(true)
            loop.setCountInEnabled(false)
            val piano = loop.state.value.tracks.first { it.name == "鋼琴" }
            val lead = loop.state.value.tracks.first { it.name == "Lead" }
            loop.recordPause()
            loop.playStop()
            loop.onMidi(NativeEngine.NOTE_ON, 0, 60, 100)
            loop.onMidi(NativeEngine.NOTE_OFF, 0, 60, 0)
            loop.selectTrack(lead.id)
            assertEquals(setOf(lead.id), loop.state.value.recordingInputIds)
            loop.onMidi(NativeEngine.NOTE_ON, 0, 67, 100)
            loop.onMidi(NativeEngine.NOTE_OFF, 0, 67, 0)
            assertTrue(loop.state.value.recording)
            assertEquals(1, loop.state.value.tracks.first { it.id == piano.id }.notes)
            assertEquals(1, loop.state.value.tracks.first { it.id == lead.id }.notes)
            loop.setBpm(160)
            assertTrue(loop.state.value.recording)
            loop.recordPause()
        } finally {
            loop.newProject(false)
            loop.close()
        }
    }

    @Test fun continuousReplaceKeepsOldTakeThroughSilentPasses() {
        val loop = controller()
        try {
            loop.newProject(true)
            loop.setCountInEnabled(false)
            loop.setBars(1)
            loop.setBpm(240) // A four-beat loop lasts one second.
            val piano = loop.state.value.tracks.first { it.name == "鋼琴" }
            loop.recordPause()
            assertTrue(loop.state.value.armed)
            assertFalse(loop.state.value.playing)
            loop.playStop()
            Thread.sleep(25)
            assertTrue(loop.state.value.recording)
            loop.onMidi(NativeEngine.NOTE_ON, 0, 60, 100)
            loop.onMidi(NativeEngine.NOTE_OFF, 0, 60, 0)
            Thread.sleep(1150)
            assertTrue("recording must not auto-stop after one loop", loop.state.value.recording)
            assertEquals(1, loop.state.value.tracks.first { it.id == piano.id }.notes)
            // Empty next pass retains old loop notes and keeps playing.
            Thread.sleep(1050)
            assertTrue(loop.state.value.recording)
            assertEquals(1, loop.state.value.tracks.first { it.id == piano.id }.notes)
            loop.onMidi(NativeEngine.NOTE_ON, 0, 64, 100)
            loop.onMidi(NativeEngine.NOTE_OFF, 0, 64, 0)
            assertEquals(1, loop.state.value.tracks.first { it.id == piano.id }.notes)
            loop.recordPause()
            assertFalse(loop.state.value.recording)
        } finally {
            loop.newProject(false)
            loop.close()
        }
    }

    @Test fun chosenTargetsAreRecordedIndependentlyWhileExplicitMpkPadRemainsFixed() {
        val loop = controller()
        try {
            loop.newProject(true)
            val piano = loop.state.value.tracks.first { it.name == "鋼琴" }
            val bass = loop.state.value.tracks.first { it.name == "貝斯" }
            val drum = loop.state.value.tracks.first { it.name == "鼓組" }
            assertEquals(setOf(piano.id), loop.state.value.inputTargetIds)
            loop.toggleInputTarget(bass.id)
            assertEquals(setOf(piano.id, bass.id), loop.state.value.inputTargetIds)
            loop.setCountInEnabled(false)
            loop.recordPause()
            loop.playStop()
            Thread.sleep(30)
            loop.onMidi(NativeEngine.NOTE_ON, 0, 64, 111)
            assertEquals(111, loop.state.value.keyboardVelocities[64])
            loop.onMidi(NativeEngine.NOTE_OFF, 0, 64, 0)
            assertFalse(loop.state.value.keyboardVelocities.containsKey(64))
            loop.recordPause()
            val views = loop.state.value.tracks
            assertEquals(1, views.first { it.id == piano.id }.notes)
            assertEquals(1, views.first { it.id == bass.id }.notes)
            assertEquals(0, views.first { it.id == drum.id }.notes)

            assertTrue(loop.applyMpkMiniMk2Preset("mpk-test"))
            loop.onExternalMidi(MidiEvent("mpk-test", "MPKmini2", 1, 1, 0x91, 36, 88))
            assertTrue(loop.state.value.tracks.first { it.id == drum.id }.activityLevel > 0f)
            assertEquals(setOf(piano.id, bass.id), loop.state.value.inputTargetIds)
        } finally {
            loop.newProject(false)
            loop.close()
        }
    }

    @Test fun bassKeyChangesImmediatelyAndReleasesOriginalPitch() {
        val loop = controller()
        try {
            loop.newProject(true)
            val bass = loop.state.value.tracks.first { it.name == "貝斯" }
            loop.selectTrack(bass.id)
            val on = MidiEvent("mpk-test", "MPKmini2", 1, 1, 0x91, 44, 100)
            val off = on.copy(status = 0x81, data2 = 0)
            loop.onExternalMidi(on)
            assertTrue(24 in loop.state.value.keyboardNotes)
            loop.setProjectKey(6, "major")
            loop.onExternalMidi(off)
            assertFalse(24 in loop.state.value.keyboardNotes)
            loop.onExternalMidi(on)
            assertTrue(30 in loop.state.value.keyboardNotes)
            loop.onExternalMidi(off)
            assertFalse(30 in loop.state.value.keyboardNotes)
            assertTrue(loop.applyMpkMiniMk2Preset("mpk-test"))
            loop.setProjectKey(9, "minor")
            loop.onExternalMidi(on)
            assertTrue(33 in loop.state.value.keyboardNotes)
            loop.onExternalMidi(off)
            val json = loop.exportDocument(false)
            loop.newProject(true)
            loop.importDocument(json)
            assertEquals(ProjectKey(9, "minor"), loop.state.value.projectKey)
            loop.onExternalMidi(on)
            assertTrue(33 in loop.state.value.keyboardNotes)
            loop.onExternalMidi(off)
        } finally {
            loop.newProject(false)
            loop.close()
        }
    }

    /** No sleeps, audio device, or scheduler jitter influence musical timestamps. */
    private class FakeClock {
        var ns = 10_000_000_000L
        fun at(ms: Long) { ns = 10_000_000_000L + ms * 1_000_000L }
    }

    private fun pianoEvents(loop: LoopController): List<List<Int>> {
        val tracks = org.json.JSONObject(loop.exportDocument(false)).getJSONArray("tracks")
        val piano = (0 until tracks.length()).map { tracks.getJSONObject(it) }
            .first { it.getString("name") == "鋼琴" }
        val events = piano.getJSONArray("events")
        return (0 until events.length()).map { i ->
            val e = events.getJSONArray(i)
            (0..3).map { e.getInt(it) }
        }
    }

    private fun boundaryTest(block: (LoopController, FakeClock) -> Unit) {
        val clock = FakeClock()
        val loop = LoopController(InstrumentationRegistry.getInstrumentation().targetContext,
            monotonicNow = { clock.ns }, startScheduler = false)
        try {
            loop.newProject(true)
            loop.setBars(1)
            loop.setBpm(120)
            loop.setQuantization(8)
            loop.setCountInEnabled(false)
            block(loop, clock)
        } finally {
            loop.newProject(false)
            loop.close()
        }
    }

    @Test fun armedWhilePlayingUsesRelativePickupAndRelease() = boundaryTest { loop, clock ->
        loop.playStop()
        clock.at(1000); loop.recordPause()
        clock.at(1800); loop.onMidi(NativeEngine.NOTE_ON, 0, 59, 100)
        clock.at(1810); loop.onMidi(NativeEngine.NOTE_OFF, 0, 59, 0)
        clock.at(1900); loop.onMidi(NativeEngine.NOTE_ON, 0, 60, 100)
        clock.at(2150); loop.onMidi(NativeEngine.NOTE_OFF, 0, 60, 0)
        loop.recordPause()
        val notes = pianoEvents(loop)
        assertEquals(listOf(listOf(0, NativeEngine.NOTE_ON, 60, 100),
            listOf(480, NativeEngine.NOTE_OFF, 60, 0)), notes)
    }

    @Test fun continuousPickupBeforeBoundaryBelongsOnlyToNextPass() = boundaryTest { loop, clock ->
        loop.recordPause(); loop.playStop()
        clock.at(1900); loop.onMidi(NativeEngine.NOTE_ON, 0, 60, 100)
        assertTrue(pianoEvents(loop).isEmpty())
        clock.at(1950); loop.onMidi(NativeEngine.NOTE_OFF, 0, 60, 0)
        clock.at(2010); loop.recordPause()
        assertEquals(listOf(listOf(0, NativeEngine.NOTE_ON, 60, 100),
            listOf(96, NativeEngine.NOTE_OFF, 60, 0)), pianoEvents(loop))
    }

    @Test fun previousPassNoteHeldAcrossBoundaryIsCutAndNeverCopied() = boundaryTest { loop, clock ->
        loop.recordPause(); loop.playStop()
        clock.at(1800); loop.onMidi(NativeEngine.NOTE_ON, 0, 60, 100)
        clock.at(2150); loop.onMidi(NativeEngine.NOTE_OFF, 0, 60, 0)
        loop.recordPause()
        assertEquals(listOf(listOf(3360, NativeEngine.NOTE_ON, 60, 100),
            listOf(3839, NativeEngine.NOTE_OFF, 60, 0)), pianoEvents(loop))
    }

    @Test fun tapPickupUsesFifthBeatAsSignedOrigin() = boundaryTest { loop, clock ->
        loop.recordPause()
        for (ms in listOf(0L, 500L, 1000L, 1500L)) {
            clock.at(ms)
            loop.tapTempo(1000L + ms)
        }
        assertTrue(loop.state.value.tapStartPending)
        clock.at(1900); loop.onMidi(NativeEngine.NOTE_ON, 0, 60, 100)
        clock.at(2150); loop.onMidi(NativeEngine.NOTE_OFF, 0, 60, 0)
        loop.recordPause()
        assertEquals(listOf(listOf(0, NativeEngine.NOTE_ON, 60, 100),
            listOf(480, NativeEngine.NOTE_OFF, 60, 0)), pianoEvents(loop))
    }

    @Test fun countInPickupUsesSameSignedOrigin() = boundaryTest { loop, clock ->
        loop.setCountInEnabled(true)
        loop.recordPause(); loop.playStop()
        clock.at(1900); loop.onMidi(NativeEngine.NOTE_ON, 0, 60, 100)
        clock.at(2150); loop.onMidi(NativeEngine.NOTE_OFF, 0, 60, 0)
        loop.recordPause()
        assertEquals(listOf(listOf(0, NativeEngine.NOTE_ON, 60, 100),
            listOf(480, NativeEngine.NOTE_OFF, 60, 0)), pianoEvents(loop))
    }

    @Test fun independentRouteJsonIsAtomicAndLeavesNotesUnchanged() {
        val loop = controller()
        try {
            loop.newProject(true)
            assertTrue(loop.addMidiRoute("*", 0, "cc", 64, 64, 0, "tap-tempo"))
            val original = loop.exportMidiRouting()
            assertTrue(original.contains("liveperformer.midi-routes.v1"))
            loop.clearMidiRoutes()
            assertTrue(loop.state.value.midiRoutes.isEmpty())
            loop.importMidiRouting(original)
            assertEquals("tap-tempo", loop.state.value.midiRoutes.single().action)
            val before = loop.exportDocument(false)
            val invalid = """{"format":"liveperformer.midi-routes.v1","midiRoutes":[{"id":1,"deviceKey":"*","kind":"cc","channel":99,"first":64,"last":64,"action":"tap-tempo"}]}"""
            try {
                loop.importMidiRouting(invalid)
                fail("invalid JSON must not replace the current MIDI rules")
            } catch (_: IllegalArgumentException) {
                assertEquals("tap-tempo", loop.state.value.midiRoutes.single().action)
                assertEquals(before, loop.exportDocument(false))
            }
        } finally {
            loop.newProject(false)
            loop.close()
        }
    }
}

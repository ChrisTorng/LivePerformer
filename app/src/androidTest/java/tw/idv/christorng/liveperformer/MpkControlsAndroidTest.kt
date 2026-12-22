package tw.idv.christorng.liveperformer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MpkControlsAndroidTest {
    @Test fun presetCreatesCorrectIndependentNoteBanksCcBanksAndKnobs() {
        val controller = LoopController(InstrumentationRegistry.getInstrumentation().targetContext)
        try {
            controller.newProject(withTemplateTracks = true)
            val key = "mpk-controls-test"
            assertTrue(controller.applyMpkMiniMk2Preset(key))
            assertTrue(controller.applyMpkMiniMk2ControlsPreset(key)) // Editor screenshot: K1..K8 = CC 2..9
            val routes = controller.state.value.midiRoutes
            val notes = routes.filter { it.kind == "note" && it.deviceKey == key }
            assertEquals(listOf("drum-pads", "scale"), notes.sortedBy { it.first }.map { it.action })
            assertEquals(24, notes.first { it.first == 44 }.noteBase)
            assertEquals(24, routes.count { it.kind == "cc" && it.deviceKey == key })
            val cc = routes.filter { it.kind == "cc" }
            val expectedA = listOf("play-stop", "record-toggle", "metronome-toggle") +
                List(5) { "slot-solo" }
            val expectedB = List(7) { "slot-mute" } + "mute-all"
            assertEquals(expectedA, (20..27).map { number ->
                cc.single { it.first == number && it.channel == 1 }.action
            })
            assertEquals(expectedB, (28..35).map { number ->
                cc.single { it.first == number && it.channel == 1 }.action
            })
            assertEquals(List(6) { "slot-volume" } + listOf("tempo-ratio", "master"),
                (2..9).map { number ->
                    cc.single { it.first == number && it.channel == 0 }.action
                })
            assertTrue(cc.filter { it.channel == 1 && it.first in 20..27 }
                .all { it.ccMode == "press-toggle" }) // Physical Bank A = Momentary
            assertTrue(cc.filter { it.channel == 1 && it.first in 28..35 }
                .all { it.ccMode == "absolute" }) // Physical Bank B = Toggle
            assertEquals("absolute", cc.single { it.channel == 0 && it.first == 8 }.ccMode)
            controller.onExternalMidi(MidiEvent(key, "MPKmini2", 1, 0, 0xb0, 8, 0))
            assertEquals(0.5, controller.state.value.tempoRatio, 0.001)
            assertTrue(controller.state.value.metronome)
            controller.onExternalMidi(MidiEvent(key, "MPKmini2", 1, 0, 0xb0, 8, 64))
            assertEquals(1.0, controller.state.value.tempoRatio, 0.001)
            controller.onExternalMidi(MidiEvent(key, "MPKmini2", 1, 0, 0xb0, 8, 127))
            assertEquals(2.0, controller.state.value.tempoRatio, 0.001)
            assertTrue(controller.state.value.metronome)
            controller.onExternalMidi(MidiEvent(key, "MPKmini2", 1, 0, 0xb1, 22, 127))
            assertFalse(controller.state.value.metronome)
            assertEquals(2, controller.defaultKnobFirstCc(key))
            val joystickUp = MidiEvent(key, "MPKmini2", 1, 0, 0xb0, 1, 95)
            val joystickDown = joystickUp.copy(data1 = 11)
            val pitchBend = joystickUp.copy(status = 0xe0, data1 = 0, data2 = 64)
            assertFalse(cc.any { it.matches(joystickUp) }) // CC1 Modulation
            assertFalse(cc.any { it.matches(joystickDown) }) // CC11 Expression
            assertFalse(cc.any { it.matches(pitchBend) })
            // Switching hardware knob profile never corrupts Note bank routing.
            assertTrue(controller.applyMpkMiniMk2ControlsPreset(key, 70))
            assertEquals(24, controller.state.value.midiRoutes.count {
                it.kind == "cc" && it.deviceKey == key
            })
            // Regression: previous PR's CC1–8 knobs must not linger and hijack
            // joystick Y-up CC1 when switching to the real hardware CC2–9.
            assertTrue(controller.applyMpkMiniMk2ControlsPreset(key, 1))
            assertTrue(controller.applyMpkMiniMk2ControlsPreset(key, 2))
            val current = controller.state.value.midiRoutes
            assertEquals(24, current.count { it.kind == "cc" && it.deviceKey == key })
            assertFalse(current.any {
                it.kind == "cc" && it.channel == 0 && it.first == 1 && it.last == 1
            })
            assertEquals("slot-volume",
                current.single { it.kind == "cc" && it.channel == 0 && it.first == 2 }.action)
            assertEquals("tempo-ratio",
                current.single { it.kind == "cc" && it.channel == 0 && it.first == 8 }.action)
            assertEquals("master",
                current.single { it.kind == "cc" && it.channel == 0 && it.first == 9 }.action)
        } finally {
            controller.newProject(false)
            controller.close()
        }
    }
}

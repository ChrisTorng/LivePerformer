package tw.idv.christorng.liveperformer

import org.junit.Assert.*
import org.junit.Test

class MidiRoutingTest {
    private fun message(status: Int, a: Int, b: Int, key: String = "mpk") =
        MidiEvent(key, "MPKmini2", 1, 0, status, a, b)

    @Test fun differentBanksSameChannelCanPlayDifferentTracks() {
        val a = MidiRoute(1, "mpk", 1, "note", 36, 43, 1, "note")
        val b = MidiRoute(2, "mpk", 1, "note", 44, 51, 2, "note")
        assertTrue(a.matches(message(0x91, 36, 80)))
        assertFalse(b.matches(message(0x91, 36, 80)))
        assertTrue(b.matches(message(0x91, 48, 80)))
        assertEquals(48 to 80, b.noteFor(message(0x91, 48, 80)))
        assertEquals(36 to 0, a.noteFor(message(0x81, 36, 0)))
    }

    @Test fun projectScaleFollowsKeyAndPreservesExplicitRoutes() {
        val route = MidiRoute(1, "*", 1, "note", 44, 51, 2, "scale", 36, followProjectKey = true)
        val fSharp = ProjectKey(6, "major")
        assertEquals(listOf(42,44,46,47,49,51,53,54), (44..51).map { route.noteFor(message(0x91, it, 80), fSharp)!!.first })
        assertEquals(45 to 80, route.noteFor(message(0x91, 46, 80), ProjectKey(6, "minor")))
        assertEquals(36 to 80, route.noteFor(message(0x91, 44, 80)))
        assertEquals(36 to 80, route.copy(followProjectKey = false).noteFor(message(0x91, 44, 80), fSharp))
        assertEquals(42, fSharp.pitch(3, 0))
    }

    @Test fun ccPadsMomentaryCanTriggerNotesAndReleaseThem() {
        val cc = MidiRoute(3, "mpk", 1, "cc", 20, 27, 2, "note", 48)
        assertEquals(48 to 100, cc.noteFor(message(0xb1, 20, 127)))
        assertEquals(55 to 100, cc.noteFor(message(0xb1, 27, 127)))
        assertEquals(48 to 0, cc.noteFor(message(0xb1, 20, 0)))
        assertFalse(cc.matches(message(0xb0, 20, 127)))
        assertFalse(cc.matches(message(0xb1, 5, 127)))
    }

    @Test fun scaleMapEightPadsGivesOctaveAndKeepsDrumPitchFixed() {
        val scale = MidiRoute(4, "*", 1, "note", 44, 51, 2, "scale", 36)
        val notes = (44..51).map { scale.noteFor(message(0x91, it, 91))?.first }
        assertEquals(listOf(36, 38, 40, 41, 43, 45, 47, 48), notes)
        val drum = MidiRoute(5, "*", 1, "note", 36, 43, 1, "note")
        assertEquals(36 to 91, drum.noteFor(message(0x91, 36, 91)))
    }

    @Test fun decoderHandlesFragmentedMessagesRunningStatusAndRealtime() {
        val messages = mutableListOf<Triple<Int, Int, Int>>()
        val decoder = MidiStreamDecoder { status, a, b -> messages += Triple(status, a, b) }
        decoder.accept(byteArrayOf(0x91.toByte(), 36), 0, 2)
        decoder.accept(byteArrayOf(0xf8.toByte(), 100.toByte(), 37, 0), 0, 4)
        decoder.accept(byteArrayOf(0x81.toByte(), 36, 0), 0, 3)
        assertEquals(listOf(
            Triple(0xf8, 0, 0), Triple(0x91, 36, 100),
            Triple(0x91, 37, 0), Triple(0x81, 36, 0)
        ), messages)
    }

    @Test fun naturalMinorAndMajorSupportSelectableKeys() {
        assertEquals(listOf(36, 38, 40, 41, 43, 45, 47, 48),
            (0..7).map { MidiPitch.scale(36, it, "major") })
        assertEquals(listOf(36, 38, 39, 41, 43, 44, 46, 48),
            (0..7).map { MidiPitch.scale(36, it, "minor") })
        val gMajorCc = MidiRoute(6, "mpk", 1, "cc", 20, 27, 2, "scale", 43)
        assertEquals(43 to 100, gMajorCc.noteFor(message(0xb1, 20, 127)))
        assertEquals(55 to 100, gMajorCc.noteFor(message(0xb1, 27, 127)))
        assertEquals(43 to 0, gMajorCc.noteFor(message(0xb1, 20, 0)))
    }

    @Test fun customPadMapOverridesCcNumberAndCanDisableIndividualPad() {
        val custom = MidiRoute(7, "mpk", 1, "cc", 20, 27, 2, "custom",
            noteMap = listOf(36, 38, 40, 41, 43, 45, 47, -1))
        assertEquals(36 to 100, custom.noteFor(message(0xb1, 20, 127)))
        assertEquals(47 to 0, custom.noteFor(message(0xb1, 26, 0)))
        assertNull(custom.noteFor(message(0xb1, 27, 127)))
        assertFalse(custom.matches(message(0xb0, 20, 127)))
        assertEquals("C2", MidiPitch.name(36))
    }
    @Test fun momentaryHardwarePadControlsSoftwareToggleEveryPress() {
        val r = MidiRoute(20, "mpk", 1, "cc", 20, 20, 0,
            "play-stop", ccMode = "press-toggle")
        val down = message(0xb1, 20, 127)
        val up = message(0xb1, 20, 0)
        assertEquals(true, r.targetState(down, false))
        assertEquals(null, r.targetState(up, true))
        assertEquals(false, r.targetState(down, true))
        // Hardware-latching alternative: 127 means on, 0 means off.
        val physicalLatch = r.copy(ccMode = "absolute")
        assertEquals(true, physicalLatch.targetState(down, false))
        assertEquals(false, physicalLatch.targetState(up, true))
    }

    @Test fun threeArmedTracksDoNotAllReceiveKeyboardNotes() {
        val routes = listOf(
            MidiRoute(1, "mpk", 1, "note", 36, 43, 1, "drum-pads"),
            MidiRoute(2, "mpk", 1, "note", 44, 51, 2, "scale", 36)
        )
        val allArmed = setOf(1, 2, 3)
        assertEquals(setOf(3), InputRoutingPolicy.keyboardDestinations(
            allArmed, routes, true, 1, 2))
        assertEquals(setOf(3), InputRoutingPolicy.keyboardDestinations(
            allArmed, routes, false, null, null))
        assertEquals(allArmed, InputRoutingPolicy.keyboardDestinations(
            allArmed, emptyList(), false, null, null))
    }

    @Test fun mpkFallbackPadTracksAlsoStayOutOfKeybedInput() {
        assertEquals(setOf(3), InputRoutingPolicy.keyboardDestinations(
            setOf(1, 2, 3), emptyList(), true, 1, 2))
        assertEquals(setOf(1, 2, 3), InputRoutingPolicy.keyboardDestinations(
            setOf(1, 2, 3), emptyList(), false, 1, 2))
    }

    @Test fun invertedMpkExpressionReturnsToFullAtCenter() {
        assertEquals(127, JoystickExpressionPolicy.expressionValue(0))
        assertEquals(95, JoystickExpressionPolicy.expressionValue(32))
        assertEquals(63, JoystickExpressionPolicy.expressionValue(64))
        assertEquals(0, JoystickExpressionPolicy.expressionValue(127))
        assertEquals(127, JoystickExpressionPolicy.expressionValue(-1))
        assertEquals(0, JoystickExpressionPolicy.expressionValue(200))
    }

    @Test fun mpkJoystickCc11RestDoesNotPassThroughAsZeroExpression() {
        val rest = message(0xb0, 11, 0)
        val down = message(0xb0, 11, 127)
        assertTrue(JoystickExpressionPolicy.needsNeutralExpression(rest, false))
        assertTrue(JoystickExpressionPolicy.needsNeutralExpression(down, false))
        // A deliberately configured MIDI route retains control of CC11.
        assertFalse(JoystickExpressionPolicy.needsNeutralExpression(rest, true))
        assertFalse(JoystickExpressionPolicy.needsNeutralExpression(
            message(0xb0, 7, 0), false))
        assertFalse(JoystickExpressionPolicy.needsNeutralExpression(
            rest.copy(deviceName = "Other MIDI controller"), false))
        assertFalse(JoystickExpressionPolicy.needsNeutralExpression(
            rest.copy(status = 0xb1), false))
    }

    @Test fun rawKeybedMonitorIsIndependentOfSelectedDestinations() {
        val monitor = MidiKeybedMonitor()
        val press = message(0x90, 60, 107)
        assertTrue(monitor.accept(press))
        assertEquals(mapOf(60 to 107), monitor.velocities())
        // Pad Note channel 2 must not replace the physical keyboard overlay.
        assertFalse(monitor.accept(message(0x91, 44, 127)))
        assertEquals(mapOf(60 to 107), monitor.velocities())
        assertTrue(monitor.accept(message(0x90, 60, 0)))
        assertTrue(monitor.velocities().isEmpty())
        assertTrue(monitor.accept(message(0x90, 62, 72)))
        assertTrue(monitor.accept(message(0x80, 62, 0)))
        assertTrue(monitor.velocities().isEmpty())
    }

    @Test fun keybedMonitorKeepsOverlappingDeviceNotesUntilBothRelease() {
        val monitor = MidiKeybedMonitor()
        val first = message(0x90, 65, 80, "device-a")
        val second = message(0x90, 65, 114, "device-b")
        monitor.accept(first)
        monitor.accept(second)
        assertEquals(114, monitor.velocities()[65])
        monitor.accept(first.copy(status = 0x80, data2 = 0))
        assertEquals(114, monitor.velocities()[65])
        monitor.accept(second.copy(status = 0x80, data2 = 0))
        assertTrue(monitor.velocities().isEmpty())
    }

    @Test fun previousMuteModeStillInterprets127And0AsAbsoluteState() {
        val old = MidiRoute(21, "mpk", 1, "cc", 28, 28, 1, "mute")
        assertEquals(true, old.targetState(message(0xb1, 28, 127), false))
        assertEquals(false, old.targetState(message(0xb1, 28, 0), true))
        val new = old.copy(ccMode = "press-toggle")
        assertEquals(null, new.targetState(message(0xb1, 28, 0), true))
        assertEquals(false, new.targetState(message(0xb1, 28, 127), true))
    }

}

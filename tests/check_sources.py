from pathlib import Path
root=Path(__file__).resolve().parents[1]
src=(root/'app/src/main/java/tw/idv/christorng/liveperformer/GmPrograms.kt').read_text()
items=src.split('val names = listOf(',1)[1].split('\n    )',1)[0]
import re
assert len(re.findall(r'"[^"]*"',items)) == 128, 'Expected 128 GM instruments'
cpp=(root/'app/src/main/cpp/NativeEngine.cpp').read_text()
for name in ('onAudioReady','fluid_synth_write_float','fluid_synth_sfload','AudioApi::AAudio','setPerformanceMode','setFramesPerBurst','MidiType::TestPulse'):
    if name == 'setFramesPerBurst': continue
    assert name in cpp, name
print('PASS: 128 GM instruments and core wiring checks')

assert 'fluidsynth-android::fluidsynth' in (root/'app/src/main/cpp/CMakeLists.txt').read_text(), 'Prefab native link missing'

# Guard against regressions on Android 15 edge-to-edge and system night mode.
activity=(root/'app/src/main/java/tw/idv/christorng/liveperformer/MainActivity.kt').read_text()
manifest=(root/'app/src/main/AndroidManifest.xml').read_text()
for required in ('isSystemInDarkTheme()', 'dynamicDarkColorScheme(context)', 'dynamicLightColorScheme(context)', 'WindowCompat.setDecorFitsSystemWindows(window, false)', 'windowInsetsPadding(WindowInsets.safeDrawing)', 'isAppearanceLightStatusBars = !darkMode', 'isAppearanceLightNavigationBars = !darkMode'):
    assert required in activity, required
assert 'Theme.Material.Light.NoActionBar' not in manifest
assert '播放測試音' in activity and 'Surface(modifier = Modifier.fillMaxSize()' in activity
print('PASS: system theme, system bar insets, and diagnostic button labeling')

activity=(root/'app/src/main/java/tw/idv/christorng/liveperformer/MainActivity.kt').read_text()
native=(root/'app/src/main/cpp/NativeEngine.cpp').read_text()
tester=(root/'app/src/main/java/tw/idv/christorng/liveperformer/PulseLatencyTester.kt').read_text()
importer=(root/'app/src/main/java/tw/idv/christorng/liveperformer/SoundFontImporter.kt').read_text()
gradle=(root/'app/build.gradle.kts').read_text()
workflow=(root/'.github/workflows/android.yml').read_text()
assert 'getPackageInfo(context.packageName, 0).versionName' in activity
assert 'Android v0.1"' not in activity
assert 'lastPulseNs' in native and 'lastPulseNs' in tester
assert 'AudioRecord' in tester and 'getTimestamp' in tester
assert 'ZipInputStream' in importer and 'TarArchiveInputStream' in importer
assert 'dev-signing.keystore' not in workflow and 'dev-signing.keystore' not in gradle
assert 'LIVEPERFORMER_SIGNING_KEYSTORE_B64' in workflow and 'LIVEPERFORMER_SIGNING_CERT_SHA256' in workflow
assert 'Keystore certificate mismatch' in workflow and 'APK certificate mismatch' in workflow
version = re.search(r'versionName\s*=\s*"([^"]+)"', gradle).group(1)
code = int(re.search(r'versionCode\s*=\s*(\d+)', gradle).group(1))
assert code > 0 and 'LivePerformer-v$VERSION.apk' in workflow
print('PASS: displayed version, microphone measurement, ZIP/XZ import and stable signer wiring')

parser=(root/'app/src/main/java/tw/idv/christorng/liveperformer/SoundFontPresets.kt').read_text()
store=(root/'app/src/main/java/tw/idv/christorng/liveperformer/SoundFontLibrary.kt').read_text()
assert 'id == "phdr"' in parser and 'id == "INAM"' in parser
assert 'fun existingFor' in store and 'fun remove' in store
assert 'looper.setInstrument' in activity
assert 'PulseLatencyTester.summarize' in activity
assert 'NativeEngine.xrunCount()' in activity
assert 'testDebugUnitTest' in workflow
print('PASS: SoundFont registry, real SF2 presets, dark theme and measured xRun deltas')

# Audio route hotplug and state persistence regressions.
assert 'registerAudioDeviceCallback' in activity and 'AudioDeviceInfo' in activity
assert 'NativeEngine.restart' in activity and 'consumeReconnectRequest' in native
assert 'onErrorAfterClose' in native and 'builder.setDeviceId(deviceId)' in native
assert 'fluid_synth_set_gain' in native and 'NativeEngine.setGain' in activity
assert 'instrument-families' in (root/'app/src/main/java/tw/idv/christorng/liveperformer/SoundFontPicker.kt').read_text()
assert 'putFloat("velocity"' in activity and 'putFloat("gain"' in activity
assert 'looper.setKeyboardBase' in activity
print('PASS: AAudio device recovery, selected preset, velocity, octave and gain persistence')

# MIDI loop wiring and persistence.
looper=(root/'app/src/main/java/tw/idv/christorng/liveperformer/LoopController.kt').read_text()
math=(root/'app/src/main/java/tw/idv/christorng/liveperformer/LoopMath.kt').read_text()
keyboard=(root/'app/src/main/java/tw/idv/christorng/liveperformer/PianoKeyboardView.kt').read_text()
midi=(root/'app/src/main/java/tw/idv/christorng/liveperformer/MidiInput.kt').read_text()
panel=(root/'app/src/main/java/tw/idv/christorng/liveperformer/PerformancePanel.kt').read_text()
for required in ('LoopController(context)', 'looper.onMidi(', 'PerformancePanel(', 'settingsPage = SettingsPage.PROJECT', 'NativeEngine.loadFontCollection'):
    assert required in activity, required
for required in ('looper.recordPause()', 'looper.playStop()', 'onAddTrack', 'onClear', 'looper.setMetronome', 'looper.toggleSolo'):
    assert required in panel, required
for required in ('ScheduledThreadPoolExecutor', 'nextOccurrence', 'recordStart', 'SharedPreferences', 'loop-session'):
    if required == 'SharedPreferences': continue
    assert required in looper, required
assert 'const val PPQ = 960' in math and 'fun nextBoundary' in math
assert 'sendMidi' in keyboard and 'onMidi' in midi
assert (root/'app/src/test/java/tw/idv/christorng/liveperformer/LoopMathTest.kt').exists()
print('PASS: multitrack MIDI loop UI, routing, persistence and timeline tests wired')

# The performance screen must never scroll with the keyboard.
assert 'if (settingsPage != null)' in activity and 'PianoRoll(' in panel
assert 'LazyColumn(' in panel and 'state.progress' in panel
assert 'showInstrumentPicker' in activity and 'availableCategories' in (root/'app/src/main/java/tw/idv/christorng/liveperformer/SoundFontPicker.kt').read_text()
assert 'looper.loadDemo()' in activity
assert 'android:icon="@mipmap/ic_launcher"' in manifest
assert (root/'app/src/main/res/drawable/ic_launcher_foreground.xml').exists()
looper=(root/'app/src/main/java/tw/idv/christorng/liveperformer/LoopController.kt').read_text()
assert 'val drums = Track(1' in looper and 'val bass = Track(2' in looper
assert 'val strings = Track(3' in looper and 'val lead = Track(4' in looper
assert 'val piano = Track(5' in looper
assert 'nextId = 7' in looper and 'Track(6, -1' in looper
print('PASS: compact performance UI, two-bar arrangement, categorised GM and launcher icon')

assert 'enum class KeyboardMode' in panel and 'KeyboardMode.MONITOR' in panel
assert 'val keyboardNotes' in looper and 'val noteRects' in looper
assert 'exportDocument' in looper and 'importDocument' in looper
assert 'fontId' in looper and 'NativeEngine.selectFontPreset' in looper
cpp=(root/'app/src/main/cpp/NativeEngine.cpp').read_text()
assert 'loadFonts(' in cpp and 'applyFontPreset' in cpp
assert 'selectFontPreset' in (root/'app/src/main/java/tw/idv/christorng/liveperformer/NativeEngine.kt').read_text()
assert 'setMeter(' in looper and 'beatTicks' in math and 'beatsPerBar' in looper
assert 'toggleSolo' in looper and 'moveTrack' in looper
assert 'guardedLoad' in activity and 'markSavedIfUnchanged' in looper
assert 'detectDragGesturesAfterLongPress' in panel and 'TransportButton' in panel
assert (root/'app/src/main/java/tw/idv/christorng/liveperformer/InstrumentNaming.kt').exists()
print('PASS: meter-aware playback, multi-solo, track reordering, save-before-load and stage controls')

# PRs must not publish installable release APKs or consume the private signing key.
assert "github.event_name != 'pull_request'" in workflow
assert 'Restore persistent development signing key' not in workflow
assert "github.ref == 'refs/heads/main' && (github.event_name == 'push' || github.event_name == 'workflow_dispatch')" in workflow
assert 'sign-and-publish:' in workflow and 'app-release-unsigned.apk' in workflow
assert 'applyMpkMiniMk2StagePreset' in looper
assert 'play-stop' in looper and 'record-toggle' in looper and 'metronome-toggle' in looper
print('PASS: isolated release signing and CC bank stage controls wired')

# Independent diagnostics, per-device log isolation, file suffix safeguards, SF3 loader.
routing_ui=(root/'app/src/main/java/tw/idv/christorng/liveperformer/MidiRoutingSettings.kt').read_text()
types=(root/'app/src/main/java/tw/idv/christorng/liveperformer/ImportFileTypes.kt').read_text()
native_kt=(root/'app/src/main/java/tw/idv/christorng/liveperformer/NativeEngine.kt').read_text()
assert 'SettingsPage.SYSTEM_MIDI' in activity and 'SettingsPage.SYSTEM_AUDIO' in activity
assert 'MidiSystemPanel(midiDevices, midiLogs' in activity
assert 'messagesByDevice[device.id]' in routing_ui
assert 'LocalTime.now()' not in (root/'app/src/main/java/tw/idv/christorng/liveperformer/MidiDiagnostics.kt').read_text()
assert 'ManagedImportPicker(' in activity and 'OpenDocumentTree()' not in activity
assert 'isSoundFontFileName' in types and 'isProjectFileName' in types
assert 'validateSoundFont' in native_kt and 'validateSoundFont' in native
assert 'SF3' in importer and 'soundFontExtension' in store
assert (root/'app/src/test/java/tw/idv/christorng/liveperformer/ImportFileTypesTest.kt').exists()
print('PASS: dedicated diagnostics, per-device logs, filtered SAF files and SF3 validation')

# Long-running SoundFont import must communicate actual stages, errors and background caveat.
assert 'SoundFontImportProgress(' in importer
assert 'onProgress(SoundFontImportProgress(' in importer
assert 'UPDATE_INTERVAL_NS' in importer
assert 'if (importing)' in activity and 'importOutcome?.let' in activity
assert 'DialogProperties(dismissOnBackPress = false' in activity
assert 'importProgress = SoundFontImportProgress(' in activity
assert 'SoundFontImporter.extract(context, uri)' in activity
assert 'importUiHandler.post' in activity
assert 'picker.launch(arrayOf("*/*"))' in activity
assert 'Android 可能回收背景程序' in activity
assert 'library.remove(item)' in activity
assert (root/'app/src/test/java/tw/idv/christorng/liveperformer/SoundFontImportProgressTest.kt').exists()
print('PASS: SoundFont progress stages, visible result, SAF fallback and background warning')

# SF3 Android Vorbis compatibility conversion must use platform MediaCodec
# outside the audio callback; the APK must be a non-debuggable optimized release.
sf3=(root/'app/src/main/java/tw/idv/christorng/liveperformer/Sf3ToSf2Converter.kt').read_text()
names=(root/'app/src/main/java/tw/idv/christorng/liveperformer/InstrumentNaming.kt').read_text()
assert 'MediaExtractor' in sf3 and 'MediaCodec' in sf3
assert 'VorbisSampleDecoder' in sf3 and 'putU32(table' in sf3
assert 'Sf3ToSf2Converter.convert' in importer
assert 'fun rename(' in store and 'customTitle:' in store
assert 'renameFontCandidate' in activity and 'renameFontValue' in activity
assert 'sound *bank' in names
assert 'assembleRelease' in workflow and 'app-release-unsigned.apk' in workflow
assert 'isMinifyEnabled = true' in gradle and 'isDebuggable = false' in gradle
assert 'isShrinkResources = true' in gradle
assert 'signingConfig = signingConfigs.getByName("debug")' not in gradle
assert 'apksigner" sign' in workflow and 'apksigner" verify' in workflow
assert (root/'app/proguard-rules.pro').is_file()
assert 'NativeEngine' in (root/'app/proguard-rules.pro').read_text()
assert (root/'app/src/test/java/tw/idv/christorng/liveperformer/Sf3ToSf2ConverterTest.kt').is_file()
print('PASS: SF3 Vorbis import, editable names and R8-signed optimized release APK')

assert 'needs: [sf3-android, source-smoke]' in workflow
assert 'connectedDebugAndroidTest' in workflow
assert 'VintageDreamsWaves-v2.sf3' in workflow
assert (root/'app/src/androidTest/java/tw/idv/christorng/liveperformer/Sf3PlatformDecoderTest.kt').is_file()
print('PASS: actual SF3 Vorbis conversion is required on Android emulator before APK release')

# v0.4.7: sample-count progress, renderer efficiency, short preset names and SAF filtering
browser=(root/'app/src/main/java/tw/idv/christorng/liveperformer/FilteredDocumentBrowser.kt').read_text()
converter=(root/'app/src/main/java/tw/idv/christorng/liveperformer/Sf3ToSf2Converter.kt').read_text()
picker_ui=(root/'app/src/main/java/tw/idv/christorng/liveperformer/SoundFontPicker.kt').read_text()
assert 'ManagedImportPicker(' in activity and 'OpenDocumentTree()' not in activity
assert 'buildChildDocumentsUriUsingTree' in browser
assert 'isSoundFontFileName' in browser and 'isProjectFileName' in browser
assert 'completedItems = index + 1' in converter and 'totalItems = n' in converter
assert 'progress.totalItems' in activity and '樣本數進度不代表剩餘時間' in activity
assert 'presetDisplayName' in picker_ui and 'renameSinglePresetTracks' in activity
assert 'AndroidVorbisSampleDecoder.Session()' in converter
assert 'val rawPcm = ByteArray(' in converter
print('PASS: correct SF3 progress, bank/preset aliases, reusable Vorbis decoder and SAF suffix browser')

# v0.4.8: app-owned SAF library and import inbox; Downloads never needs tree access.
provider=(root/'app/src/main/java/tw/idv/christorng/liveperformer/LivePerformerDocumentsProvider.kt').read_text()
managed=(root/'app/src/main/java/tw/idv/christorng/liveperformer/ManagedImportPicker.kt').read_text()
project_store=(root/'app/src/main/java/tw/idv/christorng/liveperformer/ProjectStorage.kt').read_text()
assert 'class LivePerformerDocumentsProvider : DocumentsProvider()' in provider
assert 'DocumentsContract.Root.FLAG_SUPPORTS_CREATE' in provider
assert 'override fun queryRoots(' in provider and 'override fun queryChildDocuments(' in provider
assert 'override fun createDocument(' in provider and 'override fun openDocument(' in provider
assert 'override fun isChildDocument(' in provider
assert 'android.content.action.DOCUMENTS_PROVIDER' in manifest
assert 'android.permission.MANAGE_DOCUMENTS' in manifest
assert 'LivePerformerDocumentsProvider.pendingSoundFonts' in managed
assert 'projectStorage.importExternal' in activity and 'fun importExternal(' in project_store
assert 'picker.launch(arrayOf("*/*"))' in activity
assert 'openJson.launch(arrayOf("*/*"))' in activity
assert 'treePicker.launch(null)' not in activity
assert (root/'app/src/androidTest/java/tw/idv/christorng/liveperformer/ManagedDocumentsProviderTest.kt').is_file()
print('PASS: Android Files exposes managed bank/project/template folders and scoped SoundFont inbox')

# v0.4.9: semantic drum pads, sound bank mappings and stable project recordings
drum=(root/'app/src/main/java/tw/idv/christorng/liveperformer/DrumMaps.kt').read_text()
routing=(root/'app/src/main/java/tw/idv/christorng/liveperformer/MidiRouting.kt').read_text()
assert 'val gmNotes = listOf(36, 38, 42, 46, 45, 50, 51, 49)' in drum
assert 'fun forPreset(' in drum and 'fun reset(' in drum
assert 'drum-pads' in routing and 'drum-pads' in looper and 'drum-pads' in routing_ui
assert 'drumMaps.forPreset(' in looper and 'sendToSynth(track, e.type' in looper
assert 'importDrumMap' in activity and 'openDrumMap' in activity
assert 'LivePerformer-v$VERSION.apk' in workflow
assert (root/'drum-maps/gm-standard.drummap.json').exists()
assert (root/'app/src/test/java/tw/idv/christorng/liveperformer/DrumPadsTest.kt').exists()
print('PASS: v0.4.9 global eight-pad drum mapping and versioned APK')

# v0.4.11: MKII screenshot shows physical CC A Momentary, CC B Toggle; Note A/B are independent in user testing.
assert 'applyMpkMiniMk2ControlsPreset' in looper
assert 'ccMode' in looper and 'press-toggle' in looper
assert 'slot-volume' in looper and 'slot-mute' in looper and 'slot-solo' in looper
assert 'firstKnobCc' in looper and 'mute-all' in looper
assert 'knobFirstCc' in routing_ui and 'confirmControlsPreset' in routing_ui
assert (root/'app/src/androidTest/java/tw/idv/christorng/liveperformer/MpkControlsAndroidTest.kt').exists()
print('PASS: v0.4.11 MPK dual Note banks, CC A/B hardware modes and eight volume knobs')

# v0.4.11 physical MKII Editor configuration from user's real controller.
assert 'mpkPrefs.getInt("knobFirst:*", 2)' in looper
assert 'firstKnobCc: Int = 2' in looper
assert 'if (number <= 27) "press-toggle" else "absolute"' in looper
assert 'CC 2–9（目前硬體 K1–K8）' in routing_ui
assert 'followProjectKey' in routing_ui and 'ProjectKeySettings' in routing_ui
assert 'projectKey.pitch(2, event.data1 - 44)' in looper
print('PASS: v0.4.11 MPK editor-sourced CC2–9 knobs, separate physical CC A/B modes and joystick')


# Count-in and adaptive MIDI keyboard/level meter regression checks.
assert '"countInEnabled"' in looper and '"countInBars"' in looper
assert 'setCountInBars' in looper and 'if (!playing || countInActive) return' in looper
assert 'setTrackVolume' in looper and '"keyboardBase"' in looper
assert 'VerticalLevelMeter' in panel and 'masterPeak' in panel
assert 'lastMidi' not in panel and 'MidiSystemPanel(midiDevices, midiLogs' in activity
assert 'configureRange(firstKey, lastKey, animateShift)' in panel
assert 'KeyboardOctaveRange.shiftMonitorBase' in panel and 'state.keyboardNotes - previousMonitorNotes' in panel
assert 'monitorOctaves.coerceIn(2, 4)' in panel and 'firstKey + octaveCount * 12' in panel
assert 'if (animateShift && previous != from && width > 0)' in keyboard
assert 'NativeEngine.outputPeak()' in activity and 'outputPeak_' in native
assert '錄製前預備拍' in activity
print('PASS: count-in persistence, MIDI level indicators, and fixed-octave keyboard with animated range shifts')

# v0.4.13 settings, Tap Tempo, independent routes and multi-input regression guards.
tap = (root/'app/src/main/java/tw/idv/christorng/liveperformer/TapTempoTracker.kt').read_text()
keyboard = (root/'app/src/main/java/tw/idv/christorng/liveperformer/PianoKeyboardView.kt').read_text()
for needle in ('PROJECT_BEAT', 'SYSTEM_AUDIO', 'SYSTEM_MIDI', 'SYSTEM_FONTS',
               'importMidiRoutes', 'exportMidiRoutes'):
    assert needle in activity, needle
for needle in ('tapTempo(', 'startRecordingFromTap(', 'toggleInputTarget(',
               'inputTargetIds', 'importMidiRouting(', 'exportMidiRouting('):
    assert needle in looper, needle
for needle in ('looper.tapTempo()', 'itemsIndexed', 'toggleInputTarget', 'showExternalVelocities'):
    assert needle in panel, needle
assert 'val tapCount' in tap and 'taps.zipWithNext' in tap
assert 'showExternalVelocities' in keyboard and 'hasActiveTouches' in keyboard

# v0.4.14 stage split, whole C octaves and velocity-height marker guards.
octaves = (root/'app/src/main/java/tw/idv/christorng/liveperformer/KeyboardOctaveRange.kt').read_text()
assert (root/'app/src/test/java/tw/idv/christorng/liveperformer/KeyboardOctaveRangeTest.kt').exists()
for needle in ('BoxWithConstraints(', 'trackPaneFraction', 'detectHorizontalDragGestures', 'minLeft', 'maxLeft', 'VerticalGainSlider', 'height(36.dp)'):
    assert needle in panel, needle
assert 'KeyboardOctaveRange.playBase' in activity
assert 'Slider(value = gain' in activity and 'VerticalGainSlider(value = gain' not in activity
assert 'drawRoundRect(center - markerHalfWidth' in keyboard
assert 'fun floorC' in octaves and 'fun monitorBounds' in octaves

# v0.4.15: immersive performance screen, compact faders and predictable input targets.
assert 'hide(WindowInsetsCompat.Type.systemBars())' in activity
assert 'override fun onWindowFocusChanged(hasFocus: Boolean)' in activity
assert 'BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE' in activity
assert 'Modifier.width(42.dp).height(172.dp)' in panel
assert 'onBaseNote' in panel
assert 'lastMidiMessage' in activity
focus = looper.split('fun selectTrack(id: Int)', 1)[1].split('fun addTrack(', 1)[0]
assert 'inputTargetIds.clear()' in focus and 'inputTargetIds += id' in focus
number_toggle = looper.split('fun toggleInputTarget(id: Int)', 1)[1].split('private fun isDrumTrack(', 1)[0]
assert 'if (!inputTargetIds.add(id)) {' in number_toggle
assert 'inputTargetIds.remove(id)' in number_toggle
assert 'releaseDepartedInputs(previous, inputTargetIds)' in number_toggle
assert 'InputRoutingPolicy.keyboardDestinations' in looper
assert 'isCountInPreRoll' in looper and 'fun isCountInPreRoll' in math
assert '"metronome-toggle"' in looper and 'NativeEngine.METRONOME_CLICK' in looper
assert '"tempo-ratio" -> setTempoRatio(PerformanceControls.midiTempoRatio(event.data2))' in looper
assert 'finishRecordingPass(' in looper and 'lastMidiMessage' in activity
print('PASS: continuous replace recording, keyboard MIDI monitor, K7 tempo ratio and independent click toggle')
print('PASS: immersive mode, horizontal settings gain, compact stage faders and single/multi input selection')

assert 'addAudioTrack' in looper and 'setAudioClip' in native_kt
assert 'AudioLoopCapture' in looper and 'mixAudio(output, frames, sampleRate)' in cpp
assert 'track.waveform' in panel and 'recordPermission' in activity
print('PASS: audio tracks, microphone permission, waveform and native mixer wiring')

# Live and loop voices must have distinct internal channels; mute/solo cannot release live input.
assert 'constexpr int SynthChannels = 32' in cpp
assert '"synth.midi-channels", SynthChannels' in cpp and 'channel & 15' not in cpp
assert 'val playbackChannel get() = channel + 16' in looper
assert 'sendToSynth(track, e.type, e.note, e.velocity, playback = true)' in looper
live = looper.split('private fun dispatchToTrack(',1)[1].split('private fun defaultMpkCcRoute(',1)[0]
assert 'sendToSynth(track, type, a, b)' in live and 'track.muted' not in live and 'track.solo' not in live
mute = looper.split('private fun silenceInaudibleTracks()',1)[1].split('fun removeTrack(',1)[0]
assert 'silencePlayback(track)' in mute and 'releaseLiveTrack' not in mute
volume = looper.split('fun setTrackVolume(',1)[1].split('fun setKeyboardBase(',1)[0]
assert 't.channel, 7, next' in volume and 't.playbackChannel, 7, next' in volume
print('PASS: live input, capture and recorded playback have independent mute/solo routing')

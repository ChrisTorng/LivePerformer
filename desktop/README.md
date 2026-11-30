# LivePerformer Windows

The desktop module now uses Compose Desktop and JNI FluidSynth with its native WASAPI driver, not Swing or Java Sound synthesis. Java MIDI input remains a platform adapter. The synth has separate live and playback channel groups in one output stream. The source is not yet verified by Windows CI or real hardware.

Existing portable timing and .lvp codec are reused. Current scope: GM MIDI looping and recording, project open/save-copy and note display. Custom SoundFont selection, audio tracks, shared sample-clock transport, editable piano roll and arrangement, sync, complete MIDI routing and performance takes remain to implement. Do not treat the current build as performance-ready.

Windows CI builds the native JNI library with vcpkg, then packages Compose Desktop and GeneralUser GS. No extra preview application is maintained. See docs/cross-platform-performance.md for milestones.

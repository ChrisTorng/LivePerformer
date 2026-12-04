# LivePerformer Windows

The desktop module now uses Compose Desktop and JNI FluidSynth with its native WASAPI driver, not Swing or Java Sound synthesis. Java MIDI input remains a platform adapter. The synth has separate live and playback channel groups in one output stream. The source is not yet verified by Windows CI or real hardware.

Existing portable timing and .lvp codec are reused. Current scope: GM MIDI looping and recording, project open/save-copy and note display. Custom SoundFont selection, audio tracks, shared sample-clock transport, editable piano roll and arrangement, complete MIDI routing and performance takes remain to implement. Do not treat the current build as performance-ready.

Windows CI builds the native JNI library with vcpkg, then packages Compose Desktop and GeneralUser GS. No extra preview application is maintained. See docs/cross-platform-performance.md for milestones.

## Portable delivery and updates

The Windows x64 deliverable is a ZIP containing LivePerformer.exe, a private Java runtime, native DLLs, GeneralUser GS, and license notices. No installer, admin elevation, or separately installed Java is required. Extract to a new directory and launch the EXE; keep the contents together. Project chooser defaults to %LOCALAPPDATA%/LivePerformer/Projects. SoundFonts and Takes directories are reserved there. Updating the executable distribution does not overwrite those directories. Explicit project paths outside that directory remain supported. Windows binaries are unsigned until a trusted signing certificate is configured; the SHA-256 manifest is an integrity check, not a signature or proof of publisher identity. Android signing remains unchanged.

The Windows CI must successfully run the packaged executable from a clean extraction with a stripped PATH and render PCM through the native synth before uploading the ZIP. The headless self-test verifies native linkage and actual synthesized samples, not WASAPI hardware output latency, MIDI devices, or full application behavior.

Cloud sync uses the shared Cloudflare Workers/R2 protocol; see [setup and current limitations](../docs/cloudflare-sync.md).

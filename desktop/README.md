# Windows desktop validation preview

This is an isolated Java 17/Kotlin JVM validation application, not the final Compose Desktop / native FluidSynth / WASAPI implementation. Run on Windows with Java 17 and Gradle 8.12.1: `gradle -p desktop run`. Windows CI packages a standalone jpackage app image.

Supports loading v1 .lvp projects, GM MIDI preview, USB MIDI input via Java Sound, selected-track single-cycle capture, looping, basic fixed-duration piano-roll note addition/removal, and saving a new .lvp without dropping unknown JSON fields. Audio tracks and imported SoundFont metadata are retained but not rendered correctly in this preview. Existing source files are never overwritten. A default four-track empty project is provided.

The two Java Sound synthesizers intentionally separate live input from recorded playback so Mute/Solo only affect playback. Device/driver behavior and latency are unverified. No native WASAPI/ASIO, direct MPK routing, audio recording/playback, arrangement transport integration, cloud sync, real-time performance-take recording, or production-grade note editing yet. Playback is a best-effort JVM timer, not sample-accurate. This preview must not replace the Android app for live shows. No changes to Android playback behavior.

Next: native audio adapters and shared recorder/codec, complete routing, arrangement transport, cloud sync, desktop editor and Android integration per docs/cross-platform-performance.md.

# Cross-platform performance roadmap

Status: first portable arrangement-domain slice, not an integrated transport or Windows application.

## Required behavior

- Keep the existing Android manual loop workflow intact. Windows must support the same live performance, recording, MIDI routing, SoundFont synthesis and rehearsal, not just editing.
- Arrangement uses absolute 960-PPQ musical ticks independent of each clip's loop position. The first downbeat is tick zero. At a shared boundary finish recording, stop old playback, start clips, switch live input targets, then begin capture. The engine must schedule actions at the original tick, not at the time a UI timer observes them.
- Live input and recorded playback remain separate: Mute/Solo affect playback only; track CC7 volume affects both. Preserve fixed drum/Bass pad routing. Playback, capture and monitor state are distinct.
- Support prerecorded clips, live-captured clips, full-song takes and rehearsal ranges. A full-song take preserves actual played notes, controllers, audio and control changes on the absolute timeline, independently of the arrangement. Seeking/rehearsal must rebuild playback state without replaying recording side effects; not implemented in the forward-only cursor.
- Windows desktop: prefer shared Kotlin logic with Compose Desktop; native C++ FluidSynth with Windows WASAPI/MIDI adapters, later ASIO if necessary. Share native musical/audio scheduling where practical; Android Oboe remains in place. Do not replace the established Android audio path in one large rewrite.

## Delivery milestones

1. Portable models and testable transport boundary logic (first slice: ArrangementPlan/ArrangementCursor, next extract existing project codec and loop recorder from Android Context/JSON/storage).
2. Windows desktop module with native low-latency MIDI/audio, local project loading, recording and live rehearsal. Windows build and device validation.
3. Portable versioned project format, clip library, stable project/track/clip IDs, asset hashes, and Cloudflare Workers/R2 sync on both platforms. Existing liveperformer.v1 projects must import without loss. Old apps must not silently discard arrangement data when saving a newer format.
4. Piano roll and arrangement editor, including undo/redo, quantization, velocity and expression editing.
5. Connect the arrangement cursor to the actual audio-clock transport, record/finish/play operations and fixed MIDI routing. Test exact downbeats, same-tick actions, note-off/sustain cleanup, capture commit before playback, tempo and non-4/4 meter, pause/restart, and audio input latency.
6. Full performance take capture, replay, edit and synchronization.

## Cloudflare sync protocol

The approved design uses a private R2 bucket behind a Worker API, deployed from GitHub Actions. Both apps use durable project IDs, immutable revisions and content-addressed audio assets, per-local-file base revisions, and persistent retry queues. Cloud heads are imported as separate local files; an active project is never replaced. Setup and current limitations are described in [cloudflare-sync.md](cloudflare-sync.md). No Microsoft Entra registration is needed.

## Acceptance example

At bar 1 record Bass; at bar 5 finish Bass, play its recorded loop and record Drums; at bar 9 finish Drums, keep Bass playing, play Drums and select Piano for live performance. Rehearsal and final Android playback should use the same plan. Automated tests for the plan cursor do not establish real-time audio timing.

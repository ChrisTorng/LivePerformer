# LivePerformer guidelines

- Prioritize real, measured MIDI-to-speaker latency and xRun stability on Samsung Galaxy A25 5G.
- Do not allocate memory, block, log, load files or acquire mutexes from the real-time audio callback.
- Keep native MIDI/synthesis components reusable for a future Windows version; isolate Android Oboe/UI APIs.
- v0.4 includes multitrack MIDI looping, live piano-roll, multi-Solo, draggable track order, project JSON and imported SF2 presets.
- Keep the landscape performance screen free of outer-page scrolling. Transport controls must have large, separated touch targets; keep Mute/Solo one tap away. Separate project settings from system-wide settings and guard unsaved takes before loading.
- Use concise PR/change descriptions. Link directly to CI results and APK download.
- Never describe an APK as device-verified without actual device tests.

- The development signing key is publicly recoverable from the dedicated GitHub prerelease and is ONLY for disposable development builds. Do not treat it as a secret or use it to sign production builds. Future production builds must use a private keystore in repository secrets.

- Finished LivePerformer PRs must be CI-verified and merged into main in dependency order, not left open; use direct main changes when appropriate. Do not skip checks or overwrite features stacked on older branches.

- Keep settings compact and task-oriented. Move technical MIDI explanations outside the settings screen. Project key is the default for Bass; explicit routes may override it. Test immediate application without restarting.

- Live MIDI recording follows current enabled input tracks. Keep pass finalization separate from input selection; UI record indicators must reflect actual capture destinations. TAP updates from the second point, uses a rolling four-point average and starts a stopped armed take on the next beat. Keep main-stage MIDI diagnostics compact (numbered sources, full message payload; full names only in settings).

- TAP count-in means four preparation beats; the fifth predicted beat is tick zero. Use the same monotonic time origin for transport, live input and recording; never round a late-loop NoteOn to tick zero of the old pass.

- Mute/Solo gate recorded playback only, never live MIDI or recording. Live and playback use separate internal synth channels, with shared track CC7 volume and preset. Muting must not release live notes or alter the recording take.

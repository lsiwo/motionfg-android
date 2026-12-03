# Motion FG 1.4.7 — interface redesign

## Design goals

- Make the normal application screen understandable at a glance: current session, output target, one start/stop action, generation mode and quality profile.
- Use real keyed Compose lazy items for Game and Video pages rather than a single monolithic item inside a lazy list.
- Keep low-frequency or potentially confusing controls in an explicitly expanded Advanced section.
- Keep the in-game overlay focused on immediate controls and session readout; put input limits, VSync and HDR diagnostics behind its own Advanced toggle.
- Preserve AMOLED/Light themes and Android Monet accent integration. Theme changes remain UI-only and do not restart MediaProjection or the renderer.

## Main application screens

### Game

1. Session header and LIVE/STANDBY state.
2. Output target, capture information and one primary start/stop action.
3. Adaptive FPS target or fixed multiplier, plus low-latency behavior.
4. Native/Performance quality profile with explanatory text.
5. Expandable advanced settings for input FPS, VSync, HDR/white level, custom canvas and experimental engine.
6. App appearance, language and about controls.

Each section is a stable keyed LazyColumn item so Compose can dispose off-screen sections and restore per-item state safely.

### Video

The source picker, quality controls, output settings and export progress are separate keyed items. Export state remains owned by the existing ViewModel and is not reset when list content recomposes.

## In-game overlay

- Compact default panel: session FPS/readout, compare-original, adaptive generation, multiplier or target FPS, low latency and quality profile.
- Advanced panel: input FPS cap, VSync, HDR white level and custom-canvas information.
- Settings updates rebuild only child controls inside the same attached panel root. The full-screen presentation host and EGL output are not detached.
- A delayed scroll restore captures the exact panel instance and exits if that panel has been closed or replaced.
- The FG bubble position is saved and restored; active overlay windows are repositioned within safe display bounds after configuration changes.
- The FG touch bubble yields while Android notification shade, quick settings or other transient System UI is present. It returns after the system panel closes.

## Performance and input-safety constraints

- The fullscreen presentation window remains non-touchable; game taps pass through everywhere except the small dedicated controls.
- The FPS meter, FG bubble and quick settings remain independent touchable windows.
- No backdrop blur, continuous glass animation, shader pass or GPU renderer change is introduced by this UI work.
- Android System UI handoff changes compositor visibility only. It must not recreate EGL, detach the output SurfaceView, restart MediaProjection or suspend the engine.
- Theme and in-game settings refresh must not replace the active overlay WindowManager root.

## Validation

Automated source guards cover keyed lazy content, advanced controls, theme propagation, click-through presentation, bubble persistence, System UI handoff, configuration reflow and safe panel callbacks. Linux/Windows CI also runs Android unit tests, lint and legacy build parity.

Physical validation is still required on the POCO F4 GT and at least one device with a different GPU family. Verify game touch passthrough, rotation, font scaling, notification shade/quick settings, volume panel, bubble restoration, no black output or capture restart, and frame pacing while opening/closing controls.

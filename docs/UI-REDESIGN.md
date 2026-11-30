# Motion FG interface redesign

## Design goals

- Use a calm, dark liquid-glass visual language: translucent layered surfaces, restrained mint highlights, fine outlines and soft depth.
- Keep the main workflow understandable without exposing renderer internals.
- Keep the Game and Video workflows separate and predictable.
- Keep advanced capture, HDR and diagnostic controls out of the primary path.
- Avoid real-time blur and expensive animated effects on top of a game workload. The glass appearance is built from static gradients, alpha and borders so it does not add a backdrop blur pass to the game renderer.

## Main screen hierarchy

1. **Session** — ready/running state, output target and one primary start/stop action.
2. **Generation** — adaptive target or fixed multiplier, plus low-latency behavior.
3. **Quality** — Native or Performance, with a plain-language explanation.
4. **Advanced** — input FPS cap, FPS counter, custom canvas and HDR options.
5. **App** — language and project information.

## In-game and Android system controls

The full-screen presentation host remains non-touchable so game input passes through. The draggable Motion FG bubble and quick panel are separate, non-focusable accessibility windows. The quick panel is bounded to the safe display area.

When Android System UI is detected (notification shade, quick settings, volume panel or power UI), Motion FG hides its generated image and temporarily removes its own touchable bubble. This deliberately yields the screen to Android, so notification controls, volume controls and system navigation remain usable. When the system panel closes, the generated output and Motion FG bubble are restored without restarting MediaProjection or the GPU worker.

The overlay visibility change must not detach the EGL SurfaceView, resize its output target, or restart capture. These constraints protect the live render session while system panels are opened and dismissed.

## Performance guardrails

- No backdrop blur, continuously animated glass shader or extra GPU pass is used for the UI.
- The application screen uses a single scroll container rather than a lazy list containing one monolithic item.
- Existing frame interpolation and capture pipelines are not modified by the visual redesign.
- A UI change is not considered device-validated until it is exercised on the POCO F4 GT while a game is running, the notification shade and volume UI are opened, and Motion FG's in-game controls are used.

## Validation checklist

- Build and source regression suite pass on Linux and Windows CI.
- Game remains touch-responsive outside the compact Motion FG controls.
- Notification shade, quick settings, volume panel, navigation gestures and app switching remain accessible.
- The Motion FG bubble returns after System UI is dismissed.
- Opening/closing system panels does not restart capture, recreate EGL, or cause a black output surface.
- Main settings remain readable at narrow phone widths and with large system font scaling.
- Measure UI frame time and game frame pacing on POCO F4 GT before claiming a performance improvement.

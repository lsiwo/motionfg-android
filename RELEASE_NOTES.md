# Motion FG 1.5.0 — redesigned in-game control panel

- Rebuild the in-game panel around separate input FPS, generated output FPS and display refresh metrics with an accurate waiting/live/original status.
- Replace the target-FPS popup with an inline, non-modal selection grid that does not take focus away from the captured game.
- Add a two-step session stop action, outside-tap dismissal and clearer separation between essential and advanced controls.
- Keep in-panel diagnostics visible when the optional floating FPS counter is disabled.
- Preserve the experimental-engine preference when changing live controls and synchronize external setting changes with the currently open panel.
- Keep the EGL presentation surface pass-through and attached; the redesign does not replace or resize the render target during ordinary panel interaction.

The release keeps Android 14 (API 34)+, OpenGL ES 3.0, the universal non-root path and the existing Native/Performance renderer modes.

Real-device validation should cover touch pass-through, drag, scroll, outside dismissal, display rotation, system UI, stop/restart, dynamic settings and sustained rendering on POCO F4 GT and a device with a different GPU family.

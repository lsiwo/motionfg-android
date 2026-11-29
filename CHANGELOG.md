# Motion FG changes

## 1.2.0 — full interface refresh, overlay input and render stability

- Rebuild the game and video dashboards with a clearer output-target hero, live/standby status, grouped settings and refreshed visual hierarchy.
- Redesign the in-game quick panel into live-status, generation, image-processing and capture sections.
- Move the draggable FPS counter into its own touchable accessibility window while keeping the full-screen presentation host non-touchable for game input pass-through. Persist and clamp its position.
- Remove synchronous accessibility-window scans from volume/shade animation callbacks. System surfaces are left to compositor z-order; transient panels no longer hide the EGL host or suspend/restart the GPU pipeline.
- Add adaptive EGL swap-backpressure handling using EMA/hysteresis and Choreographer-paced staging; preserve the selected target FPS.
- Preserve device-aware Native/Performance budgets, stall-safe cadence estimation and demand-driven luminance work.
- Add regression coverage for touch routing, system UI coexistence, swap backpressure, runtime integrity and Linux/Windows builds.

Validation: Linux and Windows CI pass. Physical Xiaomi testing remains required. No FPS uplift, latency reduction or thermal improvement is claimed until measured on-device.

## M5.18 — device memory budgets, stall-safe cadence and demand-driven motion work

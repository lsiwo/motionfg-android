# NVIDIA Reflex and Low-Latency Model

Версия 0.1 · 2026-12-06

## What Reflex does
CONFIRMED: NVIDIA describes Reflex Low Latency as synchronizing CPU and GPU pipelines for just-in-time rendering; Reflex also provides markers used to measure PC latency [S09]. Streamline Reflex guide v2.14.16 distinguishes Reflex Low Latency support from PC Latency (PCL) Stats. Reflex Low Latency is NVIDIA GPU/driver-specific; PCL Stats is documented as supported across GPU vendors. The guide exposes state/capability checks, options, slReflexSleep and PCL markers [S06].

Reflex is not an image reconstruction algorithm and cannot be reproduced from screen pixels.

## Boundaries
- Reflex Low Latency is NVIDIA hardware/driver-specific in the Streamline guide.
- PCL Stats support is described separately and must not be conflated with Low Latency availability.
- slReflexSleep is part of an integrated renderer scheduling path; the app must call it at the documented point.
- Markers must bracket real application events accurately. The guide says slReflexSleep and PCL markers are called when the corresponding Streamline features are supported, even when Reflex Low Latency mode is Off. Incorrect marker placement produces misleading latency numbers.
- NVIDIA Reflex control of a game's internal CPU/GPU queue is unavailable to an external MediaProjection app.

## MotionFG independent scheduler
1. Capture/arrival timestamp.
2. Source content timestamp when available.
3. Bounded latest-frame queue.
4. Per-stage GPU/CPU timing.
5. Output deadline / display cadence.
6. Drop generated work when source pair is stale or deadline cannot be met.
7. Never delay a real frame solely to wait for a generated frame.

This is an independent low-latency scheduling strategy, not NVIDIA Reflex.

## Required metrics
Report capture-to-present, queue wait, flow, reconstruction, composition and present durations separately. Use distributions (p50/p95/p99), missed deadlines, dropped/stale synthetic frames and cadence variance. Do not infer end-to-end input-to-photon latency from capture-to-present alone.

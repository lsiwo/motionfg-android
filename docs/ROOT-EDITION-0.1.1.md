# Motion FG Root 0.1.1 — Magisk experimental build

This branch is an experimental Root Edition based on Motion FG 1.3.0.

## Goals
- Keep the normal Motion FG rendering pipeline and add an isolated Magisk-aware diagnostics layer.
- Collect privileged, read-only telemetry for CPU frequencies, Adreno/KGSL or devfreq GPU frequency, thermal-zone values, kernel, SELinux and device identity.
- Show Android display refresh rate and Android thermal status alongside root telemetry.
- Keep this build side-by-side installable with the standard app by using application ID `dev.lsiwo.motionfg.root`.

## Safety boundary in 0.1.1
The root helper only invokes `su -c` with a fixed, built-in read-only script. It does not accept shell commands from UI input and does not write sysfs, change governors, force CPU/GPU clocks, alter thermal limits, change SELinux, or modify partitions. Root permission is requested by Magisk at first launch.

## Known limitations
- Sysfs paths vary by kernel and vendor. Missing values are reported as unavailable; they are not guessed.
- Frequency telemetry is observational, not proof of GPU utilization or rendering throughput.
- Root alone does not expose a game's depth buffer, motion vectors, or private rendering surfaces.
- This is not a benchmark claim. Compare with the regular build using the same game, resolution, refresh rate, capture scope and thermal starting condition.

## Device target
Initial validation target: POCO F4 GT / Snapdragon 8 Gen 1 / Adreno 730 / Magisk. Other Android 13+ devices may build, but sysfs coverage is device-dependent.

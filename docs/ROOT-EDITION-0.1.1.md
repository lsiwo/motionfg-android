# Motion FG Root 0.1.1 — Magisk experimental build

This branch is an experimental Root Edition based on Motion FG 1.3.0.

## Goals
- Keep the normal Motion FG rendering pipeline and add an isolated Magisk-aware diagnostics layer.
- Collect privileged, read-only telemetry for CPU frequency policies, Adreno/KGSL or devfreq GPU values, thermal zones, kernel, SELinux, CPU affinity and the MotionFG GPU worker.
- Show Android display refresh rate and Android thermal status alongside root telemetry.
- Save a stock (A) and root-priority (B) live FPS sample directly from the in-game floating panel, without bringing the diagnostics Activity over the selected game. Compare source FPS, output FPS, display refresh and thermal status later in Root Lab; the app warns when input FPS or refresh-rate conditions are not sufficiently matched.
- Keep this build side-by-side installable with the standard app by using application ID `dev.lsiwo.motionfg.root`.
- Provide an explicit, optional `nice=-4` scheduling hint for MotionFG's own `MotionFG GPU` worker, applied only during an active capture session and restored to its recorded previous value when capture stops.

## Safety boundary in 0.1.1
The telemetry helper only invokes `su -c` with a fixed, built-in read-only script. The only write operation in 0.1.1 is an opt-in `renice -n -4` applied to the app's own `MotionFG GPU` worker thread; the original nice value is recorded and restored on capture shutdown. No game process is modified. The app does not write sysfs, change governors, force CPU/GPU clocks, alter thermal limits, change SELinux, or modify partitions. If the worker cannot be identified or Magisk denies the command, capture continues with the default priority. Root permission is requested by Magisk at first launch.

## Known limitations
- Sysfs paths vary by kernel and vendor. Missing values are reported as unavailable; they are not guessed.
- Frequency telemetry is observational, not proof of GPU utilization or rendering throughput.
- Root alone does not expose a game's depth buffer, motion vectors, or private rendering surfaces.
- The in-game overlay records A/B samples while the game stays foreground; Root Lab displays the comparison after the capture session. This is a manual measurement aid, not a laboratory benchmark. Compare the same game scene, resolution, refresh rate, capture scope and similar thermal starting conditions; different input FPS makes the output delta inconclusive.

## Device target
Initial validation target: POCO F4 GT / Snapdragon 8 Gen 1 / Adreno 730 / Magisk. Other Android 13+ devices may build, but sysfs coverage is device-dependent.

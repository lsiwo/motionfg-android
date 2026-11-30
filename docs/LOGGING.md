# Motion FG runtime logging

Motion FG uses Android Logcat with the tag `MotionFG`. Capture-service lifecycle and MediaProjection transitions, selected capture source, renderer failures, adaptive GPU/thermal tiers, swap backpressure, and periodic render-pipeline profiler summaries are written there.

## Capture a focused log

1. Connect the POCO F4 GT (or the device being investigated) with USB debugging enabled.
2. Confirm that `adb devices` lists the handset as `device`.
3. Start the collector before launching the capture session:

   **Windows PowerShell**
   ```powershell
   .\tools\capture-motionfg-logs.ps1
   ```

   **Linux / macOS**
   ```bash
   ./tools/capture-motionfg-logs.sh
   ```

4. Reproduce the issue for 30–60 seconds. Include the moment capture starts, the visible stutter/black screen, and stopping the session.
5. Press Ctrl+C. The collector writes `logs/motionfg-YYYYMMDD-HHMMSS.log`.

For multiple connected devices, pass `-Serial DEVICE_SERIAL` to the PowerShell script or `--serial DEVICE_SERIAL` to the shell script.

## Useful manual commands

```bash
adb logcat -v threadtime -s MotionFG:V
adb shell dumpsys thermalservice
adb shell dumpsys SurfaceFlinger
```

The last two commands are optional snapshots and can be large; collect them only when investigating thermal or display-compositor behavior.

## Privacy and handling

The collector filters to the `MotionFG` tag and does not request screenshots or record captured frame pixels. Logs can still contain package names, device/firmware details, dimensions, timing, and diagnostic state. Review them before sharing. The repository ignores `*.log`; raw device logs must not be committed.

## Interpreting common signals

- `gpuComplete` / fence completion rising while CPU submissions remain short: likely GPU or output-queue pressure.
- Slow `swap` calls and staged-presentation transitions: display/compositor backpressure.
- Thermal tier increases: the device is reducing work because of thermal headroom.
- Capture lifecycle transitions without matching source-frame activity: investigate MediaProjection/source selection before tuning interpolation.
- Missed deadlines and replaced source frames: correlate with the same scene, target FPS, capture dimensions, and device temperature.

Log output is diagnostic evidence, not proof of a performance improvement. Compare captures under the same game scene and device conditions.

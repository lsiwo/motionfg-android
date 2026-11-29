# M4.25 patch instructions

Base: M4.24 source archive.

1. Close Android Studio/Gradle tasks using the project directory.
2. Extract `MotionFG-M4.25-Profiler-Heartbeat-Patch.zip` over the M4.24 project root, preserving relative paths.
3. Allow replacement of files when prompted.
4. Run:

```powershell
python .\tools\verify_source.py
python .\tests\M4_25ProfilerHeartbeatSourceSmokeTest.py
python .\tests\M4_25RuntimeDeltaSmokeTest.py
python .\tests\M4_25RuntimeFreezeSmokeTest.py
```

5. For a local Android build, run the project's normal Gradle compile/build tasks. Device execution is still required to validate the Android HandlerThread heartbeat and ADB capture flow.

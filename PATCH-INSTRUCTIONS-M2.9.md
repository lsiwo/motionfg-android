# Applying M2.9

1. Make a backup or commit the current M2.8 project.
2. Extract `MotionFG-M2.9-Spatial-Scene-Occlusion-Patch.zip` into the project root and allow the included files to replace their M2.8 counterparts.
3. From PowerShell in the project root, run:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

4. Install the APK and test at least these cases:
   - full scene cut and flash/exposure step;
   - local transition/wipe while the rest of the image remains unchanged;
   - slow and fast camera pans;
   - a foreground object crossing a high-contrast background edge;
   - fast object motion near the optical-flow search limit;
   - HUD/text overlays during motion;
   - SGSR2 temporal mode across local and full-frame cuts.

5. Compare against M2.8 at the same resolution, factor, quality mode, and thermal state. Watch for tile-shaped fallback boundaries, ghosting, FPS stability, and GPU temperature.

The source test suite and Mesa shader compile/link check passed during preparation. This does not replace the Android Gradle build or Adreno device validation; report those results separately.

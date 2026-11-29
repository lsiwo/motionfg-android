# M2.8 Patch Instructions

Apply `MotionFG-M2.8-Video-PTS-Audio-VFR-Patch.zip` over the verified M2.7 source folder, preserving the folder structure and replacing changed files.

Then run in PowerShell from the project root:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:verifySource :app:test :app:compileDebugKotlin :app:lintDebug :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

Install the resulting APK:

```powershell
adb install -r .\app\build\outputs\apk\debug\app-debug.apk
```

Test CFR 24/30/60/120 FPS, VFR clips, audio offsets relative to the first video frame, non-zero initial video PTS, and clips with/without audio. Keep the source and output files for packet-timestamp review. Do not treat `verify.sh` as a substitute for device codec validation.

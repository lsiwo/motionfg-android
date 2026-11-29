# Applying M2.5.4

Extract `MotionFG-M2.5.4-Build-Parity-Permission-Fix-Patch.zip` over the M2.5.3 source folder, preserving the directory structure and replacing files when prompted.

Then run from the project root:

```powershell
.\gradlew.bat :app:verifySource
.\gradlew.bat :app:verifyBuildParity
```

The patch does not touch `local.properties`, signing material, or generated build outputs.

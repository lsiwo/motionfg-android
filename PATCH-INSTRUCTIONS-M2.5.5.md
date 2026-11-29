# Applying M2.5.5

Extract `MotionFG-M2.5.5-Build-Parity-Compiler-Fix-Patch.zip` over the M2.5.4 source folder, preserving paths and replacing files. No project sources or local SDK settings need manual changes.

Run from the project root:

```powershell
.\gradlew.bat :app:verifySource
.\gradlew.bat :app:verifyBuildParity --no-configuration-cache
```

The parity comparator intentionally remains strict. The fix aligns both the legacy compiler bytecode target (JVM 11) and Android platform (API 37) with Gradle rather than ignoring `ColorSignal$1.class`.

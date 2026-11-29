# Motion FG M1 — file manifest

Base: uploaded `MotionFG-1.0.0-rc9-Source.zip` (RC9). No renderer, shader, capture, overlay, UI, or video-export implementation file was changed.

## Added

- `.github/workflows/android.yml` — Ubuntu and Windows GitHub Actions build, regression, lint, parity and debug APK artifact workflow.
- `BUILD_MIGRATION.md` — pinned toolchain, commands, CI and parity-test documentation.
- `settings.gradle.kts` — Gradle project and plugin/repository settings.
- `build.gradle.kts` — AGP plugin pin.
- `gradle.properties` — Gradle runtime/cache configuration.
- `app/build.gradle.kts` — Android application config, RC9 source sets, Java 8 compatibility, test/parity tasks.
- `gradle/wrapper/gradle-wrapper.properties` — pinned Gradle 9.6.0 distribution and checksum.
- `gradle/wrapper/README.md` — documents the included, checksum-pinned wrapper JAR and its bootstrap fallback.
- `gradlew`, `gradlew.bat` — POSIX/Windows launchers that verify the included wrapper JAR on every run and bootstrap it from the official source tag only if absent; CI also downloads and verifies the pinned JAR.
- `tools/compare_build_parity.py` — compares APK metadata, permissions, normalized asset names/payloads, Java class coverage and application-package DEX class descriptors (not DEX shard count).
- `tools/verify_build_parity.sh` — Unix legacy parity build and comparison.
- `tools/verify.ps1` — native Windows implementation of the existing Java/Python source smoke suite.
- `tools/build_legacy.ps1` — native Windows port of the legacy AAPT2/Javac/D8/signing pipeline for parity checks.
- `tools/verify_build_parity.ps1` — Windows-native legacy build and APK parity comparison.

## Modified

- `.gitignore` — ignores Gradle and Python-generated artifacts.
- `README.md`, `README.ru.md` — new Gradle build instructions and debug APK path.
- `app/AndroidManifest.xml` — removes package/version/SDK metadata now owned by Gradle; keeps existing app components and permissions.
- `build.sh` — retained as a parity reference, aligned to SDK 36 / Build Tools 36 and minSdk 34, emits a temporary compatibility manifest.
- `tools/verify_source.py` — version/minSdk structural checks read the Gradle DSL and validate manifest ownership, Java-only Kotlin opt-out, DEX/class parity logic, Windows asset path normalization, SAF flags, and resource translation.
- `app/build.gradle.kts` — Java-only M1 disables AGP built-in Kotlin to avoid implicit Kotlin stdlib packaging; verification Exec tasks select native PowerShell scripts on Windows and Bash scripts on Unix.
- `.github/workflows/android.yml` — adds a Windows CI job to exercise Windows-native source tests, lint, APK assembly and parity.
- `BUILD_TROUBLESHOOTING.md`, `BUILD_MIGRATION.md`, `README.md`, `README.ru.md`, `gradle/wrapper/README.md` — document Windows commands, the native verification path, the included checksum-pinned wrapper JAR, and the machine-local daemon JVM exclusion.

## Validation performed in the authoring environment

- `./verify.sh` — PASS after migration (all pre-existing Java/Python smoke tests).
- `bash -n build.sh tools/verify_build_parity.sh verify.sh` — PASS.
- `sh -n gradlew` — PASS.
- Python bytecode compilation for both parity scripts — PASS.
- XML manifest parse and Gradle metadata structure assertions — PASS.
- Wrapper checksum negative test with a deliberately invalid JAR — correctly refuses execution.
- Linux source regression suite rerun after adding the Windows-native task path — PASS.
- GitHub Actions workflow YAML parse — PASS; includes Ubuntu and Windows jobs.

## Not verified here

The actual Windows PowerShell scripts and corrected legacy-vs-Gradle parity run still require execution on Windows with Android SDK Build Tools 36.0.0. The supplied artifacts show 0 Lint errors and 36 warnings, but their legacy APK still has backslash asset entry names and their Gradle APK still contains the pre-fix Kotlin runtime. This authoring container has no Windows PowerShell or Android SDK. The CI workflow now includes both Ubuntu and Windows jobs so that native Windows execution is checked rather than inferred. M1 must not be considered fully accepted until both jobs are green and the parity task passes.

No GitHub branch was modified: the public `feature/qualcomm-gsr2-2pass` branch is an older beta snapshot and is not the uploaded RC9 base.

## Additional release-source hygiene in this package

- Removed the complete unlicensed `third_party/apex_neural_rendering_fg/` runtime payload (Windows DLL, opaque NRX packages and accompanying proprietary runtime data).
- Replaced the previous payload-presence test with `tests/GenerationLimitSmokeTest.py`, which checks the independently implemented ×6 ceiling and rejects `.dll` / `.nrx` files in the redistributable source tree.
- Updated `tools/verify_source.py`, `verify.sh`, README files and release notes to match the cleaned source distribution.

## Latest parity-hardening increment (snapshot 4)

- `tools/build_legacy.ps1` rewrites AAPT2-created Windows asset ZIP entry names from backslashes to `/` before zipalign/signing, preserving payload bytes and rejecting duplicate normalized names.
- `tools/compare_build_parity.py` parses DEX class descriptors, compares only app-package classes, allows AGP's differing DEX shard layouts, rejects accidental Kotlin runtime payload in the Java-only M1 APK, and fixes `.class` stem matching.
- `app/build.gradle.kts` sets `enableKotlin = false` for the Java-only M1 module; AGP documentation confirms this is the module-level opt-out and avoids the automatic Kotlin stdlib dependency.
- Removed the machine-specific `gradle/gradle-daemon-jvm.properties` selecting JDK 25. The file is ignored by `.gitignore`; M1 documents JDK 17.
- Corrected wrapper documentation: `gradle/wrapper/gradle-wrapper.jar` is included and checksum verified.
- `bash ./verify.sh` and Python syntax checks pass after these changes. Windows PowerShell, clean Gradle rebuild, fresh lint and parity remain for user/CI verification.

## M1 parity hardening on uploaded snapshot 4

### Modified in this increment

- `app/build.gradle.kts` — `enableKotlin = false` for the Java-only M1 module, preventing AGP 9 from adding the Kotlin standard library before Kotlin/Compose sources exist.
- `tools/build_legacy.ps1` — normalizes AAPT2's Windows asset ZIP entry names to forward slashes before zipalign/signing; fails on a duplicate normalized name.
- `tools/compare_build_parity.py` — fixes `.class` stem matching, compares application DEX descriptors rather than DEX shard layout, rejects bundled Kotlin runtime classes in M1, and verifies slash-separated asset entry names plus payload hashes.
- `tools/verify_source.py` — adds source-level guards for the Windows asset normalizer and parity comparator.
- `BUILD_MIGRATION.md`, `gradle/wrapper/README.md`, `README.md`, `README.ru.md` — correct wrapper distribution documentation and clarify current build evidence/limitations.
- `M1-BUILD-OBSERVED.md`, `M1-LINT-REPORT.md`, `M1-PARITY-FOLLOWUP.md` — record supplied APK/Lint evidence and remaining verification.

### Removed

- `gradle/gradle-daemon-jvm.properties` — generated per-machine daemon selector pinned to JDK 25; it conflicts with the documented JDK 17 baseline and must not be part of source releases. `.gitignore` already excludes it.

### Evidence and status

- In the supplied artifacts, 18 asset payload hashes match after normalizing path separators, but the legacy APK stores backslash entry names.
- The two archived APKs have matching 155 app-package DEX descriptors; their DEX shard counts differ (1 vs 4) and are not compared.
- Java source-class coverage matches at 45 class files per build.
- The supplied Gradle APK still contains 1,049 Kotlin runtime classes, proving it predates the `enableKotlin = false` build change.
- The supplied AGP 9.5.2 Lint report is clean of errors: 0 errors, 36 warnings.
- `bash ./verify.sh` and Python syntax checks pass after the source changes. Windows PowerShell, clean Gradle rebuild, and fresh parity remain unverified until run on Windows or CI.


## Snapshot 5 metadata-parity correction

- `tools/compare_build_parity.py` now reads SDK/package/version/permission
  metadata from the APK's binary AndroidManifest.xml instead of relying on
  optional `aapt2 dump badging` text lines.
- The Windows and POSIX parity wrappers no longer pass an AAPT2 path to the
  comparator; AAPT2 remains part of the actual legacy build.
- `tools/verify_source.py` guards the binary-manifest parsing contract.
- The comparator passes against the actual legacy and Gradle APKs and class
  directories supplied in snapshot 5: minSdk 34, targetSdk 35, 3 permissions,
  18 assets, 45 Java classes, and 155 application DEX descriptors match.

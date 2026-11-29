# M1 parity-hardening patch manifest

Base: user-uploaded `MotionFG-1.0.0-rc9-Source(4).zip`.

Extract the patch ZIP into the existing project root and overwrite matching files. Then delete `gradle/gradle-daemon-jvm.properties` if it exists. Do not copy generated APKs, `.gradle`, `.idea`, `local.properties`, `out/`, or signing keys into a public source archive.

## Changed / added files

- `BUILD_MIGRATION.md`
- `M1-BUILD-OBSERVED.md`
- `M1-LINT-REPORT.md`
- `M1-MANIFEST.md`
- `M1-PARITY-FOLLOWUP.md`
- `README.md`
- `README.ru.md`
- `app/build.gradle.kts`
- `gradle/wrapper/README.md`
- `tools/build_legacy.ps1`
- `tools/compare_build_parity.py`
- `tools/verify_source.py`

## Deleted files

- `gradle/gradle-daemon-jvm.properties` — machine-specific JDK 25 daemon selector; JDK 17 is the documented M1 toolchain.

## Key changes

- Java-only M1 disables AGP built-in Kotlin (`enableKotlin = false`) to avoid an implicit Kotlin runtime in the APK.
- Windows AAPT2 asset ZIP entry paths are normalized to `/` before zipalign/signing.
- Parity compares app-package DEX descriptors, not DEX shard count; source-class coverage recognizes `.class` stems.
- Windows asset-normalizer static regression guards added.
- Wrapper documentation corrected: checksum-pinned wrapper JAR is included.
- Machine-local JDK 25 daemon selector removed.

## Validation in the authoring container

- `bash ./verify.sh` — PASS.
- `python -m py_compile tools/verify_source.py tools/compare_build_parity.py` — PASS.
- `bash -n build.sh tools/verify_build_parity.sh verify.sh` — PASS.
- `sh -n gradlew` — PASS.
- `.github/workflows/android.yml` YAML parse — PASS.
- Wrapper JAR SHA-256 — PASS.

Windows PowerShell execution, Gradle rebuild after the Kotlin opt-out, fresh lint, and `:app:verifyBuildParity` have not been run in this container. M1 is not yet accepted.

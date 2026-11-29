# M1 parity follow-up — Windows asset paths, Kotlin runtime, comparator

Source: user-uploaded `MotionFG-1.0.0-rc9-Source(4).zip`.

## Evidence

- The supplied lint report records 0 errors and 36 warnings.
- Gradle and legacy APKs both exist in the supplied archive.
- All 18 asset byte payloads are equal, but the Windows legacy APK stores backslashes in the asset ZIP entry names.
- The Gradle APK contains 1,049 Kotlin runtime classes in addition to the 155 app-package class definitions, while the legacy APK contains only the 155 app-package class definitions.
- The parity helper's class-file coverage check treated `AppLocale.class` as a different name from source stem `AppLocale`, so the previous script would falsely report all classes missing.

## Changes

1. Disable AGP built-in Kotlin for the Java-only M1 module via `android { enableKotlin = false }`. Re-enable Kotlin in M2 when Kotlin/Compose source files are added.
2. Normalize Windows AAPT2 asset ZIP entry names to forward slashes before zipalign and signing. Asset payload bytes are copied unchanged.
3. Fix Java class-file stem recognition in `compare_build_parity.py`.
4. Compare application class descriptors across DEX payloads instead of requiring the same DEX shard count or filenames. AGP may emit additional global-synthetic DEX files.
5. Extend source regression guards and update M1 build evidence.

## Validation

- `bash ./verify.sh` — PASS after the source changes.
- `python tools/verify_source.py` — PASS.
- Python syntax check — PASS.
- Actual Windows `:app:verifyBuildParity` and refreshed `:app:lintDebug` — NOT RUN in this container; must be confirmed on the user's Windows SDK installation or Windows CI.

## Snapshot 4 follow-up

The supplied Windows outputs still predate the new source fixes: the legacy APK's shader ZIP entries contain `\` and the Gradle APK packages Kotlin runtime classes. The corrected Windows build now normalizes asset entry names before zipalign/signing; the Gradle module disables built-in Kotlin for this Java-only milestone. Rebuild both APKs from the current source tree before treating parity as passed.

The supplied lint report is newer and records 0 errors / 36 warnings. The remaining warnings are documented in `M1-LINT-REPORT.md`; no blanket suppression was added.


## Snapshot 5 — SDK metadata parser correction

Source: user-uploaded `MotionFG-1.0.0-rc9-Source(5).zip` and the supplied
Windows `:app:verifyBuildParity` log.

- The legacy APK build, D8, zipalign, signing, and apksigner verification all
  completed successfully. The only failure was the comparator's requirement
  for `sdkVersion:` and `targetSdkVersion:` lines from `aapt2 dump badging`.
- Inspection of the binary AndroidManifest.xml in both APKs confirms that
  both contain `uses-sdk` with `minSdkVersion=34` and `targetSdkVersion=35`.
- Replaced aapt2 text parsing with a bounded Android binary XML parser inside
  `compare_build_parity.py`. It reads package/version metadata, uses-sdk,
  and permissions from the exact APK bytes.
- Removed the now-unneeded `--aapt2` argument from Windows and POSIX parity
  wrappers and added a source regression guard.
- Ran the updated comparator against the actual legacy and Gradle APKs and
  compiled class directories stored in snapshot 5: PASS. Metadata, 3
  permissions, 18 asset names/content hashes, 45 Java class files, and 155
  application DEX descriptors match. DEX shard counts are 1 vs 3 and are
  intentionally not required to match.
- `verify.sh` and source syntax checks are run again after these source edits.
- The user must rerun `:app:verifyBuildParity` from the patched source tree to
  confirm the full Gradle task on Windows; the authoring environment cannot
  execute Windows PowerShell or the Android SDK.

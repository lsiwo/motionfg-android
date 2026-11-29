# M1 SDK metadata parity fix

Base: user-uploaded `MotionFG-1.0.0-rc9-Source(5).zip`.

## Diagnosis

The user-provided Windows log shows that the legacy APK was built, signed, and
verified successfully. Parity failed only because the comparator expected
`aapt2 dump badging` to emit text lines beginning with `sdkVersion:` and
`targetSdkVersion:`.

The actual binary `AndroidManifest.xml` in both APKs contains:

- applicationId: `dev.lsiwo.motionfg`
- versionCode: `26`
- versionName: `1.0.0-rc.9`
- minSdkVersion: `34`
- targetSdkVersion: `35`

Therefore the APKs did not lack SDK metadata; the comparator relied on
optional text output that was absent in this Build Tools invocation.

## Changes

- `tools/compare_build_parity.py`: parse Android binary XML directly from each
  APK and compare package/version/SDK metadata and permission elements.
- `tools/verify_build_parity.ps1`: remove the no-longer-needed `--aapt2` CLI
  argument and unused local SDK path lookup.
- `tools/verify_build_parity.sh`: remove the `--aapt2` CLI argument.
- `tools/verify_source.py`: guard against regressions to `aapt2 dump badging`.
- `BUILD_MIGRATION.md`: document why parity uses the binary manifest.
- `M1-PARITY-FOLLOWUP.md`: record the evidence and remaining Windows rerun.

## Validation

The updated comparator was executed against the actual legacy/Gradle APKs and
compiled class directories present in snapshot 5:

- manifest metadata: PASS (minSdk 34 / targetSdk 35)
- permissions: PASS (3, identical; INTERNET absent)
- assets: PASS (18 names and SHA-256 payload hashes)
- Java source class coverage: PASS (45)
- application DEX descriptors: PASS (155)
- Kotlin runtime: PASS (none packaged)
- DEX shard counts differ (legacy 1, Gradle 3) and are intentionally not a
  parity criterion.

`verify.sh` and syntax checks are also run on the updated source. A fresh
Windows `:app:verifyBuildParity` rerun is still required to confirm the entire
Gradle task after applying this patch.

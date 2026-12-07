# Contributing to Motion FG

Thanks for helping improve Motion FG. The project is an offline Android graphics application; changes must preserve its licensing, privacy, and platform constraints.

## Before opening an issue or pull request

- Search existing issues and release notes.
- Do not include private signing keys, keystores, personal videos, screenshots containing sensitive content, or unredacted device identifiers.
- For graphics changes, include before/after captures from a deterministic scene and identify the device GPU/driver.
- For lifecycle changes, include the relevant `adb logcat` excerpt and the exact reproduction sequence.

## Repository workflow

Start with the [repository guide](docs/REPOSITORY_GUIDE.md), [test index](tests/README.md) and [tool index](tools/README.md). Target stable fixes and documentation at `main` through a reviewable PR. Keep experimental 2.0 changes in their research branch until their own acceptance gates pass. Do not rewrite historical reports or published tags; keep current release pointers synchronized with the version in Gradle.

## Development environment

- JDK 17 or newer.
- Android SDK Platform 37 and Build Tools 36.0.0.
- Python 3 for source regression checks.
- Android 14 (API 34) or newer for device validation; include at least two GPU families (for example Adreno and Mali) in compatibility testing.

Build and run source checks:

```sh
./gradlew :app:assembleDebug
./gradlew :app:verifySource :app:test :app:lintDebug
```

On Windows use `gradlew.bat`. `:app:verifyBuildParity` additionally runs the retained legacy Java build and compares package metadata and renderer/capture inputs.

## Engineering rules

1. Keep GLES 3.0 as the only production baseline. Any optional higher-GLES path must probe capabilities at runtime and fail closed to the supported GLES 3.0 fallback.
2. Do not claim access to another app's native motion vectors, depth, camera matrices, or jitter. MediaProjection provides completed images only.
3. Do not add hidden APIs, root requirements, network permission, proprietary SDKs, blobs, or code with incompatible licensing.
4. Keep GL resource creation/destruction on the owning GL thread. Keep MediaProjection consent and foreground-service requirements intact.
5. Avoid per-frame allocations. Preserve existing renderer behavior unless a measured defect justifies a targeted change.
6. Include a regression test for every behavior change. Do not weaken source guards merely to make a test pass.
7. Do not report GPU execution time from fence-completion latency. Label measurements and device/driver conditions precisely.
8. Preserve the MIT license and the notices recorded in `THIRD_PARTY_NOTICES.md`. Retired spatial-upscaler implementations (AMD FSR, Qualcomm SGSR2) must not be reintroduced into the runtime.

## Pull request checklist

- [ ] Scope and affected files are listed.
- [ ] `:app:verifySource`, `:app:test`, and `:app:lintDebug` results are included.
- [ ] Build/parity results are included when build inputs change.
- [ ] Device model, Android build, GPU/driver, display mode, and thermal starting state are recorded for device claims.
- [ ] Before/after captures or logs are attached when relevant.
- [ ] No keys, private media, generated build output, or unrelated files are included.

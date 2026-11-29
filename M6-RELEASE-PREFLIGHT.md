> **Исторический preflight от 2026-11-25.** Указанная в этом документе поддержка Android 14+ описывает прежнее состояние проекта. В M5.13 follow-up (2026-11-29) минимальный runtime API снижен до Android 13 / API 33; актуальные требования см. в `PORTABILITY.md` и `MOTIONFG-PATCH-REPORT-RU.md`. Этот документ не является подтверждением готовности текущей сборки к выпуску.

# M6 — 1.1.0 release preflight

## Source changes in this M6 drop-in

- App metadata is bumped to `1.1.0` / versionCode `27` in Gradle and the retained legacy parity build.
- `tools/verify_source.py` checks the new app version.
- English and Russian README now state the actual Android 14+ minimum and document MediaProjection limitations, capture/overlay latency, display refresh limits, SGSR2 scope, and unverified device targets.
- Added `CONTRIBUTING.md`, bug/performance issue forms, `NOTICE`, `proguard-rules.pro`, `CHANGELOG.md`, and a draft F-Droid metadata file.
- GitHub Actions has a tag-only signed APK publication job. Signing material is read only from GitHub Actions secrets; no key is included in the repository or release ZIP.

## Required GitHub repository secrets

- `ANDROID_KEYSTORE_BASE64`: base64-encoded PKCS12 release keystore.
- `ANDROID_KEYSTORE_PASSWORD`: keystore password.
- `ANDROID_KEY_PASSWORD`: private-key password.
- `ANDROID_KEY_ALIAS`: alias inside the keystore.

The signing identity must be generated and backed up by the maintainer. Do not reuse the exposed `motionfg-local.p12` from the supplied archive. If that key signed trusted APKs, rotate the identity and communicate the update to users.

## Release procedure

1. Configure all four GitHub secrets and verify that the release keystore is backed up securely.
2. Push the M6 changes to the intended release branch and wait for both Linux and Windows CI jobs.
3. Resolve every CI failure; do not bypass source tests, lint, or build parity.
4. Create and push annotated tag `v1.1.0` only after the branch is green.
5. The tag workflow builds `:app:assembleRelease`, verifies the APK signature, and publishes `MotionFG-Android-1.1.0.apk`.
6. Inspect the generated release page and verify the certificate fingerprint against the maintainer's offline record.
7. Submit F-Droid metadata only after reviewing its AccessibilityService disclosure, source reproducibility, and build recipe. The included metadata is a draft, not an accepted listing.

## Explicitly not certified by this source-only release preparation

- Android APK compilation/signing in this execution environment.
- Physical-device lifecycle stress tests, crash/ANR absence, PSS/window leak thresholds.
- Golden-frame SSIM/HUD/disocclusion acceptance and the canonical eight-point SGSR2 contract.
- Adreno/Mali per-pass GPU timing, thermal behavior, and performance budgets.
- HEVC Main10/HDR10 metadata and ≤40 ms A/V sync across real devices/codecs.

Do not describe 1.1.0 as hardware-universally validated. The source and CI release pipeline are prepared; hardware acceptance remains outstanding.

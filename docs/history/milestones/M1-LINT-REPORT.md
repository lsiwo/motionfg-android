# M1 lint follow-up — translation error fixed, latest snapshot clean of errors

## Earlier report and correction

- Earlier report title: `Lint Report: 1 error and 36 warnings`.
- Android Gradle Plugin: `9.5.2`.
- Blocking issue: `MissingTranslation` at `app/res/values/values.xml:2`.
- Resource: `app_name = Motion FG`.

The subsequent user-uploaded RC9 snapshot contains a newer Lint report: **0 errors and 36 warnings**. The previous blocking diagnostic is therefore resolved in the user-side build evidence.

## Fix

`Motion FG` is the product/brand name and is intentionally identical in every locale. The default resource is now marked `translatable="false"`. This is preferable to inventing a Russian translation or maintaining duplicate locale entries for an unchanged brand name.

`tools/verify_source.py` now asserts this resource contract so the error does not silently return.

## Validation in this environment

- `python tools/verify_source.py` — PASS
- `bash verify.sh` — PASS (all existing Java/Python/GLSL/source smoke checks)
- XML parse and app_name attribute assertion — PASS
- Android `:app:lintDebug` — user-supplied report confirms 0 errors and 36 warnings; not rerun in this container.

## Remaining Lint warnings (36)

These are not build-stopping errors in the supplied report and are intentionally not suppressed or mechanically removed in M1:

1. `StaticFieldLeak` — static `MotionOverlay.active` holds an AccessibilityService/context reference. High priority; address during M2 overlay/lifecycle controller work.
2. `ClickableViewAccessibility` — draggable overlay `TextView` touch handling should expose correct click semantics; address with the M2 overlay controller.
3. `ObsoleteSdkInt` (10 occurrences) — branches target API levels below minSdk 34. Review API-isolation helpers before removing dead compatibility branches; do not mass-delete them in a build-only milestone.
4. `SetTextI18n` (5 occurrences) — formatting and concatenation in MainActivity/Ui; address during UI/l10n refactoring.
5. `RtlHardcoded` (3 occurrences) — Gravity.LEFT in MotionOverlay; address with overlay/layout pass.
6. `UnusedResources` (10 occurrences) — verify indirect/dynamic use before deleting resources.
7. `DataExtractionRules` — manifest currently disables backup; decide explicit extraction policy during release hardening.
8. `AppBundleLocaleChanges` — the project currently distributes APKs from GitHub, not Play language-split bundles; configure bundle language splitting only if AAB distribution is introduced.
9. `OldTargetApi` — targetSdk 35. Do not raise without testing the Android 16 behavior changes and verifying the release target requirements.
10. `AndroidGradlePluginVersion` / `GradleDependency` — lint suggests newer Gradle/compileSdk versions; M1 intentionally pins Gradle 9.6.0 and compileSdk 36 for reproducibility and the project's stated Android 14–16 target.
11. `DiscouragedApi` — DemoActivity is landscape-locked; review when the deterministic demo scene is made orientation-aware in M2.

No warning has been suppressed. The next Windows check is:

```powershell
.\gradlew.bat :app:verifySource :app:test :app:lintDebug
```

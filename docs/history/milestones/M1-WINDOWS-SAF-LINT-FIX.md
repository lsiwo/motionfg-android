# M1 Windows + SAF + AGP 9.5 follow-up fix

Source base: user-uploaded `MotionFG-RC9-M1-Windows-Fix(1).zip`.

## Changes

1. `tools/verify.ps1`
   - Fixed PowerShell interpolation from `$code:` to `${code}:` in the checked-command failure message.
2. `tools/build_legacy.ps1`
   - Applied the same PowerShell interpolation fix so Windows parity builds can report command failures rather than failing during script parsing.
3. `app/java/dev/lsiwo/motionfg/VideoActivity.java`
   - Checks `FLAG_GRANT_PERSISTABLE_URI_PERMISSION` before attempting to persist a SAF grant.
   - Passes only statically valid READ/WRITE permission constants to `takePersistableUriPermission`, including an explicit READ|WRITE case.
   - Avoids forwarding a computed arbitrary integer to an API whose lint contract restricts arguments to URI grant mode flags.
4. `app/build.gradle.kts`
   - Replaced deprecated `setSrcDirs(...)` calls with the AGP 9.5 `directories` mutable set API, clearing defaults and adding the original RC9 paths.
5. `tools/verify_source.py`
   - Added regression guards for the SAF permission contract, PowerShell `$code:` interpolation, and deprecated Android source-set APIs.

## Validation performed here

- `bash ./verify.sh`: PASS.
- This includes structural checks, five Java smoke tests and eight Python smoke tests.
- The new source guards passed.
- PowerShell execution and Android Gradle lint were not run in this Linux container because PowerShell, Android SDK and a Windows Gradle environment are unavailable.

## User-side remaining validation

The user's earlier lint output reported 2 errors, but only the first diagnostic (`VideoActivity.java:143`, `WrongConstant`) was shown in the pasted console output. This patch addresses that displayed diagnostic. The second lint error remains unknown until the complete lint report is supplied or `:app:lintDebug` is rerun.

After applying this patch, rerun:

```powershell
.\gradlew.bat :app:verifySource
.\gradlew.bat :app:test :app:lintDebug
.\gradlew.bat :app:verifyBuildParity
```

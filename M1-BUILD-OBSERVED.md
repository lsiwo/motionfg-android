# M1 — local build evidence (uploaded RC9 snapshot 4)

This note records artifacts present in the uploaded `MotionFG-1.0.0-rc9-Source(4).zip`.

## Confirmed from the archive

- Gradle debug APK exists (`app/build/outputs/apk/debug/app-debug.apk`, 2,946,579 bytes).
- Gradle output metadata identifies `dev.lsiwo.motionfg`, versionCode `26`, versionName `1.0.0-rc.9`, and minSdk `34`.
- Android test APK is packaged (`app-debug-androidTest.apk`, 30,758 bytes); its presence alone does not prove instrumentation tests were executed.
- Legacy APK exists (`out/MotionFG-legacy.apk`, 149,407 bytes), produced by the Windows legacy build path.
- `bash verify.sh` passes against this source tree: 5 Java smoke tests, 8 Python smoke tests, and structural checks.
- The uploaded AGP 9.5.2 Lint report records **0 errors, 36 warnings**. The previous `MissingTranslation` error is fixed by marking the unchanged product name as non-translatable.
- The Gradle APK contains four DEX shards and 18 shader assets. The legacy APK contains one DEX shard and 18 shader assets. After normalizing entry separators for analysis, all 18 asset payload hashes match.
- The Gradle and legacy APKs contain the same 155 `Ldev/lsiwo/motionfg/...` DEX class descriptors. The Gradle APK from the M1 capture predates M2.5. The current M2.5 Gradle APK intentionally includes Kotlin/Compose classes; parity now checks the shared Java renderer/capture descriptors rather than requiring the legacy Java UI and new Compose UI class sets to be identical.
- The compiled Java class coverage sets match at 45 `.class` files each.

## Newly identified parity defects

1. **Windows asset ZIP paths:** the 18 asset payload bytes match, but the supplied legacy APK still contains entry names such as `assets/shaders\flow.frag`, while Gradle uses `assets/shaders/flow.frag`. Android AssetManager expects slash-separated paths. The source script has been updated to normalize these entries before zipalign/signing; the archived legacy APK predates that source fix and must be regenerated.
2. **Kotlin runtime:** the archived APK belongs to M1 and predates the M2.5 Compose migration. Kotlin runtime classes are now expected in the Gradle APK; the legacy APK intentionally retains the old Java Activities. The parity comparator checks the unchanged renderer/capture Java core plus package metadata/assets and verifies that the Compose Activities are present in the Gradle APK.
3. **Parity comparator defects:** `source_class_files()` previously compared `AppLocale.class` against the source stem `AppLocale`, incorrectly reporting every Java source class as missing. It now uses the `.class`-less stem. DEX parity now compares application-package class descriptors rather than requiring identical shard names/counts, because AGP can add global-synthetic DEX shards.

## Not yet confirmed

- This container cannot run Windows PowerShell, AGP, Android SDK Build Tools or the Windows `verifyBuildParity` task. The updated Windows script and Kotlin opt-out therefore require a fresh Windows Gradle run.
- The archived APKs predate the latest fixes above. They are evidence of the previous build, not proof that the corrected parity task now passes.
- No instrumentation execution result XML is present; the androidTest APK was packaged but test execution is not established.
- No on-device install, MediaProjection capture session, EGL recovery, or GPU validation is included.

## Distribution hygiene

The uploaded working tree includes machine-local/generated content (`.gradle/`, `.idea/`, `local.properties`, `gradle/gradle-daemon-jvm.properties` selecting JDK 25, `app/build/`, root `build/`, `out/`, and `motionfg-local.p12`). These are excluded from the cleaned source distribution. The official wrapper JAR is retained and checksum-verified. Keep local SDK paths and signing keys on the developer machine only.


## Snapshot 5 — superseding artifact verification

The earlier "Not yet confirmed" notes above describe snapshot 4 and are
superseded for the APK artifacts contained in snapshot 5. Re-reading those
actual APKs with the corrected binary-XML comparator confirms:

- The legacy APK was produced by the native Windows build and its signature
  was verified by apksigner (as shown in the user's log).
- Both APK binary manifests contain minSdk=34 and targetSdk=35.
- The legacy and Gradle APKs match on package/version, all 3 permissions,
  all 18 slash-normalized asset paths and their SHA-256 payload hashes,
  all 45 compiled Java source classes, and all 155 application DEX
  descriptors.
- The current archived Gradle APK contains no Kotlin runtime descriptors.
- The comparator now passes on these exact archived APKs and class directories.

The remaining external confirmation is one fresh run of
`.\gradlew.bat :app:verifyBuildParity` after applying the SDK-metadata
parser patch, so the PowerShell task wrapper itself is exercised end-to-end.
This authoring environment cannot execute Windows PowerShell or the user's
Android SDK installation.

## Snapshot 6 — user-confirmed M1 parity task

After applying `M1-SDK-METADATA-FIX.md`, the user reported `BUILD SUCCESSFUL` in
response to the requested `:app:verifyBuildParity` run. This closes the M1
build-migration acceptance gate at the Gradle task level. No claim is made here
about on-device lifecycle stress tests or GPU validation; those belong to M2/M3.

## Snapshot 7 — M2.5 Compose source layout supersedes the M1 Java-only artifact note

The earlier statement that the archived Gradle APK contains no Kotlin runtime describes the M1 snapshot only. M2.5 deliberately re-enables AGP built-in Kotlin and introduces Compose screens, so the Gradle APK is now expected to contain Kotlin runtime classes. The legacy APK intentionally retains the former Java Activities. The current parity comparator checks the shared Java render/capture core and package inputs, then independently checks that each APK contains the UI implementation appropriate to its build path.

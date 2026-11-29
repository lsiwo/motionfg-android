# M1 fix — duplicate Gradle `test` task

## Root cause

`app/build.gradle.kts` registered a custom task named `test` and made it depend on `verifySource`.
The Android Gradle Plugin also creates its own `test` lifecycle task. During Android task creation,
Gradle therefore failed with `DefaultTaskContainer$DuplicateTaskException`:

`Cannot add task 'test' as a task with that name already exists.`

## Fix

- Removed the custom `tasks.register("test")` block.
- Kept the RC9 source-level smoke suite under the already-defined `:app:verifySource` task.
- Kept `:app:test` reserved for the Android Gradle Plugin.
- Updated CI, README files and migration instructions to run both tasks explicitly.
- Removed the IDE-generated `gradle/gradle-daemon-jvm.properties` that pinned the daemon to JDK 25 despite the project/CI baseline being JDK 17; added it to `.gitignore`.
- Removed `.gradle/` and `.idea/` local caches/workspace state from the distributed source archive.

## Changed files

- `.gitignore`
- `.github/workflows/android.yml`
- `app/build.gradle.kts`
- `BUILD_MIGRATION.md`
- `README.md`
- `README.ru.md`

Removed from this source snapshot:

- `gradle/gradle-daemon-jvm.properties` (machine/IDE-local JVM selection)
- `.gradle/` (generated Gradle cache)
- `.idea/` (IDE workspace and cache)

## Verification

- `bash verify.sh` — PASS.
- No custom Gradle task named `test` remains — PASS.
- CI calls `:app:verifySource` and the AGP-owned `:app:test` — PASS.
- Android Gradle configuration / APK build — NOT RUN in the authoring environment (no Gradle installation, no wrapper JAR, and no Android SDK/network access).

## Commands

```bash
./gradlew --version
./gradlew :app:verifySource :app:test :app:lintDebug
./gradlew :app:verifyBuildParity
```

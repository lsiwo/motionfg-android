# Gradle Wrapper bootstrap

The official Gradle Wrapper JAR is included at `gradle/wrapper/gradle-wrapper.jar`. Both launchers verify it against the pinned SHA-256 on every invocation. If it is absent in a source checkout, the launchers fetch it from the official Gradle source tag and verify it before execution.

Wrapper JAR SHA-256: `497c8c2a7e5031f6aa847f88104aa80a93532ec32ee17bdb8d1d2f67a194a9c7`.
Gradle 9.8.0 binary distribution SHA-256: `bafd5ce9cfaea0fbccfdc8439a1ac42fbd4cd9c89dc9a988228d8a2639a58e6c`.

The Gradle distribution itself is pinned in `gradle-wrapper.properties` and verified by `distributionSha256Sum`. A per-machine `gradle/gradle-daemon-jvm.properties` file is deliberately excluded from source releases; use the documented JDK 17 installation rather than committing a developer-specific daemon toolchain selection.

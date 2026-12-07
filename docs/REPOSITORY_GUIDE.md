# Repository structure / Структура репозитория

Stable Motion FG 1.5.2. Directory ownership and build paths are preserved.

| Path | Purpose |
| --- | --- |
| [app/](../app/) | Android production source and resources |
| [app/java/](../app/java/) | Java capture, rendering, scheduling, video and overlay |
| [app/kotlin/](../app/kotlin/) | Kotlin/Compose screens |
| [app/assets/shaders/](../app/assets/shaders/) | GLES shader assets |
| [legacy/](../legacy/) | Retained Java UI for build parity |
| [tests/](../tests/README.md) | Host regression suite and fixtures |
| [tools/](../tools/README.md) | Build, verification and profiling tools |
| [docs/](README.md) | Documentation and historical notes |
| [release-notes/](../release-notes/README.md) | Bilingual version-specific notes |
| [website/](../website/) | GitHub Pages site |
| [fdroid/](../fdroid/) | Draft package metadata |
| [.github/](../.github/) | CI, issue templates, publication |
| [gradle/](../gradle/) | Wrapper and build dependencies |
| [profile-captures/](../profile-captures/README.md) | Instructions only; raw captures stay local |

## Root contracts

- Public README and build guides retain their stable URLs.
- RELEASE_NOTES*.md mirror the current version-specific notes; RELEASE_STATUS.ru.md summarizes the published release. CHANGELOG.md is chronological history.
- M4.28-RUNTIME-SHA256.txt is the historical freeze manifest; POST-M4.28-RUNTIME-SHA256.txt records approved edits. Do not discard either.
- OPEN-SOURCE-PACKAGE-MANIFEST.txt, license and notices remain at the root for distribution.
- Gradle files, launchers, build.sh and verify.sh retain their paths.

Do not move tests/scripts without updating Linux/Windows registrations and checking build parity. Keep the two current release mirrors and static website icon synchronized. Do not commit generated APKs, keys, caches, personal logs or raw captures. `main` stays stable; [PR #33](https://github.com/lsiwo/motionfg-android/pull/33) contains separate 2.0 research.

Back: [documentation](README.md) · [project](../README.md).

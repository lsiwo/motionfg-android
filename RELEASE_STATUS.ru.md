# Статус Motion FG

## Стабильная версия 1.5.2 — 5 декабря 2026 года

- [GitHub Release v1.5.2](https://github.com/lsiwo/motionfg-android/releases/tag/v1.5.2) (не prerelease).
- [APK](https://github.com/lsiwo/motionfg-android/releases/download/v1.5.2/MotionFG-Android-1.5.2.apk) — 23 344 967 байт.
- SHA-256 по метаданным опубликованного артефакта: `5844dff90b3f73d15fbed7a1857f1722f908e60e53af64f6841a7d29aeea7631`.
- Исходный код тега: [55c41be](https://github.com/lsiwo/motionfg-android/commit/55c41be7daaffa5baf07e0e71d52a9f7f7a38fe4).
- `versionName = 1.5.2`, `versionCode = 52`, Android 14 (API 34)+, GLES 3.0; root/Magisk не требуются.
- [Русские заметки](release-notes/v1.5.2.ru.md) · [English notes](release-notes/v1.5.2.en.md).

### Что изменилось

Native: пять уровней пирамиды, базовое смещение 64 пикселя, радиусы поиска 8/4, патч 5×5 и сохранённый тайл 16 пикселей. Performance сохраняет прежний ограниченный бюджет. Единая политика качества используется при проверке памяти, прогреве и генерации. Fallback на реальные кадры и контроль дедлайна сохранены.

### Проверки и ограничения

[CI выпуска 47519994594](https://github.com/lsiwo/motionfg-android/actions/runs/47519994594): Linux и Windows verification, публикация подписанного APK — успешно. [Базовый статус проверок](docs/BASELINE.md) и [план испытаний на устройстве](docs/DEVICE-VALIDATION-RU.md).

Автоматические проверки не подтверждают фактический FPS, задержку, нагрев и качество изображения на физических устройствах. Нет заявления об эквивалентности DLSS. Native может снизить частоту генерации на устройствах, близких к пределу дедлайна.

## Разработка и архив

- `main` — стабильный код. MotionFG 2.0 исследуется отдельно в [PR #33](https://github.com/lsiwo/motionfg-android/pull/33); исследовательские функции не входят в опубликованную версию 1.5.2.
- [История версий](release-notes/README.md) · [CHANGELOG](CHANGELOG.md).
- [Архив прежнего статуса до 1.5.1](docs/history/reports/RELEASE_STATUS-through-1.5.1.ru.md).
- [Документация](docs/README.md) · [Структура репозитория](docs/REPOSITORY_GUIDE.md).

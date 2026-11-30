# Motion FG 1.3.0 — статус выпуска

## Кандидат
- `versionName`: 1.3.0
- `versionCode`: 38
- Минимальная версия: Android 13 (API 33)
- `targetSdk`: 35; графический конвейер: OpenGL ES 3.0
- Ветка разработки: `work/1.3.0-adaptive-motion-reconstruction`
- Pull request: [#22](https://github.com/lsiwo/motionfg-android/pull/22)

## Что входит в версию
- Условный расширенный coarse optical-flow поиск для FAST-профиля и сохранённые проверки достоверности движения.
- Более раннее обнаружение устойчивой задержки EGL swap и переключение на staged presentation с гистерезисом.
- Переключатель VSync, выключенный по умолчанию, с живым применением через EGL swap interval 0/1.
- Метрики интервала VSync, опоздания callback, успешной подачи кадра и отдельных motion-проходов.
- Сохранены Native/Performance и приоритет показа свежего реального кадра над накоплением задержки.

## Проверки и ограничения
- Кодовый коммит `930349cd` ранее прошёл Linux и Windows CI, Android tests, lint, build parity и runtime SHA-256 integrity.
- После финального обновления release notes и поясняющего комментария EGL выполняется повторный CI; публикация разрешена только после его успешного завершения.
- GitHub Release workflow собирает release-вариант, проверяет APK через `apksigner` и публикует его только при наличии всех четырёх secrets для существующей release identity.
- Пользователь сообщил о субъективном улучшении плавности после последних изменений; сопоставимых численных измерений FPS/latency в этом отчёте нет.
- Контрольное устройство — POCO F4 GT. CI не заменяет длительный игровой прогон, проверку нагрева и артефактов optical flow на телефоне.
- MediaProjection не предоставляет настоящие игровые motion vectors или depth buffer; полное отсутствие микрофризов не гарантируется.

Подробности: [release notes 1.3.0 (RU)](release-notes/v1.3.0.ru.md) · [release notes 1.3.0 (EN)](release-notes/v1.3.0.en.md).

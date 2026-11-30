# Motion FG 1.3.0 — выпущена

<https://github.com/lsiwo/motionfg-android/releases/tag/v1.3.0>

## Опубликованный пакет
- Версия: `1.3.0`
- `versionCode`: 38
- APK: [MotionFG-Android-1.3.0.apk](https://github.com/lsiwo/motionfg-android/releases/download/v1.3.0/MotionFG-Android-1.3.0.apk)
- SHA-256 APK: `9aa141a14b561e0da10af9432adccd98c390de38f6b5843d2e2f17cf7f274fb4`
- Подпись Release APK проверена через `apksigner`; SHA-256 сертификата совпадает с опубликованной 1.2.2: `7937af1ab713990462b10bbcb311b0e17f1fda50f010435fadc7933640be08ec`.
- Публикационный workflow: [run 46449851745](https://github.com/lsiwo/motionfg-android/actions/runs/46449851745), Linux, Windows и publish-release завершились успешно.

## Основные изменения 1.3.0
- Адаптивный coarse optical-flow поиск и ограниченный wide-rescue для FAST-профиля.
- Более раннее обнаружение устойчивой задержки EGL swap, staged presentation и гистерезис восстановления.
- Живой переключатель VSync в главном интерфейсе и игровой панели; по умолчанию выключен.
- Отдельные метрики VSync callback, VSync периода, успешного вывода и CPU submission этапов.
- Сохранены Native/Performance, Android 13+ и приоритет вывода свежего исходного кадра при перегрузке.

## Ограничения проверки
- Linux/Windows CI подтверждает тесты исходников, Android tests, lint, build parity и сборку; он не заменяет физические испытания на POCO F4 GT.
- Нет численных утверждений о приросте FPS или снижении задержки без сопоставимых измерений на устройстве.
- MediaProjection не предоставляет настоящие игровые motion vectors или depth buffer; полное отсутствие артефактов и микрофризов не гарантируется.

Подробные заметки: [RU](release-notes/v1.3.0.ru.md) · [EN](release-notes/v1.3.0.en.md).

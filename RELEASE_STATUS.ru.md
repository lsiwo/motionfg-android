# Статус Motion FG

## Стабильная версия: 1.3.0 — выпущена

<https://github.com/lsiwo/motionfg-android/releases/tag/v1.3.0>

- APK: [MotionFG-Android-1.3.0.apk](https://github.com/lsiwo/motionfg-android/releases/download/v1.3.0/MotionFG-Android-1.3.0.apk)
- SHA-256 APK: `9aa141a14b561e0da10af9432adccd98c390de38f6b5843d2e2f17cf7f274fb4`
- Подпись Release APK проверена через `apksigner`; SHA-256 сертификата: `7937af1ab713990462b10bbcb311b0e17f1fda50f010435fadc7933640be08ec`.
- Эта версия остаётся стабильным fallback и не заменяется тестовой веткой 1.4.0.

## Тестовый кандидат: 1.4.0-rc.1

Публикационная ветка: `release/1.4.0-rc.1-publish`.

<https://github.com/lsiwo/motionfg-android/releases/tag/v1.4.0-rc.1>

- `versionCode`: 39; минимальная версия Android: 14 (API 34); графический API: OpenGL ES 3.0.
- Gradle/source validator принимает строгий SemVer с prerelease-суффиксом; проверка корректно распознаёт `1.4.0-rc.1`.
- Unix и Windows legacy-сборки теперь берут `versionName` и `versionCode` напрямую из Gradle DSL, поэтому build parity не зависит от вручную обновляемых констант.
- Новый собственный GLES backend включается вручную в настройках и выключен по умолчанию.
- При прогреве, устаревшем входе или нехватке времени выводится реальный исходный кадр; при ошибке движок отключается и передаёт управление рендереру 1.3.0.
- Root, Magisk и привилегированные службы не требуются.
- Release job запускается после прохождения Linux/Windows CI, Android tests, lint, source regression suite и build parity; сборка должна сохранить опубликованный signing certificate.

## Что ещё не подтверждено

- Фактическое выполнение шейдеров на POCO F4 GT / Adreno 730 и на втором семействе GPU.
- Сопоставимое визуальное A/B, стабильность frame pacing, p50/p95/p99 задержка, доля fallback и работа под продолжительной нагрузкой.
- Тепловое/энергетическое поведение и устойчивость при давлении на память в сессии не менее 15 минут.

Прохождение CI не заменяет эти проверки. До выполнения E7/E8 версия 1.4.0-rc.1 считается тестовым кандидатом, а не стабильным универсальным релизом. Прирост FPS, снижение задержки и отсутствие графических артефактов не заявляются без измерений на устройствах.

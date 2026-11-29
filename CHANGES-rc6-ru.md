# Motion FG 1.0.0-rc.6

## Исправления компиляции по логу Termux

- `MotionEngine`: поле `closed` перенесено выше инициализатора лямбды `applyPendingLiveSettings`. Это устраняет Java `illegal forward reference` без изменения логики закрытия движка.
- `MotionOverlay`: `WindowMetrics` импортируется как `android.view.WindowMetrics`, а не как несуществующий вложенный тип `WindowManager.WindowMetrics`. Минимальная версия Android — API 30, поэтому используемый API соответствует minSdk 30.
- Версия приложения обновлена до `1.0.0-rc.6` (versionCode 23).

## Проверки

`bash verify.sh` проходит все включённые исходные и smoke-тесты. Полная Android-сборка и запуск на физическом устройстве должны быть выполнены в Termux пользователя с установленными Android SDK Platform 35 и Build Tools 35.0.1.

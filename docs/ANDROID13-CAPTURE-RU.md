# Android 13: разрешение вывода Motion FG

На Xiaomi 13 Ultra / Android 13 (API 33) Motion FG не может создать слой вывода, потому что Android Runtime блокирует скрытый метод \`SurfaceControl.Transaction.setSkipScreenshot()\`. Изменение \`targetSdk\` не устраняет блокировку, если метод входит в blocklist.

Для проверки на устройстве Google документирует временную настройку API enforcement policy: \`hidden_api_policy=1\`. Она разрешает приложениям доступ к non-SDK API и продолжает выводить предупреждения в logcat. Это глобальная настройка разработчика для всех приложений на телефоне, а не исключение только для Motion FG. Включай её только на время теста и затем восстанови исходное значение.

## 1. Разрешить ADB изменять настройки Xiaomi

Обычного переключателя USB debugging на некоторых версиях MIUI/HyperOS недостаточно.

1. На телефоне открой **Настройки → Расширенные настройки → Для разработчиков**.
2. Включи **Отладка по USB (Настройки безопасности)** (*USB debugging (Security settings)*). На некоторых сборках HyperOS похожая настройка называется **Disable permission monitoring**.
3. Подтверди предупреждения Xiaomi, отключи и снова подключи USB-кабель и подтверди новый RSA-запрос компьютера.
4. Убедись, что \`.\adb devices\` показывает устройство как \`device\`, а не \`unauthorized\`.

Если такого переключателя нет или он недоступен, прошивка может не разрешать запись защищённых настроек через ADB без дополнительных прав.

## 2. Включить временную политику hidden API

Запусти обновлённый helper из \`C:\platform-tools\`:

\`\`\`powershell
powershell -ExecutionPolicy Bypass -File .\Enable-Android13Capture.ps1 -AdbPath .\adb.exe
\`\`\`

Скрипт проверит Android API 33, сохранит исходное значение \`hidden_api_policy\` в \`%LOCALAPPDATA%\MotionFG\`, установит значение \`1\`, проверит результат и перезапустит Motion FG.

Эквивалентная команда ADB, которую документирует Android:

\`\`\`powershell
.\adb shell settings put global hidden_api_policy 1
\`\`\`

После этого открой обычный Motion FG, заново начни захват и проверь logcat. Успешное создание слоя должно сопровождаться:

\`\`\`
Created app-owned EGL output child with SKIP_SCREENSHOT
\`\`\`

## 3. Обязательно восстановить исходную настройку

После проверки выполни:

\`\`\`powershell
powershell -ExecutionPolicy Bypass -File .\Enable-Android13Capture.ps1 -AdbPath .\adb.exe -Restore
\`\`\`

Скрипт восстановит предыдущее значение; если настройки раньше не было, удалит добавленную запись. Не оставляй ослабленную политику включённой постоянно.

Если даже после включения **USB debugging (Security settings)** Xiaomi продолжает выдавать \`WRITE_SECURE_SETTINGS\` denial, ADB без дополнительных привилегий на этой прошивке не может применить настройку. Не пытайся заменять её на неофициальные \`pm grant\` для стороннего приложения: \`WRITE_SECURE_SETTINGS\` не предназначено для обычных приложений.

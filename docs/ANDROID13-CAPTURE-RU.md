# Android 13: разрешение вывода Motion FG

На Android 13 (API 33) Motion FG должен пометить только собственный слой сгенерированных кадров как \`SKIP_SCREENSHOT\`, чтобы MediaProjection продолжал захватывать игру, но не захватывал поверх неё предыдущий кадр Motion FG. В Android этот метод (\`SurfaceControl.Transaction.setSkipScreenshot()\`) скрытый и блокируется политикой non-SDK API. Изменение \`targetSdk\` само по себе блокировку не снимает.

Для Android 13 существует узкий локальный обход: добавить точечное исключение для одного метода через ADB. Root не требуется. Это настройка устройства для sideload/debug-сценария, а не общедоступный Android API.

## Включить для Xiaomi / Android 13

1. Включи USB debugging и подключи телефон к ПК.
2. Открой PowerShell в корне репозитория и выполни:

   \`\`\`powershell
   powershell -ExecutionPolicy Bypass -File .\tools\Enable-Android13Capture.ps1 -AdbPath C:\platform-tools\adb.exe
   \`\`\`

3. Скрипт проверит API 33, сохранит прежний список исключений в \`%LOCALAPPDATA%\MotionFG\`, добавит только префикс метода \`Landroid/view/SurfaceControl$Transaction;->setSkipScreenshot\`, проверит результат и остановит установленные пакеты Motion FG.
4. Открой обычное приложение Motion FG, заново включи захват и запусти игру.

Успешная инициализация должна содержать в logcat сообщение:

\`\`\`
Created app-owned EGL output child with SKIP_SCREENSHOT
\`\`\`

После этого слой вывода должен перейти в рабочее состояние; проверяй, что счётчик исходных кадров и размер поверхности не равны нулю.

## Откат

Выполни:

\`\`\`powershell
powershell -ExecutionPolicy Bypass -File .\tools\Enable-Android13Capture.ps1 -AdbPath C:\platform-tools\adb.exe -Restore
\`\`\`

Скрипт восстановит сохранённый до изменения список исключений. Если исходная настройка отсутствовала, она будет удалена.

## Ограничения

Это исключение разрешает приложению использовать один скрытый метод; API не является частью стабильного Android SDK и может измениться в обновлении прошивки. Не включай глобальное отключение всей проверки hidden API — для Motion FG достаточно указанного точечного исключения. На Android 14+ этот обход не нужен: там используется обычная публичная SurfaceView-ветка.

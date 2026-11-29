# Применение M2.5.2 к M2.5.1

1. Закрой Android Studio или останови Gradle Daemon.
2. Сделай резервную копию своей папки проекта.
3. Распакуй содержимое `MotionFG-M2.5.2-Kotlin-Compile-Fix-Patch.zip` непосредственно в корень `C:\MotionFG-1.0.0-rc9-Source`, разрешив замену файлов.
4. Не удаляй `local.properties`: в нём находится локальный путь к твоему Android SDK. Этот файл не входит в patch.
5. Убедись, что Android SDK Platform 37 установлена именно в SDK Location, указанном в Android Studio → SDK Manager.
6. Выполни команды:

```powershell
.\gradlew.bat --stop
.\gradlew.bat :app:compileDebugKotlin
.\gradlew.bat :app:verifySource :app:test :app:lintDebug
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:verifyBuildParity
```

Patch устраняет ошибки, подтверждённые в пользовательском Gradle log: несовпадающий JVM target 11/1.8 и отсутствующий импорт `android.os.Bundle`. Он не подменяет последующую проверку полноценной Android-сборкой.

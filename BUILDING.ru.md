# Сборка Motion FG 1.5.1 и release APK

## Требования

- JDK 17 или новее (`java`, `javac`, `keytool`).
- Android SDK Platform 37.
- Android SDK Build Tools 36.0.0.
- Доступ в интернет при первой сборке: Gradle Wrapper загружает Gradle 9.8.0, затем Gradle получает плагины и зависимости.
- Для установки на телефон — Android 14 / API 34 или новее.

Версии проекта: Gradle 9.8.0, Android Gradle Plugin 9.5.2, Compose compiler plugin 2.4.10, `compileSdk=37`, `buildToolsVersion=36.0.0`, `minSdk=34`, `targetSdk=35`, `versionName=1.5.1`, `versionCode=51`.

## Установка Android SDK

### Windows PowerShell

```powershell
$env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
& "$env:ANDROID_HOME\cmdline-tools\latest\bin\sdkmanager.bat" --install 'platforms;android-37.0' 'build-tools;36.0.0' 'platform-tools'
& "$env:ANDROID_HOME\cmdline-tools\latest\bin\sdkmanager.bat" --licenses
```

### Linux

```bash
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --install \
  'platforms;android-37.0' 'build-tools;36.0.0' 'platform-tools'
yes | "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --licenses
```

Не добавляй `local.properties` в Git или ZIP: путь к Android SDK у каждого компьютера свой. Gradle может использовать `ANDROID_HOME` / `ANDROID_SDK_ROOT`.

## Проверка и сборка

### Windows PowerShell

Из корня распакованного проекта:

```powershell
.\gradlew.bat --no-daemon :app:verifySource :app:test :app:lintRelease :app:assembleRelease
```

### Linux

```bash
chmod +x ./gradlew
./gradlew --no-daemon :app:verifySource :app:test :app:lintRelease :app:assembleRelease
```

Основные задачи:

- `:app:verifySource` — Java/Python source smoke/regression tests.
- `:app:test` — стандартный Android Gradle test lifecycle.
- `:app:lintRelease` — Android Lint для release-варианта.
- `:app:assembleRelease` — release APK.

Debug-вариант: `./gradlew :app:assembleDebug` (Windows: `.\gradlew.bat :app:assembleDebug`). APK появится в `app/build/outputs/apk/debug/app-debug.apk`.

## Подпись release APK

Release signing в `app/build.gradle.kts` включается только если заданы все четыре переменные окружения:

- `MOTION_FG_KEYSTORE` — полный путь к PKCS12/JKS keystore.
- `MOTION_FG_STORE_PASS` — пароль хранилища.
- `MOTION_FG_KEY_ALIAS` — alias ключа.
- `MOTION_FG_KEY_PASS` — пароль ключа.

Храни keystore вне каталога проекта (например, в `%USERPROFILE%\.android\` или `$HOME/.android/`) и не добавляй его в ZIP, Git или логи CI. Для уже опубликованного приложения используй тот же ключ, которым подписан предыдущий релиз: новый сертификат не позволит обновить установленную версию как обычное обновление.

Для новой установки ключа можно создать PKCS12-хранилище (команда запросит пароли интерактивно):

### Windows PowerShell

```powershell
$keyDir = Join-Path $HOME '.android'
New-Item -ItemType Directory -Force -Path $keyDir | Out-Null
$keyPath = Join-Path $keyDir 'motionfg-release.p12'
keytool -genkeypair -v -storetype PKCS12 -keystore $keyPath -alias motionfg -keyalg RSA -keysize 2048 -validity 10000

$secure = Read-Host 'Пароль keystore (используй тот же пароль для ключа)' -AsSecureString
$ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
try {
    $env:MOTION_FG_STORE_PASS = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr)
} finally {
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr)
}
$env:MOTION_FG_KEY_PASS = $env:MOTION_FG_STORE_PASS
$env:MOTION_FG_KEY_ALIAS = 'motionfg'
$env:MOTION_FG_KEYSTORE = $keyPath

.\gradlew.bat --no-daemon :app:verifySource :app:test :app:lintRelease :app:assembleRelease
```

### Linux

```bash
mkdir -p "$HOME/.android"
export MOTION_FG_KEYSTORE="$HOME/.android/motionfg-release.p12"
export MOTION_FG_KEY_ALIAS=motionfg
keytool -genkeypair -v -storetype PKCS12 -keystore "$MOTION_FG_KEYSTORE" \
  -alias "$MOTION_FG_KEY_ALIAS" -keyalg RSA -keysize 2048 -validity 10000
read -rsp 'Пароль keystore: ' MOTION_FG_STORE_PASS; echo
export MOTION_FG_KEY_PASS="$MOTION_FG_STORE_PASS"
export MOTION_FG_STORE_PASS MOTION_FG_KEY_PASS
./gradlew --no-daemon :app:verifySource :app:test :app:lintRelease :app:assembleRelease
```

Если переменные подписи не заданы полностью, Gradle создаст `app-release-unsigned.apk`. Это неподписанный артефакт. При настроенной подписи ожидается `app-release.apk`.

## Где найти и проверить APK

Release-артефакты находятся в `app/build/outputs/apk/release/`.

```powershell
Get-ChildItem .\app\build\outputs\apk\release\*.apk
& "$env:ANDROID_HOME\build-tools\36.0.0\apksigner.bat" verify --verbose --print-certs .\app\build\outputs\apk\release\app-release.apk
```

Linux:

```bash
ls -lh app/build/outputs/apk/release/*.apk
"$ANDROID_HOME/build-tools/36.0.0/apksigner" verify --verbose --print-certs \
  app/build/outputs/apk/release/app-release.apk
```

Установить подписанную сборку на подключённое устройство можно через `adb install -r <путь-к-apk>`.

## Дополнительная проверка Build Parity

В проекте сохранён прежний Java build-путь в `legacy/java` для сравнения с Compose/Gradle-сборкой. Дополнительная проверка необязательна для обычной release-сборки:

```powershell
.\gradlew.bat --no-configuration-cache :app:verifyBuildParity
```

Она запускает legacy parity-сборку. Её временный локальный ключ хранится внутри игнорируемой папки `out/build/`, а не в корне проекта. `build.sh` — вспомогательная контрольная цепочка, не основной способ собрать релиз.

Сжатие/minify для release пока выключено намеренно: включать его следует только после device/instrumentation проверки, чтобы не маскировать проблемы reflection/Android lifecycle. Не меняй это значение только ради уменьшения APK без регрессионной проверки.

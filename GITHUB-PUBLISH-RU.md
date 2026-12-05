# Публикация Motion FG в GitHub

Репозиторий: `https://github.com/lsiwo/motionfg-android`. Ветка разработки — `main`, релизы публикуются по тегу `v<versionName>`.

## 1. Подготовка

```bash
git clone https://github.com/lsiwo/motionfg-android.git
cd motionfg-android
git switch main
git pull --ff-only origin main
```

Требуется JDK 17, Android SDK Platform 37 и Build Tools 36.0.0 для полной Gradle-сборки. Проверки исходников без Android SDK:

```bash
python3 tools/verify_source.py
bash -n verify.sh build.sh
python3 -m py_compile tools/*.py tests/*.py
```

Полная локальная проверка:

```bash
./gradlew --no-daemon :app:verifySource :app:test :app:lintDebug :app:verifyBuildParity
```

На Windows используйте `.\gradlew.bat` и `tools\verify.ps1`.

## 2. Версия и коммит

Перед релизом проверьте, что версия совпадает во всех местах:

- `app/build.gradle.kts`: `versionCode` и `versionName`;
- `app/res/values/strings.xml` и `app/res/values-ru/strings.xml`: `app_release_version`;
- `release-notes/v<version>.en.md` и `release-notes/v<version>.ru.md`;
- `CHANGELOG.md`, `RELEASE_NOTES.md`, `RELEASE_NOTES.ru.md`, `RELEASE_STATUS.ru.md`.

```bash
git add -A
git diff --cached --check
git status --short
git commit -m "Release Motion FG 1.5.2"
git push origin main
```

## 3. Тег и публикация

CI (`.github/workflows/android.yml`) на теге собирает подписанный release APK, проверяет совпадение сертификата с опубликованной v1.3.0 и создаёт GitHub Release с двуязычным описанием:

```bash
git tag -a v1.5.2 -m "Motion FG 1.5.2"
git push origin v1.5.2
```

Для подписи в GitHub Secrets должны быть заданы `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_PASSWORD` и `ANDROID_KEY_ALIAS`. Без них release job завершится ошибкой до публикации.

## 4. Сайт

Workflow `.github/workflows/pages.yml` публикует `website/` при изменениях в `main` или вручную. В **Settings → Pages** должен быть выбран источник **GitHub Actions**. Ожидаемый адрес: `https://lsiwo.github.io/motionfg-android/`.

## 5. Безопасность

- Не добавляйте в Git keystore, `.p12`, пароли, `.env`, личные скриншоты или сырые диагностические файлы.
- Сырой `profile-captures/` намеренно исключён; оставлена только инструкция.
- `motionfg-local.p12`, если он был в старой рабочей копии, удалите и считайте скомпрометированным.
- F-Droid metadata в `fdroid/metadata/` — черновик, не подтверждение публикации.

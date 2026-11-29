# Публикация Motion FG в вашу ветку GitHub

Этот пакет содержит только файлы проекта и не содержит `.git`. Чтобы сохранить историю и текущую ветку, накладывайте его поверх локального клона репозитория, а не создавайте новый репозиторий из ZIP.

## 1. Подготовить рабочую копию

```bash
git clone https://github.com/lsiwo/motionfg-android.git
cd motionfg-android
git fetch origin
git switch <имя-вашей-ветки>
git pull --ff-only origin <имя-вашей-ветки>
```

Если репозиторий уже клонирован, пропустите `git clone` и перейдите в его каталог.

## 2. Наложить DROP-IN ZIP

Распакуйте `MotionFG-Open-Source-1.1.1-Refresh.zip` **в корень клона** с заменой файлов. Не распаковывайте ZIP поверх `.git`. Архив не содержит папки-обёртки, поэтому `README.md`, `app/`, `.github/` и `website/` должны оказаться прямо в корне репозитория.

Проверьте список изменений и убедитесь, что ваши локальные изменения не были случайно перезаписаны. После проверки `.gitignore` удалите из Git index только те ранее отслеживаемые файлы, которые теперь явно игнорируются (например, кэши и APK); рабочие файлы на диске при этом сохраняются:

```bash
git status --short
git diff --stat
git diff -- .gitignore README.md README.ru.md
git ls-files -ci --exclude-standard -z | xargs -0 -r git rm --cached --
```

Команда последняя массово снимает с отслеживания все файлы, подходящие под новые ignore-правила. Проверьте список staged deletions перед коммитом; затем `git add -A` добавит обратно все разрешённые исходники и `profile-captures/README.md`.

Для **Windows PowerShell** используйте вместо Bash-команды:

```powershell
git ls-files -ci --exclude-standard | ForEach-Object { if ($_){ git rm --cached --ignore-unmatch -- $_ } }
git add -A
```

## 3. Проверить и закоммитить

Требуется JDK 17, Android SDK Platform 37 и Build Tools 36.0.0 для полной Gradle-сборки. На первом этапе можно выполнить проверки исходников без Android SDK:

```bash
python3 tools/verify_source.py
python3 tests/OverlayLiveSettingsAndSystemUiSmokeTest.py
bash -n verify.sh build.sh
python3 -m py_compile tools/verify_source.py tests/*.py
```

Затем, при установленном Android SDK:

```bash
./gradlew --no-daemon :app:verifySource :app:test :app:lintDebug :app:verifyBuildParity
```

После проверки:

```bash
git add -A
git diff --cached --check
git status --short
git commit -m "Prepare Motion FG 1.1.1 open-source release"
git push origin <имя-вашей-ветки>
```

## 4. Включить сайт

После push откройте **Settings → Pages** репозитория и выберите **GitHub Actions** в качестве Build and deployment source. Workflow `.github/workflows/pages.yml` публикует содержимое `website/` при изменениях в `main` или через ручной запуск. Если вы публикуете сначала в отдельную ветку, сайт автоматически не развернётся, пока workflow не будет запущен из `main`; при необходимости откройте workflow в Actions и выберите Run workflow после merge.

Ожидаемый адрес: `https://lsiwo.github.io/motionfg-android/`.

## 5. Безопасность и релиз

- Не добавляйте в Git keystore, `.p12`, пароли, `.env`, личные скриншоты или сырые диагностические файлы.
- Сырой `profile-captures/` намеренно исключён; оставлена только инструкция.
- `motionfg-local.p12`, если он был в вашей старой рабочей копии, удалите и считайте скомпрометированным. Если он использовался для распространённых APK, создайте новую signing identity и обновите её в GitHub Secrets.
- Для подписанного релиза настройте secrets, перечисленные в `M7-RELEASE-PREFLIGHT.md`, и только после проверки создайте тег `v1.1.1`.
- F-Droid metadata в `fdroid/metadata/` — черновик, не подтверждение публикации.

Публикация в GitHub из среды подготовки не выполнялась; описанные команды выполняются в вашем локальном клоне с вашими учётными данными.

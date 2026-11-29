# M6 — как применить DROP-IN

1. Сделай резервную копию проекта.
2. Распакуй `MotionFG-M6-CUMULATIVE-DROP-IN.zip` непосредственно в корень проекта с заменой файлов.
3. Убедись, что в репозитории/архиве нет `motionfg-local.p12`, других `.p12`, `.jks` или `.keystore`.
4. Запусти:

```bash
python3 tools/verify_source.py
bash -n verify.sh
python3 -m py_compile tools/verify_source.py
./gradlew --no-daemon :app:verifySource :app:test :app:lintDebug :app:verifyBuildParity
```

5. Для релизного CI добавь GitHub Secrets, перечисленные в `M6-RELEASE-PREFLIGHT.md`. Не создавай локальный ключ в проекте.
6. Только после зелёных Linux/Windows CI и проверки signing fingerprint создавай tag `v1.1.0`.

В этом ZIP нет готового APK и нет signing key. APK публикуется tag workflow из GitHub Actions secrets.

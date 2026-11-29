MotionFG 1.1.1 — исправление runtime-freeze guard и API-34 проверки

Применение:
1. Сделайте резервную копию каталога проекта.
2. Распакуйте содержимое ZIP в корень проекта с заменой файлов.
3. Выполните из корня проекта:
   python tools/verify_source.py
   python tests/M4_25RuntimeDeltaSmokeTest.py
   python tests/M4_28RuntimeFreezeSmokeTest.py
   python tests/PerformanceHintSessionSourceSmokeTest.py
   python tests/OverlayLiveSettingsAndSystemUiSmokeTest.py
   python tests/PublicRepositoryHygieneSmokeTest.py
4. Затем повторите Gradle-проверку и сборку release APK на вашей Windows-машине.

Что исправлено:
- Историческая ведомость M4.28 сохранена без изменений.
- POST-M4.28 manifest теперь точно закрепляет текущие версии CaptureService.java,
  MotionEngine.java и MotionOverlay.java, включая изменения 1.1.1/API-34.
- Freeze guard проверяет точные SHA-256 и не отключён.
- PerformanceHintSessionSourceSmokeTest теперь соответствует используемому в коде
  System.nanoTime() для измерения длительности; вызов SystemClock.uptimeNanos()
  требовал API 35 и несовместим с minSdk 34.

Проверки в среде подготовки:
- verify_source.py: PASS
- M4_25RuntimeDeltaSmokeTest.py: PASS
- M4_28RuntimeFreezeSmokeTest.py: PASS
- PerformanceHintSessionSourceSmokeTest.py: PASS
- OverlayLiveSettingsAndSystemUiSmokeTest.py: PASS
- PublicRepositoryHygieneSmokeTest.py: PASS
- verify.sh: не завершён в отведённое время; после успешного прохождения ранних
  тестов процесс был остановлен на серии M4.x shader tests. Это не трактуется как PASS.
- Android Gradle build / lintRelease / APK signing / device tests: здесь не выполнялись.

Этот ZIP — drop-in patch для загруженного проекта 1.1.1 (versionCode 28), а не полный
исходный проект и не готовый APK.

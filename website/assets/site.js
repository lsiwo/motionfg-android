(() => {
  const translations = {
    ru: {
      skip:"Перейти к содержимому", navFeatures:"Возможности", navHow:"Как работает", navLimits:"Ограничения", download:"Скачать",
      eyebrow:"ANDROID · OPEN SOURCE · GPU-BASED", heroTitle:"Больше плавности.<br><em>Под контролем.</em>",
      heroLead:"Motion FG захватывает изображение игры через системный захват экрана Android, оценивает движение на GPU и формирует промежуточные кадры. На Android 14+ можно выбрать отдельное приложение.",
      getRelease:"Открыть релизы", viewSource:"Исходный код", heroNote:"Android 13+ · Без root · OpenGL ES 3.0",
      previewTitle:"Быстрые настройки", previewGame:"Игра / вывод", previewAdaptive:"Адаптивная генерация", previewTarget:"Целевой FPS", previewScale:"Профиль качества", visualCaption:"Концептуальная иллюстрация интерфейса",
      featuresEyebrow:"ВОЗМОЖНОСТИ", featuresTitle:"Графический конвейер<br>на устройстве", featuresIntro:"Захват, оценка движения, интерполяция и вывод выполняются локально — без отправки видеопотока на сервер.",
      feature1Title:"Настройки во время игры", feature1Text:"Открывай панель FG поверх игры, меняй целевой FPS, множитель, профиль качества и режим задержки без перезапуска сессии.",
      feature2Title:"Оценка движения", feature2Text:"Двухмасштабный поиск, проверка согласованности векторов и карта надёжности помогают снижать ошибки на границах объектов.",
      feature3Title:"Профили качества", feature3Text:"Native, Quality, Balanced и Performance регулируют размер захвата и баланс GPU-нагрузки.",
      feature4Title:"Адаптивная частота", feature4Text:"Целевые режимы 15–240 FPS ограничиваются частотой экрана и доступным GPU-бюджетом; видимая частота зависит от дисплея и композитора Android.",
      feature5Title:"Видео и HDR", feature5Text:"Отдельный режим экспорта MP4 с доступными аппаратными кодеками, цветовыми режимами и аудиодорожкой.",
      howEyebrow:"КАК ЭТО РАБОТАЕТ", howTitle:"От кадра игры<br>к новому кадру", howText:"Приложение получает готовое изображение через MediaProjection. Выбор одного приложения доступен в системном окне Android 14+; на Android 13 стандартный захват может включать весь дисплей. Android не передаёт Motion FG игровые motion vectors или depth buffer — движение оценивается по двум готовым изображениям.",
      step1Title:"Разрешение захвата", step1Text:"На Android 14+ пользователь может выбрать одно приложение; Android 13 использует стандартное системное подтверждение захвата экрана, которое может захватывать весь дисплей.", step2Title:"Анализ на GPU", step2Text:"OpenGL ES оценивает движение и отбрасывает ненадёжные соответствия.", step3Title:"Интерполяция", step3Text:"Между реальными захваченными кадрами строится промежуточная фаза.", step4Title:"Наложение", step4Text:"Результат выводится через отдельное окно наложения; элементы Android System UI остаются системными.",
      limitsEyebrow:"ПРОЗРАЧНО О ТЕХНОЛОГИИ", limitsTitle:"Что важно знать", limitsIntro:"Frame generation по изображениям имеет фундаментальные ограничения. Мы явно указываем их вместо обещаний идеального результата.",
      limit1Title:"HUD и частицы", limit1Text:"Текст интерфейса, прозрачность, частицы, motion blur, перекрытия и резкие смены сцены могут вызывать ghosting и артефакты.",
      limit2Title:"Не FPS монитора", limit2Text:"Счётчик отражает завершённые GPU-кадры. SurfaceFlinger и физическая частота дисплея ограничивают реальную видимую частоту.",
      limit3Title:"Задержка захвата", limit3Text:"MediaProjection, GPU и композиция Android добавляют задержку. Low latency — компромисс планировщика, а не устранение задержки.",
      limit4Title:"Различия устройств", limit4Text:"Результат зависит от GPU, драйвера, теплового состояния, частоты экрана и доступных codec capabilities.",
      releaseEyebrow:"OPEN SOURCE", releaseTitle:"Изучай. Тестируй. Улучшай.", releaseText:"Исходники, история изменений, инструкции по сборке и обсуждение дефектов доступны в репозитории.",
      sourceButton:"Открыть GitHub ↗", issuesButton:"Сообщить о проблеме ↗", footerText:"Открытый Android-проект. MIT License. Неофициальная технология генерации кадров на основе захваченных изображений.", releases:"Релизы"
    },
    en: {
      skip:"Skip to content", navFeatures:"Features", navHow:"How it works", navLimits:"Limitations", download:"Download",
      eyebrow:"ANDROID · OPEN SOURCE · GPU-BASED", heroTitle:"Smoother motion.<br><em>On your terms.</em>",
      heroLead:"Motion FG captures an Android game through the system screen-capture flow, estimates motion on the GPU and renders intermediate frames. Android 14+ can select a single app.",
      getRelease:"View releases", viewSource:"Source code", heroNote:"Android 13+ · No root · OpenGL ES 3.0",
      previewTitle:"Quick settings", previewGame:"Game / output", previewAdaptive:"Adaptive generation", previewTarget:"Target FPS", previewScale:"Quality profile", visualCaption:"Conceptual interface illustration",
      featuresEyebrow:"FEATURES", featuresTitle:"An on-device<br>graphics pipeline", featuresIntro:"Capture, motion estimation, interpolation and presentation run locally — no video stream is sent to a server.",
      feature1Title:"Live in-game controls", feature1Text:"Open the FG panel over a game and change target FPS, multiplier, quality profile and latency mode without restarting the session.",
      feature2Title:"Motion estimation", feature2Text:"Two-scale search, vector-consistency checks and a reliability map help reduce errors around object boundaries.",
      feature3Title:"Quality profiles", feature3Text:"Native, Quality, Balanced and Performance profiles control capture size and GPU workload.",
      feature4Title:"Adaptive cadence", feature4Text:"15–240 FPS targets are bounded by display refresh and available GPU budget; visible presentation still depends on the display and Android compositor.",
      feature5Title:"Video and HDR", feature5Text:"A separate MP4 export mode uses available hardware codecs, color modes and audio tracks.",
      howEyebrow:"HOW IT WORKS", howTitle:"From a game frame<br>to an in-between frame", howText:"The app receives a completed image through MediaProjection. Android 14+ offers single-app selection; the standard Android 13 flow may capture the full display. Android does not expose game-engine motion vectors or depth to Motion FG — motion is estimated from two completed images.",
      step1Title:"Capture consent", step1Text:"Android 14+ lets the user pick one app; Android 13 uses the standard screen-capture consent flow, which may capture the full display.", step2Title:"GPU analysis", step2Text:"OpenGL ES estimates motion and rejects unreliable matches.", step3Title:"Interpolation", step3Text:"An intermediate phase is reconstructed between two real captured frames.", step4Title:"Overlay output", step4Text:"The result is presented in a separate overlay window; Android System UI remains system-owned.",
      limitsEyebrow:"TECHNOLOGY, EXPLAINED", limitsTitle:"What to expect", limitsIntro:"Image-based frame generation has inherent limits. We document them rather than promise perfect results.",
      limit1Title:"HUD and particles", limit1Text:"UI text, transparency, particles, motion blur, occlusions and scene cuts can produce ghosting and other artifacts.",
      limit2Title:"Not display FPS", limit2Text:"The counter reports completed GPU frames. SurfaceFlinger and physical display refresh bound visible presentation.",
      limit3Title:"Capture latency", limit3Text:"MediaProjection, GPU processing and Android composition add latency. Low latency changes scheduling; it does not remove capture delay.",
      limit4Title:"Device differences", limit4Text:"Results depend on the GPU, driver, thermal state, display refresh and available codec capabilities.",
      releaseEyebrow:"OPEN SOURCE", releaseTitle:"Explore. Test. Improve.", releaseText:"Source code, changelog, build instructions and issue discussions are available in the repository.",
      sourceButton:"Open GitHub ↗", issuesButton:"Report an issue ↗", footerText:"Open Android project. MIT License. Image-based frame generation; not affiliated with game engine vendors.", releases:"Releases"
    }
  };
  const button = document.getElementById('language-toggle');
  if (!button) return;
  const setLanguage = (language) => {
    const dictionary = translations[language];
    document.documentElement.lang = language;
    document.querySelectorAll('[data-i18n]').forEach((node) => {
      const key = node.getAttribute('data-i18n');
      if (dictionary[key] !== undefined) node.innerHTML = dictionary[key];
    });
    button.textContent = language === 'ru' ? 'EN' : 'RU';
    button.setAttribute('aria-pressed', language === 'en' ? 'true' : 'false');
    try { localStorage.setItem('motionfg-language', language); } catch (_) { /* private browsing */ }
  };
  let initial = 'ru';
  try { initial = localStorage.getItem('motionfg-language') || 'ru'; } catch (_) { /* private browsing */ }
  setLanguage(initial === 'en' ? 'en' : 'ru');
  button.addEventListener('click', () => setLanguage(document.documentElement.lang === 'ru' ? 'en' : 'ru'));
})();

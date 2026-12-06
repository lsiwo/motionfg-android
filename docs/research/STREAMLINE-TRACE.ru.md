# Реверс-инжиниринг DLSS по открытому коду Streamline

Исследованный снимок — Streamline `625db07d4bca5abc67d781c42af7e7fb0761f1b6`. Идентификаторы ниже связывают выводы с первичным кодом и экспериментами. CONFIRMED относится к конкретному открытому пути либо к явно описанному контракту. INFERRED обозначает вывод из этого контракта, HYPOTHESIS — проверяемое предположение, OBSERVED — результат измерения целевой системы с исходной трассой. На этом этапе RTX-измерений нет.

## 1. Как ресурсы доходят до потребителя

**SL-01 · CONFIRMED.** Путь тегов начинается с `slSetTagForFrame`. Хранилище ищет запись по номеру кадра и паре `(bufferType, viewportId)`. Ресурс с тем же типом из соседнего кадра либо другого viewport не взаимозаменяем. Локальные теги вызова и теги кадра имеют разные пути поиска. Тег несёт реальный extent, состояние ресурса и срок действия. Выходные теги исключены из клонирования, поскольку потребителю нужен исходный целевой ресурс приложения. [Поиск и жизненный цикл тегов][tags]

**SL-02 · CONFIRMED.** Для входного тега, который нужен подключённому плагину до Present, Streamline может клонировать ресурс с более коротким сроком жизни. Ветка копирования требует валидный command buffer и выделяет копию через пул. Если вход нужен лишь до Evaluate, копирование требуется для нелокального `eOnlyValidNow`. `eValidUntilPresent` устраняет этот конкретный повод для копии, но DXGI/Vulkan всё равно имеют собственные правила синхронизации, а после Present выходной потребитель может продолжать работу с данными. [Код копирования][copied] · [Правила тегирования FG][fg-tags] · [Fence владения][fg-fence]

**Следствие для независимого MotionFG · INFERRED.** Идентичность кадра и готовность буфера — разные свойства. Метаданные кадра должны содержать session generation, source frame ID, время захвата, geometry/color description. Слот переиспользуется по завершению чтения потребителями. Смена геометрии, цвета или контекста инвалидирует историю и образует новую эпоху. Capture timestamp, timestamp планируемого показа и момент фактического показа хранятся отдельно.

## 2. Super Resolution и DLAA

**SR-01 · CONFIRMED.** `sl.dlss` читает режим и настройки для viewport. Отсутствие feature handle либо изменение режима, размера **выхода** или пресетов ведёт к созданию/замене handle и установке reset в общих константах. Затем Evaluate получает tagged render-size color, целевой output color, depth и motion vectors. Адаптер выставляет resource transitions, передаёт NGX reset, motion scale, jitter, exposure и subrect, затем вызывает EvaluateFeature. Общая обёртка отправляет работу в соответствующий NGX D3D11/D3D12/Vulkan entry point. [Создание и сброс][sr-create] · [Теги Evaluate][sr-tags] · [Параметры Evaluate][sr-eval] · [Переход в NGX][ngx]

**SR-02 · CONFIRMED.** Общие константы задают jitter в пикселях. Внешний scale нормализует компоненты движения, а адаптер передаёт NGX множители `scaleX × renderWidth`, `scaleY × renderHeight`, если не подготовил уже пиксельное поле. Например, для render extent 1920×1080 поле в пикселях подаётся с `mvecScale=(1/1920,1/1080)`, и внутренний масштаб Evaluate становится `(1,1)`. У флага `motionVectorsJittered` отдельная семантика при создании feature. Exposure texture, pre-exposure и exposure scale также отдельные входы. При отсутствии exposure texture либо явном запросе используется auto exposure. [Общие константы][consts] · [Масштаб и Evaluate][sr-eval] · [Флаги и экспозиция][sr-flags]

**SR-03 · CONFIRMED.** В открытом адаптере есть путь восстановления части движения от камеры. При `cameraMotionIncluded=false` он строит RG16F-поле, подаёт depth, `clipToPrevClip` и векторы объекта в публичный compute shader. Для ветки восстановления shader берёт центр текущего пикселя, строит clip-координаты с глубиной и проектирует их в предыдущий кадр. После экранного преобразования и знака записи получается `(uvPrevious − uvCurrent) × (width,height)`, то есть смещение **текущий → предыдущий** для этой ветки, в координатах текстуры с Y вниз. Путь штатно переданных векторов следует собственной конвенции интеграции и использует масштаб. Формулу этой ветки нельзя автоматически переносить на двунаправленное поле MotionFG или считать универсальной для любых ресурсов Streamline. [Подготовка поля][sr-camera] · [Compute shader][mvec]

**SR-04 · CONFIRMED.** DLAA представлен режимом и отдельным пресетом в том же интерфейсе DLSS. В данном контуре он использует вызов Evaluate и native output. Публичный адаптер передаёт пресеты и управляющие параметры за границу NGX. Видимый код доказывает существование состояния feature и передачи reset, но не определяет накопление истории, веса модели или правила rejection внутри NGX. [Режимы и пресеты][sr-api] · [Параметры и вызов][sr-eval]

**SR-05 · INFERRED.** Для независимого Android SR разумен интерфейс `spatial current + reprojected validated history`: в прямой интеграции history семплируется в координатах `current + backMotion`, а при MediaProjection backMotion оценивается по изображениям. В независимом дизайне вес истории зависит от согласованности движения, экспозиции, валидности в границах и смены сцены. Эти операции — варианты для проверки; внутренний фильтр DLSS ими не доказан.

## 3. FG/MFG и каденция

**FG-01 · CONFIRMED.** Интерфейс DLSS-G связывает tagged depth, dense motion vectors, HUD-less color и при наличии UI alpha либо premultiplied RGBA с тем же кадром, который указывают Present-маркеры. Для UI, поданного отдельно, формула композиции `UI.rgb + (1 − UI.a) × scene.rgb`. У UI и HUD-less должны совпадать цветовой тракт и геометрия backbuffer. Несовпадение ID диагностируется как отсутствие common constants для кадра. [Ресурсы и композиция][fg-tags] · [Frame ID и Reflex][fg-reflex]

**FG-02 · CONFIRMED.** DXGI interposer получает before hooks, передаёт им исходный swap chain и флаг `skip`, вызывает штатный `Present` только если hook его не заменил, затем вызывает after hooks по правилам tracker. Конкретный код `sl.dlss_g.dll` в публичной сборке отсутствует. Руководство FG отдельно описывает асинхронный перехват DXGI Present и Vulkan Present/Acquire, дополнительную очередь представления и возможность пропуска синтетического кадра в пользу реального. Эти свойства взяты из контракта, а не реконструированы из внутреннего кода плагина. [DXGI before/after][dxgi] · [Граница исходного кода][readme] · [Асинхронные ошибки][fg-async] · [Каденция и пропуск][fg-pacing] · [Отдельная очередь][fg-queue]

**FG-03 · CONFIRMED.** Для Vulkan потребитель FG ожидает binary semaphore, переданный в `VkPresentInfoKHR`; DLSS-G сигнализирует acquire semaphore после отправки своей работы. Отдельно `inputsProcessingCompletionFence` и значение, полученное через `slDLSSGGetState` на present thread, защищают ранее тегированные входы от изменений и освобождения на другой очереди. В режиме `eBlockNoClientQueues` для Vulkan это относится ко всем очередям клиента. Возврат из CPU-вызова Present, порядок сигналов и завершение чтения входа — три отдельных события. [Vulkan acquire/present][fg-vk] · [Синхронизация входов][fg-fence]

**FG-04 · CONFIRMED.** `numFramesToGenerate` задаёт запрошенное число вставок между рендерами, `numFramesToGenerateMax` — поддерживаемую верхнюю границу, а `numFramesActuallyPresented` в заголовке описан как счётчик с предыдущего `GetState`. Формула руководства «FPS приложения × значение» предполагает опрос один раз на кадр приложения. Для нерегулярного опроса сохраняются время и интервал опроса с числом базовых кадров; сравнение выполняется по суммарным счётчикам в одном окне. Возможность Dynamic MFG проверяется отдельно. [Options и State][fg-api] · [Число показов][fg-pacing]

**FG-05 · CONFIRMED.** В документации ASCD для FG использует тройку camera right/up/forward, проверяет ортонормальность матрицы и аннотирует reset для пары. Невалидная матрица отключает детектор. Фактический порог и внутренний алгоритм по открытым материалам неизвестны. MediaProjection не предоставляет эти векторы камеры; image-space scene cut с фотометрическими признаками следует отдельно проверять на вспышках и панорамах. [ASCD][fg-ascd]

**FG-06 · INFERRED.** Независимый дизайн должен разделять оценку пары и план выдачи. Пара `A,B` несёт поля движения в обе стороны, карты надёжности и эпоху. Планировщик может вычислять фазу по source timeline, округлять её к доступным output slots и отбрасывать просроченную вставку. Выбор промежуточного кадра по правилу `1/(k+1), …, k/(k+1)` подходит как контрольная реализация. Для точных внутренних фаз DLSS-G требуются наблюдения на RTX.

## 4. Reflex и Ray Reconstruction

**RX-01 · CONFIRMED.** В открытом коде `slReflexSleep(frame)` передаёт sleep marker и FrameToken в `slSetData`; обработчик вызывает `compute->sleep()`. PCL-маркеры привязаны к frame ID; `PresentStart` используется в связанной логике кадра. Для DXGI с FG контракт явно назначает владельца waitable object, чтобы игра и SL pacer не конкурировали за один сигнал. События PCL/Present нужны для корреляции, а ровность показа руководство рекомендует оценивать по интервалам изменения изображения на дисплее. [Reflex dispatch][reflex-api] · [Обработчик][reflex-handler] · [Владелец waitable object][fg-wait] · [Показ на дисплее][fg-pacing]

**RR-01 · CONFIRMED.** `sl.dlss_d` собирает отдельный набор ресурсов, включая diffuse/specular albedo, normal/roughness и спецканалы отражений. Публичный адаптер получает optional specular motion vectors и hit distance раздельными тегами, ставит ресурсные состояния и передаёт их отдельными параметрами в NGX. Руководство описывает два варианта для движения бликов: прямые specular vectors или hit distance с матрицами. Для RR также передаются reset, jitter и motion scale; выход — денойзированный full-resolution color. Состояние денойзера и фильтр бликов внутри Evaluate остаются вне открытого пути. [Теги RR][rr-tags] · [Параметры RR][rr-eval] · [Руководство RR][rr-guide]

## 5. Применимость к целевым путям

| Механизм | MediaProjection Android | Прямая интеграция с рендерером | Статус |
| --- | --- | --- | --- |
| Frame ID, ресурсные слоты и fences | Собственные ID, GPU fence, timestamp и ограниченный пул | ID симуляции, GPU submission и present следует связывать явно | INFERRED из SL-01/02, FG-03 |
| SR reprojection | Оценка 2D motion и confidence, неизвестная jitter-фаза | Depth, camera matrices, jitter, motion vectors и exposure можно передать явно | INFERRED из SR-01–03 |
| HUD и disocclusion | Эвристика маски и асимметричная надёжность переноса областей | Слой UI и глубина улучшают определимость | INFERRED из FG-01/05 |
| Асинхронный pacing | Собственные очередь, дедлайны и статистика; Android-композитор управляет физическим показом | Больше контроля над submission в пределах платформы | INFERRED из FG-02/04 и RX-01 |
| Ray Reconstruction | Сведённые пиксели не содержат noisy ray samples и G-buffer | Возможен отдельный входной контракт для рейтрейсинга | INFERRED из RR-01 |

[readme]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/README.md#L71
[tags]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/source/plugins/sl.common/resourceTaggingForFrame.cpp#L250-L322
[copied]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/source/plugins/sl.common/resourceTaggingForFrame.cpp#L149-L212
[consts]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/include/sl_consts.h#L185-L241
[sr-create]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/source/plugins/sl.dlss/dlssEntry.cpp#L330-L376
[sr-flags]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/source/plugins/sl.dlss/dlssEntry.cpp#L391-L409
[sr-tags]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/source/plugins/sl.dlss/dlssEntry.cpp#L510-L527
[sr-camera]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/source/plugins/sl.dlss/dlssEntry.cpp#L578-L642
[sr-eval]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/source/plugins/sl.dlss/dlssEntry.cpp#L683-L738
[sr-api]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/include/sl_dlss.h#L35-L80
[mvec]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/shaders/mvec.hlsl#L23-L42
[ngx]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/source/plugins/sl.common/commonEntry.cpp#L773-L795
[dxgi]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/source/core/sl.interposer/dxgi/dxgiSwapchain.cpp#L253-L288
[fg-tags]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/docs/ProgrammingGuideDLSS_G.md#L227-L293
[fg-api]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/include/sl_dlss_g.h#L75-L184
[fg-async]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/docs/ProgrammingGuideDLSS_G.md#L626-L633
[fg-reflex]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/docs/ProgrammingGuideDLSS_G.md#L682-L689
[fg-wait]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/docs/ProgrammingGuideDLSS_G.md#L761-L769
[fg-pacing]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/docs/ProgrammingGuideDLSS_G.md#L771-L831
[fg-fence]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/docs/ProgrammingGuideDLSS_G.md#L893-L904
[fg-vk]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/docs/ProgrammingGuideDLSS_G.md#L906-L934
[fg-queue]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/docs/ProgrammingGuideDLSS_G.md#L982-L988
[fg-ascd]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/docs/ProgrammingGuideDLSS_G.md#L1052-L1079
[reflex-api]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/source/plugins/sl.reflex/reflexEntry.cpp#L904-L909
[reflex-handler]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/source/plugins/sl.reflex/reflexEntry.cpp#L348-L405
[rr-tags]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/source/plugins/sl.dlss_d/dlss_dEntry.cpp#L539-L597
[rr-eval]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/source/plugins/sl.dlss_d/dlss_dEntry.cpp#L857-L899
[rr-guide]: https://github.com/NVIDIA-RTX/Streamline/blob/625db07d4bca5abc67d781c42af7e7fb0761f1b6/docs/ProgrammingGuideDLSS_RR.md#L184-L285

# MotionFG 2.0 — первичная сверка исходного ТЗ v1.2

Дата: 2026-12-09. Проверенный HEAD: `58401cafa5b6a940d775cb6cc223e524fad454c7`. PR #33 draft.
Исходные файлы получены от владельца в текущем сеансе и прочитаны:
- MotionFG_AI_Agent_TTZ_v1.1.docx, 68622 bytes, SHA-256 `2d31b4e975d91a3ffe3ed3eb6b2a67a3fb17c674556df885f272b4efd98c5672`.
- MotionFG_AI_Agent_TTZ_v1.2.md, 72046 bytes, SHA-256 `cb386acbd7b46b0a81c3afee361285e3fb156dc4016ad4fc8738e5de04b582d6`.

v1.2 (06.12.2026) — основная редакция; v1.1 — историческая сверка. Полные исходные файлы не публикуются в репозитории в этом изменении. Отсутствие текста ТЗ больше не является блокером текущей сверки. Это целевая проверка ранее выявленных A-01–A-05 и конфликта доступа, не полный построчный аудит всех исходников и не допуск Alpha.

## Уточнение открытых вопросов

| ID | Исходное ТЗ v1.2 | Наблюдение на проверенном HEAD | Решение / незакрытое доказательство |
|---|---|---|---|
| A-01 | §§4.2, 4.4, 6.1, 10 Gate 5 | GlVideo.buildSpatial/spatialSource: фиксированный scale=2, отказ при HDR, недостаточной геометрии, texture limit; RenderSettings spatial_sr_preview default false. | 2/3/4 в §4.2 — множители FG, не обязательные фиксированные масштабы SR. §4.4 требует адаптивного scale/model/quality; нет универсального HDR обещания. Не считать x3/x4 HDR SR обязательным без отдельного требования, но адаптивный выбор и квалификация SR остаются открыты. |
| A-02 | §§4.4, 8.3, 10 Gate 5 | GlVideo.temporalSource: точная соседняя genuine пара, spatialHistoryMotion, history gap/age/deadline guards; отсутствие пары => spatial fallback; история не из synthetic. | ТЗ не требует temporal SR для каждого generated frame. Ограничение само по себе не доказанное нарушение. Остаются reprojection/disocclusion/reset quality, cadence и устройство; не расширять scope автоматически. |
| A-03 | §§6.1, 8.3, 11.4 | GlVideo: spatial cap 16 MiB / 32 bytes per LR pixel; temporal cap (16 MiB-1)/64; fallback. EngineSrGpuMemoryPlan отдельно рассчитывает исследовательский rolling graph, не доказательство live residency. | ТЗ требует budget preflight/fallback, не конкретный объём. Сохранять cap; проверить фактическую пригодность/пиковую память на устройствах. Не повышать лимит вслепую. |
| A-04 | §§4.1–4.3, 5.2, 6.3–6.4, 10 Gates 3/4 | EngineModelCatalog.production() пуст; EngineGpuFlow.configureLearnedResearch содержит исследовательские коэффициенты; наличие класса не доказывает deployment. | Neural — опциональный режим, но Gate 3 требует интерфейс, кандидат, CPU/XNNPACK + hardware delegate и сравнение. Gate 4 требует измеренные 2x/3x/4x с fallback. Не включать неподтверждённый provider, не исключать Gate 3/4. |
| A-05 | §§10–13 | Windows source/Gradle CI passed; Linux dependency resolution HTTP 429; 3 GPU emulator lanes passed. Не доказаны physical SR deadline completion, качество и sustained output. | CI не полностью зелёный, A-05 открыт. |
| A-06 (новое) | §§1.3, 6.1, 12.2, 15 | RootAccessProbe.java вызывает su -c, RootAccessController запускает probe при явном действии, magisk/motionfg_advanced и tools/build_magisk_module.py существуют. DUAL_ACCESS.md фиксирует прежнее отдельное решение владельца об опциональном Advanced. | §6.1 запрещает обязательный root, но §12.2 формулирует запрет root/Magisk, §15 также запрещает их без оговорки о диагностике. Прямой конфликт предоставленного ТЗ и документированного расширения scope. Требуется явное решение владельца: исключить Advanced из допуска или подтвердить отдельное изменение ТЗ. Не удалять/расширять/активировать его в этом этапе. |

## Контрольные этапы (сверка критериев, не новые веса)

Gate 0: baseline зафиксирован в roadmap и ledger. Gate 0A: в дереве присутствуют dossier, matrix, atlas, independent design и knowledge pack, включая STREAMLINE_CONTRACT_DELTA; принятие исследовательской базы/независимая проверка и RTX-эксперимент остаются открыты по реестру. По §10 отсутствие RTX не запрещает документальное исследование, но не превращает гипотезы в факты. Gate 1: golden/reference и emulator evidence есть, полное live accounting/physical metrics не закрыты. Gate 2: сохранён GLES, physical no-regression/pacing ещё не доказаны. Gate 3/4: A-04. Gate 5: A-01–03/05. Gate 6 прямо optional, production только с измеренным преимуществом; не менять существующую рубрику и не исключать gate без решения владельца. Gate 7: §11.2–11.4 и §13 требуют физической проверки POCO F4 GT / Adreno 730 и другой GPU family, 30 min sustained RC, latency/thermal/memory, подпись, разрешение владельца. Нет подтверждённого допуска.

## Exact-head CI (OBSERVED)

- [Android CI 48372172265](https://github.com/lsiwo/motionfg-android/actions/runs/48372172265): failure. Linux verify-and-build 148547054159: Gradle resolution failure while resolving debugUnitTestCompileClasspath, Maven Central HTTP 429 on Kotlin Compose marker JAR HEAD. Не доказан новый дефект исходников. Windows verify-windows 148547054387: success, scheduler fixtures, SR reference fixtures, BUILD SUCCESSFUL. GPU emulator full/sequence/prepared jobs 148548943463/148548943625/148548943539 success; launcher skipped; quality and automated aggregates failure; publication skipped.
- [Native Cost 48372172262](https://github.com/lsiwo/motionfg-android/actions/runs/48372172262): success. Это не физический performance result.
- Проверены содержимое приложенных документов, SHA-256, перечисленные исходники и дерево, точные CI API и логи Linux/Windows. Не запускались новые локальные Android builds, физические тесты, ручные rerun или обход HTTP 429. Не менялись алгоритмы, тесты, пороги, guard, main, tags или release.

Следующий доступный шаг: после снятия внешнего CI ограничения продолжить независимую согласованную работу Gate 3/4 с существующими fallback, без допуска спорных функций; сохранить A-06 до решения владельца. Rollback: revert только этого документационного коммита, исходники не затронуты. Реестр: V=20/I=3/O=13 из 36; gates 1/9, без продвижения.


## Addendum 2026-12-11 — production SR probe evidence

The 2026-12-10 section describing scene/temporal assets as link-only is historical and is superseded for the current research HEAD. At code HEAD `f08629bf548012f8f8a48026ff8cd3005d0a5e31`, `EngineSpatialSrProductionGpuProbe` also executes the production scene and temporal SR shader assets through its `runTemporalProduction` path. It checks an exact adjacent genuine pair against the CPU temporal reference and verifies fail-closed behavior for invalid reciprocal flow, out-of-bounds motion, conflict mask, zero history weight and scene cut. Android 14 offscreen emulator job `149575666756` in CI run `48664404941` succeeded. This does not establish physical Adreno behavior, sustained deadlines, live capture cadence, thermal/power results or Gate 5/7 closure. The device qualification remains blocked on access to the owner's POCO F4 GT.

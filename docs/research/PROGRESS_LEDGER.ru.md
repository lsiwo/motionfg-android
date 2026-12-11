# MotionFG 2.0 — фиксированный реестр промежуточного прогресса

Срез 2026-12-08, HEAD `5f0d8a2b097bdf9c5b761e2c5c63f5f1d55e8236`; последний полностью успешный Android CI: `ec72cfe9fe3ece45d21c42e8fa598c1e8d63cedc`, run 48079933106 (21/21, publication skipped). Это новый инженерный учёт, не исходное процентное взвешивание ТЗ. Четыре фиксированных промежуточных пункта на каждый из девяти gates; одинаковый вес пункта — условная метрика покрытия, а не объём работы или срок релиза. V = подтверждено указанным доказательством в обозначенной области; I = реализовано/подготовлено, но не закрыто; O = открыто. Документы и host reference учитываются только за конкретные промежуточные пункты. Исторический результат не равен сертификации текущего HEAD. Сохранять ID при следующих обновлениях; не удалять сложные пункты и не менять знаменатель без явного пересмотра рубрики. Gate 6 optional сохранён в исходном перечне девяти до решения владельца. Формальная готовность остаётся 1/9, без изменений критериев.

| Gate | V | I | O |
|---|---:|---:|---:|
| 0 Baseline | 4 | 0 | 0 |
| 0A Исследование | 3 | 0 | 1 |
| 1 Benchmark | 3 | 1 | 0 |
| 2 GLES | 3 | 0 | 1 |
| 3 ML | 2 | 0 | 2 |
| 4 FG/MFG | 2 | 0 | 2 |
| 5 SR/Temporal | 2 | 1 | 1 |
| 6 Vulkan (optional) | 1 | 0 | 3 |
| 7 Release candidate | 0 | 1 | 3 |

Итого: V=20, I=3, O=13, всего 36. Покрытие разработки по этой рубрике: (V+I)/36 = 63.9%; подтверждённые промежуточные пункты: V/36 = 55.6%; формальный release gate: 1/9 = 11.1%. Не складывать с CI 21/21; CI — отдельная метрика конкретного SHA.

| ID | Статус | Промежуточный критерий | Доказательство или blocker |
|---|---|---|---|
| 0.1 | V | Инвентаризация baseline и версия 1.5.2 | main 55c41be; audit and roadmap |
| 0.2 | V | Linux/Windows baseline build, lint и parity | baseline CI 47519994594; ec72cfe 48079933106 |
| 0.3 | V | Воспроизводимая проверка APK и исходников | ec72cfe 48079933106 verify-and-build, verify-windows |
| 0.4 | V | Общий автоматический барьер и лаунчер | ec72cfe 48079933106 research-automated-complete, launcher-emulator-smoke |
| 0A.1 | V | Dossier, I/O matrix и behavior atlas | docs/research/dlss and roadmap |
| 0A.2 | V | Knowledge pack и структурная проверка | ec72cfe 48079933106 research-automated-complete |
| 0A.3 | V | Контракты Streamline и границы лицензий | docs/research/dlss/STREAMLINE_CONTRACT_DELTA.md |
| 0A.4 | O | Независимый reviewer и контролируемое RTX-сравнение | external evidence required |
| 1.1 | V | Воспроизводимые golden scenes и хеши | ec72cfe job 147524905571: 17 scenes / 45 phases |
| 1.2 | V | Метрики HUD, occlusion, temporal-delta и flow | ec72cfe job 147524905571 benchmark self-test |
| 1.3 | V | Изолированный GPU capture и parity | ec72cfe full/sequence/prepared jobs 147526601815/147526601788/147526601761 |
| 1.4 | I | Полный live accounting и физические capture-to-display метрики | Added output path submission/swap and stage replacement counters; CI and physical capture-to-display/GPU-completion identity still required |
| 2.1 | V | Политики ограничений, pacing, fault и lifecycle host checks | ec72cfe job 147524905571 |
| 2.2 | V | Переиспользование анализа пары с RGBA8 parity | ec72cfe full GPU job 147526601815 |
| 2.3 | V | Расширенная диагностика и восстановление позднего framebuffer | 5f0d8a2 Android CI 48082921570: all 21 executed jobs success; automated scope only |
| 2.4 | O | Измеримый no-regression выигрыш и стабильный live GPU pacing | physical matched benchmarks required |
| 3.1 | V | Независимые neural FG/SR модели и экспорт/Java parity | ec72cfe research-neural-fg/sr and job 147524905571 |
| 3.2 | V | Worker, freshness, cancellation и fallback host checks | ec72cfe job 147524905571 INFERENCE_GATE/WORKER |
| 3.3 | O | Утверждённая модель и проверенный hardware provider в runtime | no approved provider |
| 3.4 | O | Измеренная end-to-end польза на устройстве | physical benchmark required |
| 4.1 | V | Политики фаз и множителей на host | ec72cfe job 147524905571 NATIVE_MFG_POLICY |
| 4.2 | V | Независимый joint MFG reference и тесты траекторий | ec72cfe job 147524905571 / research-neural-fg |
| 4.3 | O | Реальные deadlines и freshness каждой фазы | ec72cfe full: 0/9 realtime trials within budget |
| 4.4 | O | 2x/3x/4x аппаратная квалификация и fallback | device test required |
| 5.1 | V | Пространственный эталон 2x/3x/4x | ec72cfe job 147524905571 and research-reconstruction |
| 5.2 | V | Временные RGB/SDR/PQ эталоны и reset | ec72cfe job 147524905571 and research-reconstruction |
| 5.3 | I | Интеграция проверенного пространственного/временного кандидата | Android-compatible linear RGB spatial reference implemented and locally tested; live renderer and temporal integration remain open |
| 5.4 | O | Измеренные HUD/edge/reset и sustained device результаты | device and integration required |
| 6.1 | V | Документированная архитектура interop и критерии принятия | docs/VULKAN_MIGRATION_NOTES.ru.md |
| 6.2 | O | Рабочий native acquisition/import POC | no qualified Vulkan POC |
| 6.3 | O | Проверенный lifecycle и validation layers | native testing required |
| 6.4 | O | Matched Adreno/Mali benefit или согласованное решение об исключении optional gate | owner/device evidence required |
| 7.1 | I | Документированный план rollback и критерии RC | roadmap Gate 7; release package not prepared |
| 7.2 | O | Две физические GPU семьи и Android 14+ | device evidence required |
| 7.3 | O | 30 минут sustained + latency/quality/thermal/memory | device evidence required |
| 7.4 | O | Подписанный RC, signer continuity и owner approval | release authorization required |

Текущая регрессия инфраструктуры: cf0c093, run 48082105466, sequence job 147534657539 остановлен до instrumentation: SDK Android Emulator download Premature EOF. Linux/Windows и full/prepared GPU jobs success; launcher был running. Новый HEAD 5f0d8a2 Native Cost 48082921559 success; Android 48082921570 pending на момент проверки. Не считать инфраструктурный сбой успехом GPU теста. Следующий доступный шаг: устойчивость CI setup, затем live accounting/queue qualification; физические gates не закрываются эмулятором.

Update: 5f0d8a2 exact Android CI 48082921570 all 21 executed jobs success, publication skipped. 2.3 promoted to V in automated scope only. f1a5103 Native Cost 48084445980 success, Android 48084446311 in progress at inspection. 1.4 remains I: per-kind signalled/uncertain fence evidence added, device capture-to-display measurement remains open. No change to rubric IDs or formal gates.

Update: bfc01dc Android CI 48114298497 all 21 executed jobs success, reduced budget explicitly UNSUPPORTED on emulator. Added initial bounded Android-compatible spatial SR component, local Java verification; 5.3 O->I only. Coverage 23/36, verified 20/36, formal 1/9. No device performance or live integration claim.

## Update 2026-12-09 — Gate 3 runtime boundary and exact-head CI snapshot

HEAD at intake: \`d096ab0fcd00747c79fd0e55aed82ec0c79386a0\`; PR #33 remains draft. Added the backend-neutral \`EngineInferenceBackend\` / \`EngineModelRuntime\` lifecycle and an explicitly research-only MFG1 batch adapter in \`3c78ef7\`. Follow-up \`d096ab0\` moves the adapter's caller-owned cancellation/deadline predicate outside its monitor and adds a cross-thread cancellation regression. These changes establish an interface/lifecycle boundary only; no XNNPACK, ONNX Runtime, LiteRT, QNN, hardware delegate, approved production model, or GlVideo/MotionEngine integration exists.

Observed CI:
- Android CI \`48380102174\` on \`56d966d\`: completed success; verify/build, Linux/Windows reference lanes, Android JNI reference, three GPU emulator lanes, launcher smoke and automated aggregate succeeded; publication was skipped. This does not test the later ModelRuntime commit.
- Native Cost Research \`48380943970\` on \`3c78ef7\`: completed success; research cost evidence only, not device performance.
- Android CI \`48380943953\` on \`3c78ef7\`: verify-and-build, Linux/Windows reference and JNI host/Android jobs observed successful; at snapshot research-neural-fg, rust-motion-reference (ubuntu), verify-windows, three GPU emulator lanes and launcher were still running. Overall workflow remained in progress; no aggregate/overall success claim.
- Android CI \`48382496843\` on exact HEAD \`d096ab0\`: pending at snapshot; no jobs/results yet.

Formal ledger unchanged: Gate 3 item 3.3 remains O because neither an approved deployable model nor a qualified CPU/XNNPACK + hardware delegate exists; 3.4 remains O because no matched on-device quality/latency/energy measurements exist. No physical POCO F4 GT/Adreno 730 or Mali test was run. No Alpha, main, tag or release promotion. Do not change gate weights or mark the runtime interface as a completed inference backend.

## Update 2026-12-09 — exact-head runtime CI and Java CPU reference adapter

The exact HEAD \`1caad5636d2a1c91b83118e829dc90b3c79dbe44\` completed Android CI run \`48382799537\` successfully: all 21 executed jobs succeeded, including verify/build, Linux/Windows references, JNI host/Android, neural FG/SR, three GPU emulator lanes, launcher smoke and automated aggregate. Publication was skipped. Native Cost Research \`48382799556\` also succeeded; this is not physical performance evidence. This closes the pending verification for the isolated lifecycle/documentation changes, not any new production gate.

The next isolated research change adds \`EngineJavaCpuReferenceBackend\`, a concrete ModelRuntime adapter that executes the existing MFG1 Java reference model. It is intentionally not XNNPACK, LiteRT, ONNX Runtime, QNN, an optimized provider, a hardware delegate or a renderer integration. Exact direct-reference parity and lifecycle/cancellation checks are registered for Linux and Windows; results are pending on the new exact HEAD. No production model pin, Alpha, main, tag or release change. Gate 3 items 3.3 and 3.4 remain O; formal gates remain 1/9. The Stage 3 optical-flow/frame-interpolation candidate, XNNPACK runtime, hardware delegate, and matched device measurements remain open.

## CI correction note — Java CPU reference source registration

The first Android CI for the new Java CPU reference adapter, run \`48387588274\` on \`96e4f81\`, failed in both host source suites because the new backend class was omitted from the explicit javac source lists. The test class itself was registered, so compilation stopped with \`cannot find symbol: EngineJavaCpuReferenceBackend\`. This is a source-list integration failure, not a model-quality or runtime inference result. Corrected both Linux and Windows source lists in the follow-up; the Linux test invocation is also explicitly registered. The exact corrected HEAD \`fd4026c\` run \`48387717918\` was pending at snapshot. Do not mark the backend tested until a later exact-head CI succeeds.

## CI correction note — explicit runtime allow-list

Android CI \`48388156070\` on \`c0beb97\`: Linux compiled and executed \`EngineJavaCpuReferenceBackendTest\` successfully (20 checks), then the source verifier rejected the new runtime path because it was not yet present in \`tools/verify_m4_runtime_freeze.py::APPROVED_ADDED_RUNTIME_PATHS\`. The SHA-256 patch-manifest entry alone is intentionally insufficient; new runtime files require both an explicit allow-list entry and a matching digest. Added the exact path without weakening the freeze guard. Exact-head re-verification is pending.

## Update 2026-12-09 — MFM1 model provenance and reproducibility guard

Exact HEAD \`232fa01ab8f6fa561930dfa306e85e45fe4e90b4\`: Android CI \`48389476532\` completed success. All 21 executed jobs succeeded: verify/build, Linux/Windows reference suites, JNI host/Android, neural FG/SR, Rust references, three GPU emulator lanes, launcher smoke and automated aggregate; publish-release was skipped. Native Cost Research \`48389476601\` succeeded. This validates the Java CPU reference adapter and the previous runtime allow-list/source registration fixes on the exact HEAD; it does not close physical/device gates.

Inspected CI artifact \`MotionFG-learned-motion-v1\` (artifact ID \`16328850879\`): \`motion.mfm\` is 780 bytes, magic MFM1, 97 finite big-endian FP64 coefficients, SHA-256 \`c5335b73e36abe085eaf481b6b6f9c001578e2d901da4b6a2d2289acfeadf62f\`. The report records 3,072 procedural training rows, 576 synthetic hold-out rows, 8 epochs, seed 89173, and held-out cross-entropy 0.010751964497813227. This is synthetic-only evidence; it does not establish real-scene quality or on-device benefit.

Added the MFM1 model card and dependency-free verifier, registered on Linux and Windows source suites. The neural-FG CI job now compares freshly generated \`motion.mfm\` byte-for-byte against the pinned opt-in debug asset. Scope is provenance, packaging and source-boundary validation only. MFM1 remains a research-only SDR patch-ranking component, not a full flow/FG network, not XNNPACK/QNN/hardware delegate, not production-approved and not physically qualified. Gate 3 items 3.3/3.4 remain O; formal progress remains 1/9. No main/tag/release/Alpha changes.

## Next Gate 3 research task — MFM1 flow-EPE screen (CI pending)

Added \`tools/motionfg_learned_motion_audit.py\` and a host self-test wrapper. The CI research-neural-FG job now compares the trained MFM1 patch ranker against the analytic SAD matcher on paired deterministic synthetic translation/photometric/texture/occlusion cases, reporting mean and p95 flow EPE and exact-vector rate. Only textured, in-bounds, non-occluded pixels enter EPE. A preliminary admission requires ≥1% mean EPE gain, no per-case regression beyond 5% slack, and no p95 regression; otherwise analytic SAD remains selected. This is a CPU synthetic screen, not GLES or device evidence. The exact-head result is pending; do not infer a candidate win before the artifact is inspected. Gate 3 items 3.3/3.4 remain O.

## MFM1 audit scope extension — pending exact-head CI

The first narrow CPU screen artifact from run \`48394056154\` (artifact \`MotionFG-learned-motion-v1\`, ID \`16329048588\`) reported 10,178 valid synthetic pixels, analytic SAD mean EPE 0.38368 px versus MFM1 0.00888 px, p95 2.2361 versus 0, and \`PASS_RESEARCH_ONLY\`. The gain is dominated by the global-flash case; the global-flash offset is within the training augmentation range, but the audit texture generator differs from the training texture generator. This is not real-scene or device evidence. To avoid over-reading that result, expanded the screen with affine rotation, scale and target-blur stress cases, and explicitly mark in-distribution vs stress domains. The prior narrow result is superseded for candidate admission; await the expanded exact-head artifact. No production promotion.

## Next MFM1 iteration — augmented training candidate

The expanded screen for pinned MFM1 returned \`KEEP_ANALYTIC\`: overall mean EPE improved, but target-only blur and scale-1.08 scenarios regressed. Added a separate augmented trainer retaining the same 6→12→1 / 97-weight MFM1 contract while mixing translation, affine rotation/scale and target-only blur examples. It emits a separate checkpoint and audit artifact; no replacement of the pinned debug asset or production promotion. Linux/Windows self-tests and research CI are registered. Exact-head results pending.

## Update 2026-12-09 — LiteRT / XNNPACK / QNN feasibility

Reviewed upstream LiteRT v2.4.1 (2026-11-28), XNNPACK and Qualcomm QNN documentation. A clean CPU route is LiteRT CompiledModel with CPU/XNNPACK (XNNPACK supports ARM64 Android, FullyConnected and Tanh). MFM1's 6→12→1 graph maps to FullyConnected + Tanh + FullyConnected. LiteRT v2.4.1 Qualcomm support lists SM8450 / HTP V69; QNN compiler maps FullyConnected and Tanh to QNN ops. This is operator/SoC feasibility only.

QNN blocker: LiteRT v2.4.1 pins QAIRT 2.52.0.261104; the SDK is obtained via Qualcomm Software Center, and the repackaged SDK wheel requires ~5.5 GB. No download, dependency, license acceptance or vendor binary bundling performed. Current project minSdk34 / compileSdk37 / NDK28; QNN reference environment uses Ubuntu22.04 / Clang17 / NDK r25c, so exact toolchain compatibility needs a build. Physical SM8450 access is required for HTP/thermal qualification. CPU/XNNPACK integration can proceed as isolated research work; QNN remains blocked pending access/approval. No production change.

## MFM1 augmented candidate — next verification gates

The stricter affine-support audit artifact for the augmented checkpoint (SHA-256 \`ef2f755ad10ff520b06dcadab4da68a8f7c2abcd9ab2e172b56e12f67c485d03\`) reported 15,263 valid pixels, SAD mean EPE 0.80539 px / p95 4.47214 px / exact rate 71.24%, versus augmented MFM1 0.62289 px / p95 4.08333 px / exact rate 77.50%. The 22.66% mean EPE gain had zero per-case mean or p95 regressions and \`PASS_RESEARCH_ONLY\`. One blur case has a 1.61 pp exact-rate drop; tightened the policy to reject any per-case exact-rate drop >2 pp. Added Java parity for the augmented checkpoint using the existing learned-path reference test. The next exact-head CI must confirm both tightened audit and Java parity. Still no GLES/debug asset or production promotion.

## Next MFM1 gate — final-frame image quality

Added \`tools/motionfg_learned_motion_image_audit.py\`: compare analytic SAD motion + analytic splat with augmented MFM1 motion + the same splat over the established nine-scene synthetic benchmark, three phases per scene. MFG1 fusion is excluded to isolate motion. The gate checks mean MAE gain ≥1% and zero per-frame MAE/edge-MAE/temporal-delta-MAE regressions beyond 0.5% slack. Linux/Windows self-tests and CI artifact upload registered after augmented Java parity. This is still CPU synthetic evidence only.

## Update 2026-12-10 — MFM1 final-frame image gate result

Exact HEAD \`a5cc97454e945005e9b307dd8c7070ae08c29028\`, Android CI \`48400930452\`: all 21 executed jobs succeeded; release publication was skipped. Inspected \`MotionFG-learned-motion-image-audit-v1\` artifact \`16332214919\` for augmented MFM1 binary \`ef2f755ad10ff520b06dcadab4da68a8f7c2abcd9ab2e172b56e12f67c485d03\`. Across 27 final frames (9 synthetic scenes × 3 phases), mean MAE improved 10.12% (28.30519 → 25.43950), but the admission result is \`KEEP_ANALYTIC\`: 18 metric-level regressions occur in 8 frames, concentrated in thin foreground (8), occlusion foreground (8), and HUD-over-motion (2). Thin-foreground scene mean MAE regressed 22.608 → 24.145; occlusion scene mean MAE regressed 25.501 → 27.717. This is synthetic CPU evidence only, not real-game/GLES/device performance.

Next independent candidate: fine-tune the augmented MFM1 checkpoint using independently moving thin foreground, boundary patches, partial occlusion and unmatched-source negative examples. Preserve the 6→12→1 / 97-parameter contract, pinned assets and analytic fallback. Add exact-head flow-EPE, Java parity and final-frame image audit to research CI. No GLES preview or production promotion until every gate passes.

## Update 2026-12-10 — visibility-aware MFM1 candidate

Exact HEAD \`ecbd628f3720280938bcfa685f7cad8a6b906aa9\`, Android CI run \`48540380424\`: visibility-aware trainer, flow-EPE audit, Java parity, final-frame image audit and artifact upload all completed successfully in the \`research-neural-fg\` job. Candidate binary SHA-256 \`cc727609fd822e0774fa22276e1c7454df908378ffd31437d3a46cf2f7483f78\`; artifact \`16401394974\`.

The flow-EPE gate passes: SAD 0.80539 px mean / 4.47214 px p95 / 71.24% exact rate; candidate 0.69161 px / 4.12311 px / 74.39%, with 14.13% mean gain and zero per-case mean/p95/exact-rate regressions. Java parity passed. The final-frame gate still returns \`KEEP_ANALYTIC\`: mean MAE gain 9.23% (28.30519 → 25.69367), but 17 metric regressions across 7/27 frames (thin foreground 8, occlusion foreground 8, HUD-over-motion 1). Thin/occlusion scene mean MAE still regresses. Overall Android CI was still running unrelated GPU/Rust/research jobs at the time of this artifact inspection; do not claim overall run success yet.

Next: confidence-gated hybrid. Calibrate a single learned-confidence threshold on disjoint seeds and test it once on the held-out nine-scene seed set. Keep analytic SAD fallback; confidence is a heuristic. Same final-frame guard; no runtime promotion.


## Update 2026-12-10 — exact-head research and Android CI

Exact HEAD `ddfa4176a88dc6cc097b6276d4af564031d3480f`, Android CI run `48541948416`: all 21 jobs succeeded; `publish-release` was skipped. Linux/Windows source verification, Android build/tests/lint, native references, three GPU-emulator diagnostic lanes, launcher emulator smoke and research lanes completed in their automated scope. This is not physical-device qualification and does not authorize release.

The exact-head neural research job completed without CI failures, but every evaluated learned reconstruction remains research-only:
- Augmented MFM1: final-frame mean MAE gain 10.12%, with 18 metric regressions across the 27-frame synthetic set; `KEEP_ANALYTIC`.
- Visibility-aware MFM1: final-frame mean MAE gain 9.23%, with 17 metric regressions; Java parity and flow-EPE passed, but final-frame admission remains `KEEP_ANALYTIC`.
- Confidence-gated hybrid: no calibration threshold passed; held-out mean MAE gain 0.0000596, only 7/27 frames changed; `KEEP_ANALYTIC`.
- Neural FG fusion: mean MAE gain 0.237%, with 22 metric regressions; `KEEP_ANALYTIC`.
- Learned coverage repair: mean MAE gains 1.28% vs baseline and 2.37% vs context, but 26 and 11 metric regressions respectively; `KEEP_ANALYTIC`.
- Validation-selected neural correction strength selected 0.0 for both FG and repair; `KEEP_ANALYTIC`.
- Gather-domain candidates remain `KEEP_ANALYTIC` / `KEEP_SAD`; no runtime shader promotion.

The same-head 2^3 CPU reconstruction ablation reproduced both historical endpoints. In its declared `linear_synthetic` domain, enabling `linear_warp` increased mean MAE by 4.215 code values and edge MAE by 2.722; phase weighting reduced them by 0.0528 and 0.0908; confidence-floor policy increased them by 0.00278 and 0.00595. This result is limited to the linear_synthetic dataset and is not evidence about the captured-sRGB runtime path. A separate transfer-function-correct sRGB ablation is now the next research action; no renderer behavior changes are authorized by this result.

The fixed 36-item coverage rubric above remains the historical 2026-12-08 calculation and has not been recalculated from this HEAD. Do not present its 63.9% coverage or 1/9 release-gate figure as a newly measured percentage. PR #33 remains open/draft; `main` is unchanged.


## Update 2026-12-10 — sRGB factorial and complete exact-head CI

Exact HEAD `e7b70e4ce8b0dd9189f43df2bef23c619565976c`, Android CI run `48546582982`: final run conclusion `success`; 21 jobs succeeded and one release-publication job was intentionally skipped. The initial `verify-and-build` attempt received Maven Central HTTP 429; only that failed job was rerun, then passed. `research-quality-complete` and `research-automated-complete` passed. Android 14 emulator launcher smoke passed and uploaded 13 screenshots covering dark/light, portrait/landscape, large text and Russian UI; report status is `UI_SMOKE_ONLY`, `release_qualified=false` (artifact `16408109069`). PR #33 remains open/draft; `main` is unchanged.

The sRGB full-factorial artifact `16407695949` completed 360 comparisons across eight variants. Mean factor effects: `linear_warp` −1.9742 code MAE / −1.5544 edge MAE; phase weights −0.0191 / −0.0370; confidence policy −0.0000045 / −0.000536. Combined 111 vs 000: code MAE −11.20%, edge MAE −7.64%, temporal-delta MAE −9.38%. Small per-scene regressions remain in static, duplicate, flash and integer-translation cases. The experiment used integer-only CPU correlation flow, so it is not exact runtime subpixel parity and remains diagnostic-only.

Existing transfer-consistent sRGB comparison shows linear-light warp is beneficial in the 011→111 correlation comparison; the full factorial confirms this aggregate trend. Next exact-mode check: rerun only the 011/111 transfer comparison on `correlation-fractional` (Native) and `reference`/SAD (Performance), with code and linear-light metrics. No renderer promotion.

Other exact-head evidence: Native Cost Research succeeded; prepared three-phase host CPU reconstruction median speedup was 2.37x across 12 synthetic groups, not a device/GPU measurement. Gather-domain GPU-emulator research retained SAD/analytic fallbacks; no shader promotion. Temporal SR showed large synthetic gains when registration is correct and guarded history reduces corrupted-history error, but it remains CPU synthetic evidence only. Physical POCO F4 GT / Adreno qualification, second GPU architecture, sustained latency/thermal tests, signed RC and owner release approval remain open. The fixed 36-item coverage rubric above remains historical and has not been recalculated.


## Update 2026-12-10 — SR runtime audit and production-shader probe

The full original TЗ v1.2 (6 Dec 2026) is now available in the Project source and was read through sections 0–16. The older audit statement that it was unavailable in all sources is superseded. It is not yet versioned inside this repository, and the full requirement-to-code-to-test traceability matrix remains open; Alpha is still blocked.

Exact HEAD e7b70e4ce8b0dd9189f43df2bef23c619565976c, CI run 48546582982: 21 jobs succeeded; publication was skipped. Android 14/API 34 launcher UI smoke passed with 13 screenshots. This is emulator/UI evidence only, not physical-device qualification. The next parent HEAD 3f2c936e69be37f65ccb57b7b6b34b48fc831b9d, CI run 48551389351, was still in progress at the time of this update.

Runtime source audit: opt-in SDR ×2 spatial SR is connected to genuine-frame presentation in GlVideo; temporal SR requires an exact adjacent genuine pair and the experimental FG flow pipeline, otherwise spatial/source fallback remains. No physical Adreno SR execution or deadline result is established.

Added a test-only production-shader GPU probe and CI lane: four actual production SR assets are linked; the spatial block/resolve assets are executed on 15 synthetic sRGB cases and compared against the linear-RGB CPU reference with a ≤1-code-value guard. Scene/temporal assets are link-only in this step. Exact-head CI result is pending. No production renderer behavior, stable branch, release tag or publication changed.


## Update 2026-12-10 — mode-matched sRGB transfer comparison

In Android CI run 48551389351, job 149169060119 completed successfully (the overall run still had the neural-FG quality-isolation step in progress at this snapshot). Native correlation-fractional 011→111 reduced code MAE by 2.073792 (11.76%), linear MAE by 0.0098781 (10.57%), edge MAE by 1.727554 (8.36%), and temporal-delta MAE by 2.176959 (10.41%); SSIM decreased by 0.003891, with MAE regressions in 2/15 scenes. Performance SAD 011→111 reduced code MAE by only 0.127452 (0.38%) and linear MAE by 0.0007342 (0.42%), while RMSE increased by 0.050859, PSNR decreased by 0.81937 dB, and SSIM decreased by 0.001039; MAE regressed in 3/15 scenes. Keep the existing linear-light production path; no promotion or profile-specific renderer change from these synthetic grayscale CPU comparisons.

The same job reproduced the sRGB fractional-flow baseline (MAE Δ −0.246853; linear MAE Δ −0.0009133), inverse-warp baseline (MAE Δ +0.003266; linear MAE Δ +0.0000019), cycle-gating baseline (MAE Δ −0.002152; linear MAE Δ −0.0000120), and local-trajectory baseline (MAE Δ −0.049157; linear MAE Δ −0.0002745). These are isolated reference diagnostics only. Avoid further equivalent micro-ablations until functional completeness work advances.


## Update 2026-12-10 — neural SR quality gate

In CI run 48551389351, research-neural-sr job 149169060275 completed successfully as an experiment, but no neural candidate was admitted:
- Shallow neural SR and its projected variant remained KEEP_ANALYTIC (52 and 48 policy violations).
- Deep residual SR remained KEEP_ANALYTIC (66 violations).
- Deep projected SR improved selected development/unseen groups but failed the complete gate (29 violations); the guarded selector chose base with zero gain.
- Temporal neural SR remained KEEP_ANALYTIC (117 violations). The guarded temporal variant had zero violations only because it changed zero pixels and produced no gain.

The research job's success means the experiment and audit ran successfully, not that the model passed quality acceptance. No model/provider/runtime asset was promoted.


## Update 2026-12-11 — exact production SR shader execution on Android emulator

Exact HEAD `f08629bf548012f8f8a48026ff8cd3005d0a5e31`, PR CI run `48664404941`:
- The dedicated Android 14 offscreen GPU lane `gpu-emulator-sequence (sr)` (job `149575666756`) completed successfully. It executes the actual production `engine_sr_block.frag` and `engine_sr_resolve.frag` assets against the CPU spatial reference; the production scene and temporal shader assets are also linked.
- The same production probe invokes `runTemporalProduction`: exact adjacent genuine-frame pair, production scene gate, temporal shader readback against the CPU temporal reference, and fail-closed fixtures for invalid reciprocal flow, out-of-bounds motion, conflict mask, zero history weight and scene cut. The job success confirms that these assertions completed on the disposable Android 14 emulator. This is offscreen emulator evidence only; it is not physical Adreno qualification or sustained real-time performance evidence.
- The three GPU sequence lanes (full, sequence, prepared) and launcher emulator smoke all completed successfully. The native four-ABI build/verification job and Windows source/build suite also completed successfully.
- At the time of this ledger update, Android CI has 19 successful jobs, one intentionally skipped release-publication job, and one still-running `research-neural-fg` job (`149573925501`). Therefore the overall exact-head CI is not yet recorded as fully complete. The separate Native Cost Research workflow run `48664404978` completed successfully.
- No production renderer behavior, `main`, tags, published releases or release artifacts were changed. PR #33 remains draft. Physical POCO F4 GT / Adreno validation, end-to-end deadline/cadence, sustained thermal/power tests and owner release approval remain open.


## Update 2026-12-11 — launcher accessibility source audit

Inspected `MotionComposeUi.kt`, `LauncherGlassSourceSmokeTest.py` and `motionfg_launcher_smoke.py` at code HEAD `159631c94be835f6bcc8c57254d74cec61dea729`. Source review found Material 3 labelled navigation/chips/buttons and switch-role toggle rows; the existing API 34 UI smoke checks visual/navigation/localization/lifecycle behavior, not TalkBack or complete accessibility-node/focus semantics. Details and precise limits: [LAUNCHER_ACCESSIBILITY_AUDIT.ru.md](LAUNCHER_ACCESSIBILITY_AUDIT.ru.md). This is an audit record, not accessibility qualification; P1 remains open. Next safe action: test-only accessibility-node instrumentation on the disposable API 34 emulator. No runtime code changed.


### Follow-up — launcher accessibility source assertions

Added source-contract assertions in `tests/LauncherGlassSourceSmokeTest.py` covering navigation names/selected state, chip labels, switch role/single callback, capture action name and decorative logo handling. The test is called by `verify.sh`. No exact-HEAD CI execution has been observed for this commit; do not claim the new assertions passed. Actual accessibility-node/TalkBack/focus-order testing remains open.


### 2026-12-11 — launcher accessibility-node test added (pending validation)

Added UIAutomator hierarchy audit to `tools/motionfg_launcher_smoke.py`: each captured launcher screen records enabled clickable/focusable node names, class, bounds and selected/checked state; unnamed actionable nodes and clickable nodes without valid bounds fail. Added offline positive/negative fixtures. This is a test-only change; it does not change production UI. Exact-head CI and actual emulator artifact are pending, so no pass is claimed. TalkBack, keyboard/D-pad traversal, contrast and physical-device accessibility remain open. Details: [LAUNCHER_ACCESSIBILITY_AUDIT.ru.md](LAUNCHER_ACCESSIBILITY_AUDIT.ru.md).


## 2026-12-11 — exact-head accessibility and hybrid quality results

Android CI [48667996179](https://github.com/lsiwo/motionfg-android/actions/runs/48667996179) on `139db210c25e50f4cf03e32a0b613f65a6aa3861`: 22 successful jobs, publication skipped. Launcher job 149591912196 passed the offline accessibility fixtures and emulator smoke including the new node assertions; artifact 16467282273 exists (archive contents not independently inspected in this session). Native Cost run 48667996189 succeeded. TalkBack, traversal, contrast and physical accessibility remain open.

Neural FG job 149589464647 logs: augmented MFM1 image MAE gain 10.1243% with 18 regressions; visibility MFM1 gain 9.2263% with 17 regressions. Confidence-gated hybrid selected threshold 0.9, NO_CALIBRATION_THRESHOLD_PASSED, test gain 0.005963% with zero regressions, final KEEP_ANALYTIC. Neural fusion gain 0.2367% with 22 regressions, KEEP_ANALYTIC. No provider or model promotion. Avoid repeating equivalent threshold sweeps without a materially different hypothesis. Gate 3 remains open. No change to rubric or release criteria.

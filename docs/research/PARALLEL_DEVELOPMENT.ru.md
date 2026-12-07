# MotionFG 2.0 — параллельная разработка

Дата: 2026-12-07. Research branch, без изменения main и production renderer.

По запросу владельца разработка разделена на независимые направления. Единый commit может включать несколько небольших согласованных изменений; неизменные входы и контракты исключают взаимную подгонку. Отдельные ветки для каждой мелкой проверки не обязательны: сначала независимые CI jobs в общей исследовательской ветке, чтобы не создавать конфликтов интеграции.

| Направление | Реальный следующий результат | Критерий |
|---|---|---|
| Motion/FG | RGB, fractional, EPE, visibility, MFG | paired image/temporal gate + device evidence |
| Neural | собственные FG fusion, coverage repair, SR/temporal SR | frozen model digest, disjoint seeds, paired metrics, Java parity, later device budget |
| Reconstruction | spatial/temporal SR, AA, registration | repeatable reference and no regressions |
| Performance | golden harness work counters, separate matched device profiles | capture-to-present, GPU/CPU, memory, thermal; no host-to-device extrapolation |
| Integration | Android build, native 4 ABI, host JNI parity | exact ABI/fallback/feature gating |
| QA | all jobs and combined research-quality-complete | fail closed on missing/failed jobs; quality rejection remains a valid research result |

## CI parallelization

Move existing sequential spatial/temporal reference, neural SR, neural FG/repair/MFG/Java export, and CPU golden comparisons from verify-and-build into four independent Ubuntu jobs. Move fractional RGB suite and its artifact into independent Linux/Windows matrix, with its own Rust release build. Retain all original commands, step conditions, names and artifact names; no weakening of quality comparisons or stable publish dependencies. FG repair -> joint MFG -> binary export stay in one job because the model is shared. New research-quality-complete waits for every required research job (including Android builds and both matrices); it is not a production approval nor a change to GitHub branch protection. Existing push/PR triggers retained. Runner capacity/queue may limit wall-clock savings; additional jobs use more total runner resources. Actual speedup must be measured from completed workflows.

## Neural quality audit

Research-only paired gate for existing trained FG and repair models. Exact model JSON SHA256, disjoint declared seed ranges, complete test seed/phase/mode cross product, stable scene identity, finite MAE/edge/temporal metrics, >=1% average MAE gain and no per-case metric increase beyond max(0.5%, 1e-6). FG vs splat; learned repair vs both baseline and context. This is diagnostic, not provenance certification or proof of generalization. Quality rejection KEEP_ANALYTIC does not fail CI; invalid data does. No trained weights added to APK, no catalog approval. Tests included and CI pending.

## Constraints

Android API 34+ (as current project baseline), GLES fallback, hardware capability detection, no mandatory root. Standard and optional Magisk preview share core. No production activation, tag, release or main merge without owner approval. Prior approximate 64% engineering estimate is not a measured completion fraction; formal gates remain 1/9 closed. Future stages advance multiple lanes when independent evidence permits.

## Parallel development: SR admission and host cost baseline

OBSERVED run 47880115436 created 13 independent verification jobs, host JNI passed; the aggregate dependent job was not scheduled yet. Existing Android, model training and quality suites remain independent. Actual wall-clock speedup not yet measured.

Neural SR lane: add exact manifest gate for shallow 120 outputs, deep 120 outputs and temporal 320 outputs (560 existing outputs). Check exact checkpoint SHA256, existing model validators, fixed declared train/validation/test seed ranges, complete paired rows and valid output digests/metrics. Six neural candidate modes compared to bounded projection or registered temporal baseline. Require >=1% MAE gain in every non-reset split/condition, no per-case MAE/edge/observation metric regression beyond max(.5%,1e-6), exact reset output hash. Shallow has development fixtures only; unseen seeds of deep/temporal are same procedural families. Hashes bind the declared checkpoint, not a proof of training provenance or on-device quality. KEEP_ANALYTIC is a legitimate research outcome, not a build failure. Added six policy fixtures, execution pending.

Performance lane: separate Linux job builds actual Rust CLI and measures integer and fractional prepare (including launch/serialization/parsing), combined evidence selection and three-phase Python reconstruction for each mode, 2 transfers x 2 small geometries x 2 scenes x 6 stages. One untimed warmup and five timed samples per stage, exact repeat-result equality, 48 groups / 240 planned samples. Median/max and raw durations; no extrapolation to mobile GPU, NPU, JNI, FPS, power or latency. No new quality candidate; preserve quality-first direction. New job added to aggregate research barrier, existing stable release dependencies unchanged. Test fixtures added, integrated and standalone execution pending at commit. Main and runtime unchanged.

## Parallel development: model-strength validation and display cadence contract

OBSERVED run 47880115436: 14/14 required verification jobs succeeded, publish skipped. First job start 17:33:40Z, aggregate completion 17:40:05Z, elapsed 385 seconds excluding initial queue. No comparable prior full wall-clock claim yet. Linux fractional job 146842652421 reported no changed visible vectors across all 26 known-motion pairs for Evidence Guard (26,234 visible vector positions), despite earlier image-gate violations on separate diverse scenes. Keep integer fallback and avoid promoting this candidate. Sources https://github.com/lsiwo/motionfg-android/actions/runs/47880115436 and https://github.com/lsiwo/motionfg-android/actions/runs/47880115436/job/146842652421 .

Neural lane: reuse exact trained FG and repair checkpoints, sweep fixed linear-light blend strengths 0/.25/.5/.75/1 on each model's six existing validation seeds, three phases at 40x24, choose only a nonzero candidate with >=1% mean MAE improvement and no MAE/edge or real-anchor temporal delta regression beyond max(.5%,1e-6). Otherwise select exact analytic baseline. Test only frozen selected strength and baseline on six additional seeds per model (SEED+3000..3005, disjoint from declared existing splits), no test-set selection. 180 validation comparisons and 36–72 test outputs total; same procedural generator, no real game evidence. This ablation compares repair with baseline only, not context, and cannot override original neural gate. No retraining or runtime activation. Local policy fixtures and py_compile passed; exact module blob f22fb7b32704e99a272f9abb7f834a4bc23b77f9. Integrated run pending.

Device/performance lane: motionfg_cadence_trace.py defines offline schema 1 with monotonic_ns common clock, display_present observation, fixed target_period_ns, source synthetic_fixture/device, capture IDs/timestamps and present IDs/timestamps, kind genuine/generated/repeat, source IDs a/b, content_time_ns. IDs begin at zero and must be continuous within a trace; timestamps ordered. Generated content must lie between adjacent captures already available at present time; repeated content must match immediately previous content provenance. Reports actual observed present-event cadence (not generated FPS), nearest-rank p50/p95/p99/max intervals, intervals >1.5 target periods, separate content counts and newest-source/represented-content age. Fixed-period single-generation trace only; no variable-refresh or reset analysis, no validation of physical observation authenticity, no Android producer yet. Age is not input-to-photon latency; never substitute GPU submission for actual display presentation. Synthetic and malformed-input fixtures and py_compile passed locally; exact module blob c747fd1a375d0bd99e200a0c3e5d7a2505c0551d. CI integration pending. Raw device traces should remain local and only anonymized summaries shared. No runtime, main or release changes.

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

# Reproducible Benchmark Harness — спецификация

Версия: 0.9  
Дата: 6 декабря 2026 года  
Статус: CPU golden-frame CLI v0.8 и parameter sweep прошли Linux/Windows CI run 47582511782; per-pixel flow masks added in current research revision; asynchronous GLES RGBA8 output adapter source added and CI pending; no GLES capture run or runtime timing ingestion yet

## 1. Цель

Создать фиксированный benchmark suite, где GLES baseline, будущий ML backend и альтернативные reconstruction passes получают одинаковые входные кадры и timestamps. Не допускать субъективного сравнения разных сцен, разных фаз и разных thermal conditions.

Текущие ReferenceMotionSolver tests — полезные deterministic unit tests для статичного кадра, integer/subpixel translation, low-texture confidence, search bound, padded stride и invalid buffers. Они не заменяют end-to-end golden-frame suite и не покрывают полный список сцен из ТЗ.

## 2. Dataset manifest

Для каждого sequence сохранять:
- immutable sequence ID и version;
- width/height, color format/transfer, source timestamps;
- frame IDs и expected capture cadence;
- scene type and transform ground truth;
- expected reference intermediate frames per phase;
- motion/depth/UI masks, если они доступны от синтетического renderer;
- generator version, random seed и SHA-256 всех inputs/references.

Не использовать персональные screenshots как общественный golden dataset. Если пользователь предоставляет captures для частного теста, по умолчанию не включать их в репозиторий.

## 3. Synthetic scene coverage

Обязательные группы:
1. Static: solid, gradient, checkerboard, fine lines, text-like edges.
2. Translation: horizontal, vertical, diagonal, integer and subpixel.
3. Camera: pan, rotation, zoom/scale, perspective-like transform.
4. Layered scene: foreground object over static background, crossing objects, disocclusion.
5. UI: thin glyphs, scrolling text, static HUD over motion, animated HUD, transparent overlay.
6. Complex image: alpha particles, smoke/glass-like patterns, motion blur and specular-like highlights.
7. Temporal anomalies: flash, exposure step, hard scene cut, repeated frame, dropped frame, invalid timestamp, variable intervals, long pause.
8. Geometry/output: odd dimensions, crop/rotation, resize, HDR/SDR.

Каждая сцена должна содержать known ground-truth transform, а не только два image files без ожидаемого движения.

## 4. Quality metrics

Обязательные:
- PSNR and SSIM per phase against true intermediate frame;
- temporal warping error / temporal consistency;
- edge displacement and double-edge count;
- HUD/text edge preservation/readability metric;
- occlusion/disocclusion invalid-region error;
- color error in linear working space;
- output cadence interval error.

LPIPS допустим как optional metric только при фиксированной версии модели/runtime и documented license. Ни один порог не назначать задним числом после просмотра результатов. Thresholds устанавливаются на baseline distribution и versioned.

## 5. Performance metrics

Для каждого режима и sequence:
- source/input FPS, capture FPS, generated unique FPS, output FPS, display Hz;
- capture-to-present latency p50/p95/p99;
- CPU/GPU duration по stages p50/p95/p99;
- queue wait, missed deadlines, dropped/replaced source frames;
- generated/fallback/duplicate/repeated share;
- memory peak and resource recreation count;
- thermal status before/after warm-up and sustained run;
- power/battery observation where publicly measurable.

Считать отдельно cold start/warm-up, warm steady state and long sustained state. Один средний FPS не является acceptance metric.

## 6. Benchmark run protocol

1. Freeze commit, model SHA, shader/settings profile and dataset version.
2. Record device/GPU/driver/OS, display mode, resolution and thermal state.
3. Warm-up as a separate phase; don't blend warm-up frames into steady-state metrics.
4. Run exactly the same timestamped frame pairs for every candidate.
5. Repeat enough times to compute p50/p95/p99 and variance.
6. Collect stage timings without synchronous GPU readback in the hot path.
7. Verify generated output timestamps and count unique synthetic frames.
8. Run at least 30-minute sustained capture on release candidate hardware.
9. Publish raw aggregate metrics, scripts, hashes and conditions; never publish private screen content or credentials.

## 7. A/B experiment matrix

- MotionFG 1.5.2 baseline vs candidate;
- Original/Bypass vs Performance vs Native;
- bidirectional flow enabled/disabled only in a test harness, not production;
- confidence/occlusion variants with same frames;
- 2×, then 3× and 4× separately;
- SDR/HDR and UI/no-UI;
- cold vs warm and room-temperature vs thermally saturated device;
- GLES vs Vulkan only after a functional Vulkan path exists.

## 8. Gate for future algorithm changes

A candidate may replace baseline only if:
- it improves a predeclared quality/performance objective;
- regression scenes are no worse beyond the agreed tolerance;
- p95/p99 latency and deadline misses remain acceptable;
- memory/thermal/power effects are measured;
- fallback remains safe;
- results reproduce on Adreno and at least one other GPU family before broad compatibility claims.

## 9. Что уже реализовано в v0.9

- CLI `generate`, `verify`, `baseline`, `cpu-reference`, `evaluate`, `self-test`.
- Optional offline `cpu-reference --photometric-mode auto-mean-std`: if pair-level global mean-luminance change reaches 12%, normalize mean and standard deviation of only the two luma inputs to the flow estimator.
- Optional offline `cpu-reference --photometric-mode auto-mean-gain`: if the same threshold is reached, scale the brighter flow input down to the darker frame's mean while preserving its contrast ratio. Original source pixels remain unchanged for reconstruction. Both modes are experimental and disabled by default.
- 16 deterministic grayscale scenes; 14 synthesis-eligible sequences × 3 reference phases = 42 candidate comparisons.
- Source/reference SHA-256, path traversal guard, PGM dimension/format validation.
- Timestamped pair manifest and analytic transform/scene parameters.
- Nearest-frame and simple blend controls (не являются MotionFG output).
- CPU reference candidate, который повторно использует существующие `ReferenceMotionSolver`, `EngineFlowConsistency` и `EngineBidirectionalReconstruction`; compile/run adapter пишет 42 PGM-кандидата для тех же фаз. Это CPU correctness baseline, не production GLES output.
- MAE, RMSE, PSNR, global grayscale SSIM approximation and edge MAE; per-scene and aggregate JSON report.
- `flow-diagnostics.json` per sequence: mean forward dx/dy over confident tiles, mean confidence and best match cost, valid/confident tile counts, mean consistency reliability and rejection ratio; known-translation EPE is emitted only where a scene has one global translation ground truth.
- Per-sequence flow diagnostics sidecar: mean forward dx/dy over confident tiles, mean confidence and best/second-best matching costs, valid/confident tile counts, mean consistency reliability and rejection ratio.
- Current research revision adds deterministic per-pixel previous-to-current flow targets and validity masks for translation, rotation, scale, foreground/background occlusion, screen-space HUD and transparent-particle regions. Tile EPE is scored only when at least 75% of tile pixels have valid ground truth and at least 90% of valid pixels belong to one motion region; mixed boundaries and disocclusions are counted separately instead of being assigned a false single vector.
- Five-bin empirical confidence calibration reports tile count, mean EPE and matching costs. Confidence remains a heuristic score, not a probability.
- Self-test is extended to require per-pixel masks and valid tile EPE for global and layered scenes, confidence-bin coverage, occlusion exclusion, scene coverage, baseline/perfect-match metrics, hash tamper detection, photometric candidates and flash-with-motion diagnostics. Latest CI result is pending; this revision is not yet marked passed.
- CI flow-solver parameter sweep on identical source/reference pairs: larger patch (tile 8 / radius 5 / displacement 32), wider search (8 / 3 / 48) and coarser grid (16 / 4 / 48). Run 47582511782 passed on Linux/Windows and artifacts include all three profile reports and sidecars.
- Controlled neighboring patch-radius sweep: tile 8 / patch radius 4 and 6 / displacement 32, compared with reference radius 3 and observed radius 5. All profiles use identical inputs and emit the same per-scene image/flow diagnostic schema.
- Linux `verify.sh` and Windows `tools/verify.ps1` registration; CI run 47581232593 passed Linux and Windows; the Linux job generated and uploaded CPU/mean-std/gain-only/nearest/blend reports and per-sequence flow diagnostics.

Важные ограничения v0.9: изображения grayscale PGM и synthetic linear intensity; global SSIM — упрощённая метрика, а не стандартное windowed SSIM/LPIPS; nearest/blend controls не оценивают текущий GLES renderer; CPU reference candidate оценивает существующую deterministic CPU reference path, но не production GLES runtime. Новые pixel-wise masks и tile EPE основаны на детерминированных синтетических transforms/layer rules, а не на real-world ground truth или GPU flow. Это ground-truth для известных synthetic scene transforms, а не результат optical-flow inference на уровне каждого пикселя. Color/HDR, perspective/real-game captures, adapter-to-renderer test harness wiring, temporal/cadence metrics, timestamp/latency sidecar and Android physical-device capture remain absent. A standalone asynchronous GLES RGBA8 PBO adapter source exists but has not yet been executed on a device. Отчёт не содержит реальных GPU timings или capture-to-present latency.

## 10. Implementation work still required

- reference intermediate-frame generator for future independent candidates;
- output ingest for GLES/ML backends;
- metric evaluator with versioned thresholds;
- performance log parser and percentile report;
- [source adapter added; CI pending] integrate the standalone GLES RGBA8 PBO adapter into a test-only renderer hook/capture harness; run on Adreno and Mali;
- stage timing ingestion, queue/fallback/cadence accounting and p50/p95/p99 reporting;
- CI smoke test for deterministic CPU cases and machine-readable reports;

До реализации этих частей Gate 1 остаётся открытым. Настоящий документ описывает CPU synthetic v0.9 and a standalone GLES output-capture adapter source; это ещё не end-to-end benchmark Android/GLES renderer. Pixel-flow and adapter source changes await the latest CI run; no physical-device capture is claimed.


## Executable golden-frame benchmark (research branch)

The Python benchmark CLI is in `tools/motionfg_benchmark.py`. Python 3 is sufficient for dataset generation, verification, control candidates and metric evaluation; `cpu-reference` and the full `self-test` additionally require JDK 17+ (`javac` and `java`) to compile and run the existing MotionFG CPU reference adapter. It emits deterministic PGM frames plus `manifest.json` with source timestamps, analytic scene parameters, intermediate phases, reference paths and SHA-256 hashes.

```bash
python3 tools/motionfg_benchmark.py generate --out out/motionfg-golden
python3 tools/motionfg_benchmark.py verify --dataset out/motionfg-golden
python3 tools/motionfg_benchmark.py baseline --dataset out/motionfg-golden --out out/baseline-nearest --mode nearest
python3 tools/motionfg_benchmark.py cpu-reference --dataset out/motionfg-golden --out out/cpu-reference
python3 tools/motionfg_benchmark.py evaluate --dataset out/motionfg-golden --candidate out/baseline-nearest --out out/baseline-report.json
python3 tools/motionfg_benchmark.py self-test
```

`nearest` and `blend` are simple control candidates, not MotionFG renderer output. `cpu-reference` runs the existing CPU reference flow / bidirectional consistency / reconstruction code and is a correctness baseline, not the production GLES renderer. A real candidate adapter must write one PGM image for each manifest `candidate_path` into the candidate root. This allows future offline captures or device-specific export adapters to be compared against the same ground-truth phase images.

Initial scenes cover static input, integer/subpixel and diagonal translation, rotation, scale, foreground occlusion, HUD over motion, transparent particles, motion blur, brightness flash with and without motion, scene cut, duplicate frame, excessive source gap and variable source interval. The evaluator reports MAE, RMSE, PSNR, global grayscale SSIM approximation and edge MAE. It verifies all source/reference hashes before evaluating. Synthetic tests validate math and data plumbing only; the CPU reference output is not production GLES output. These tests are not physical-device performance certification and do not claim DLSS-equivalent output.

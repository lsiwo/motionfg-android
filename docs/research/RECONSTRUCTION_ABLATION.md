# Reconstruction-only ablation: edge-aware SDR

Gate 1, experimental host-side candidate, 2026-12-06.

CONFIRMED from source: existing EngineBidirectionalReconstruction uses bilinear flow and consistency reliability; engine_reconstruct.frag instead uses confidence- and motion-edge-aware interpolation, separate bilinear consistency sampling, occlusion-like color-disagreement weighting, and linear working-space blending. A CPU reference result is not proof of actual GPU shader output.

The candidate implements selected existing shader equations independently in an offline grayscale SDR Java adapter. It shares the same CPU flow solver and consistency results as the control; only reconstruction changes. Its inputs are source pixels, phase and CPU motion fields; analytic masks and golden frames are evaluation-only. No production code, runtime toggle or GPU shader has changed. It is not complete GPU parity: GPU flow estimation, precision/encoding, RGB/chroma, PQ/HDR, driver behavior and presentation timing remain untested.

Run:
```sh
python3 tools/motionfg_benchmark.py generate --out out/edge-dataset
python3 tools/motionfg_benchmark.py cpu-reference --dataset out/edge-dataset --out out/edge-control
python3 tools/motionfg_benchmark.py cpu-reference --dataset out/edge-dataset --out out/edge-candidate --reconstruction-mode edge-aware-sdr
python3 tools/motionfg_benchmark.py evaluate --dataset out/edge-dataset --candidate out/edge-control --out out/edge-control.json
python3 tools/motionfg_benchmark.py evaluate --dataset out/edge-dataset --candidate out/edge-candidate --out out/edge-candidate.json
```

Self-test: suppress incompatible motion at a constructed boundary, resolve strong color disagreement toward nearer valid frame, preserve static samples, handle single-sided and genuine-frame fallback, reject nonfinite vectors. Full dataset test requires identical flow diagnostics, distinct rendered output, coverage of 45 intermediate images and 30 adjacent transitions. CI artifacts preserve both reports for comparison; no quality improvement claimed without results.

Rollback: revert this research-only commit. Existing reference remains default.

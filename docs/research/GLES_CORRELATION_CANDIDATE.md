# First runtime correlation candidate (MotionFG 2.0 research branch)

## Evidence

Exact a3f81ec2fe679b8c7e4f57c5414be7548721ce1f passed Linux/Windows push 47699168439 and PR 47699173078. The optional module ZIP was reproducible (SHA-256 8214460923508b1dcc48a8a7b1afc96513413a026014996d6a12b75a632d1f11). No physical Magisk validation.

Offline correlation shortlist: MAE 22.7922 vs exhaustive 22.4271, SSIM 0.66299 vs 0.66920; actual pixel-pair comparisons 184388491 vs 334424902 (-44.86%), host flow time 859820272 vs 946678451 ns (single CI observation, not GPU latency). No promotion of exhaustive or shortlist code to realtime.

## Runtime change

Existing GLES engine_flow.frag gains a bounded normalized-correlation matching metric. EngineGpuFlow sets matchingMode explicitly each level: current Native (patch radius 2) on levels at least 8x8; Performance (radius 1) and smaller pyramid levels keep prior SAD. This policy is a research-branch choice, not a released default. Same static candidate loops, existing flow textures, memory bounds, bidirectional consistency, deadline scheduler and Original/stable fallback. No root dependency. No new readback, waits or allocations.

Correlation uses at most 25 paired samples, rejects invalid target footprints and near-flat patches, uses deterministic minimum-displacement tie break, guards invalid subpixel flanks. SAD early exit is not mathematically valid for normalized correlation and is retained only for SAD. Different cost and confidence semantics are not equivalent to CPU oracle. Coarse-to-fine prior lock remains possible. The full offline quality gains do not transfer automatically; actual GPU timing, artifact quality and phase coverage require device validation. The maximum candidate count is unchanged but removal of SAD pruning can increase runtime fetches; performance must be measured before promotion. Native falls back through existing engine admission, not automatic per-patch metric substitution.

Host source/numerical tests cover known affine brightness/translation, flat/edge rejection and unchanged static samples. They do not execute GLSL. CI and physical tests are separate gates. Stable main unchanged. Rollback: revert this research commit including intentional SHA manifest pins. 

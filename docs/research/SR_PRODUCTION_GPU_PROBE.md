# Production SR shader GPU probe

## Purpose

Validate the actual SDR spatial-SR shader assets used by GlVideo, rather than treating an independently assembled reference shader as proof of production shader behavior.

## Scope

- Load the production color.glsl functions and the exact assets engine_sr_block.frag, engine_sr_resolve.frag, engine_sr_scene.frag, and engine_sr_temporal.frag.
- Link all four assets in an isolated GLES 3.0 context.
- Execute the production block and resolve passes at scale ×2 on 15 synthetic sRGB cases: five source geometries (1×1, 5×3, 7×5, 16×12, 31×19) × three deterministic RGB patterns.
- Decode input sRGB to linear RGB, evaluate EngineSpatialSrReference, encode the reference result back to sRGB, and compare the GPU readback. The acceptance guard is at most one 8-bit code value per RGB channel; alpha must remain 255.
- The probe is test-only, offscreen, and does not change GlVideo, capture, overlay, frame pacing, or production renderer defaults.

## Explicit limitations

- Historical first probe: scene/temporal assets were link-only. This limitation was superseded by exact-head evidence below.
- The probe uses synthetic sRGB inputs and a software GLES emulator. It does not test MediaProjection, live presentation, temporal history admission, real game content, Adreno performance, energy, thermals, or release stability.
- A passing result validates only the tested shader assets and fixtures. It does not qualify SR for Alpha or release.

## Next step

Complete offscreen guard coverage, including out-of-bounds, conflict, and zero-weight reset inputs, then qualify actual history admission and stale-history/reset behavior in the live runtime. Physical POCO F4 GT/Adreno qualification remains mandatory before any device-performance or release claim.


## OBSERVED — 2026-12-10, exact-head production temporal execution

- HEAD `cbc0523e0ab3573956cbb1094bf46b0fdeabb8f4`; [Android CI run 48613654558](https://github.com/lsiwo/motionfg-android/actions/runs/48613654558), [SR job 149394547321](https://github.com/lsiwo/motionfg-android/actions/runs/48613654558/job/149394547321). Both run and job succeeded. All 22 executed jobs in that workflow succeeded; publish-release skipped.
- Spatial: 15 cases, 29,952 RGB channels, max code error 0. Temporal: adjacent pair, invalid history and scene cut PASS; 180 RGB channels, max code error 1. Instrumentation code -1. These values were read from actual instrumentation output, not inferred from the workflow's grep expressions.
- Offscreen Android 14 software GLES only: no live capture, freshness/deadline, real-world quality, HDR, device performance, or release claim.

## Follow-up guard coverage — implementation pending GPU verification

- Commit [c00cbf16](https://github.com/lsiwo/motionfg-android/commit/c00cbf16b54ef330b700519ce49603dae2a6567c) adds three separate production shader fallback fixtures: packed +16 LR-pixel motion outside the HR target, reciprocal conflict mask, and zero history weight. Each checks exact RGBA agreement with the current spatial frame (720 bytes total). Restores sampler state and uniform defaults before the existing scene-cut fixture.
- The committed source was retrieved and blob identity verified; the new GPU tests have **not** yet been executed at the time of this entry. No runtime source, production shader, stable branch, release or acceptance thresholds changed. Do not equate zero weight with verified live history reset. Gate 5 remains open.
- TTZ v1.2 §§4.4, 10 (Gate 5), 11.1–11.4. Rollback: revert the test-only commit if regression requires it; do not weaken the existing GPU acceptance conditions.


## OBSERVED — expanded production fallback fixtures

- Exact HEAD `d39b2f74f5ad22d6ed77721e87f04fb3a431cfb6`, [Android CI 48617071176, SR job 149413099714](https://github.com/lsiwo/motionfg-android/actions/runs/48617071176/job/149413099714): job succeeded, instrumentation code -1. Actual instrumentation output reports `out_of_bounds=PASS conflict_mask=PASS zero_weight=PASS exact_fallback_rgba=720`. Earlier spatial (29,952 RGB channels, zero error) and adjacent temporal (180 RGB channels, max error 1) checks also passed. The full workflow was still in progress at inspection; do not treat this as a full CI pass.
- CI commit [bf1cadd5](https://github.com/lsiwo/motionfg-android/commit/bf1cadd5ebd6b445540a3b50c6357eee2095c89c) now requires all three new PASS fields and the exact 720-component count in the existing production temporal marker. The revised pattern was checked against two positive and five negative string fixtures (missing fields, conflict failure, wrong count, error >1); remote blob verified. Full new-head workflow execution remains pending.

### TTZ v1.2 §§4.4, 4.6, 11.4 — live-history traceability (source inspection only)

| Runtime requirement | Source guard inspected at d39b2f74 | Outstanding evidence |
| --- | --- | --- |
| Adjacent genuine history, no generated feedback | GlVideo.temporalSource selects id-1 original color and EngineGpuFramePipeline.spatialHistoryMotion requires matching prepared pair; previous spatial image is rebuilt from original capture | Live capture and pair admission under loss/rotation |
| Temporal gap and freshness | GlVideo.temporalSource rejects nonmonotonic arrivals, gap > MAX_HISTORY_GAP_NANOS, older-source age >= maxAge; rechecks after submission | Actual stalled capture and resumed cadence |
| Cached result expiry | GlVideo.cachedSpatialSource drops temporal texture to spatial result if oldest arrival absent, future or expired | Repeated live presentation crossing age boundary |
| Explicit reset | GlVideo.resetSpatialHistory clears cached identity, arrival, attempt, sets first-frame barrier and clears prepared motion | Actual runtime reset under session/geometry change |
| Deadline and fallback | GlVideo.spatialSource and temporalSource check deadline and age; temporal failure returns spatial; spatial failure returns genuine source | End-to-end GPU completion and physical deadline metrics |

These are source observations, not live runtime test results. Offscreen shader zero weight does not establish a real session reset; the current production temporal probe's valid adjacent fixture uses zero displacement and policy-derived weight rather than the runtime's fixed 0.08. Next isolated GPU task: nonzero valid reprojection with packed flow and runtime weight, including a nonvacuous accepted-history control. Gate 5 and physical qualification remain open. No production renderer behavior changed.


## Nonzero packed reprojection — 2026-12-10, implementation pending GPU evidence

- TTZ v1.2 §§4.4, 10 (Gate 5), 11.1–11.4: [5abdb96f](https://github.com/lsiwo/motionfg-android/commit/5abdb96fc19bef6991c3987b23ebdb06dae519bd) adds an actual production temporal shader fixture using a known +1 LR pixel current-to-previous translation (packed RGBA8, range 1, tile size 1, scale 2, runtime weight 0.08). Synthetic HR observations deliberately carry alternating subpixel detail. The scene shader must admit the pair; a closed-form linear-light mean correction independently predicts output. All 108 interior RGB components must change in the expected direction and agree within one code value; all 72 exterior RGB components must remain exact, with alpha 255. The leftmost block is a local range extremum, the rightmost lacks an in-bounds history endpoint. This is a shader contract fixture, not a measured flow solver or full SR pipeline.
- Independent host arithmetic verified fixture geometry, nonzero expected changes, unclipped interior projection and max input residual 0.057719 (<0.08). [1a915d79](https://github.com/lsiwo/motionfg-android/commit/1a915d790de353034c164d3350bb03bca57e4219) extends CI's required marker; two positive and five negative string fixtures passed. Both source and workflow blobs retrieved and matched. This is **not** Java compilation or GPU execution evidence. Exact-head Android CI remains required.
- No production shader/runtime changes, no release authorization or Gate 5 closure. Live capture, history lifecycle, real flow fields and physical Adreno/Mali performance remain open. Rollback: revert these isolated probe/CI commits together if necessary; preserve the prior fallback guard.


## OBSERVED — packed nonzero translation, exact-head CI

- HEAD `9da730b53557183c592a7ff53adb2c959676352e`: [Android CI 48623018477](https://github.com/lsiwo/motionfg-android/actions/runs/48623018477) completed successfully, 22 successful jobs, publication skipped; [Native Cost 48623018038](https://github.com/lsiwo/motionfg-android/actions/runs/48623018038) succeeded. Actual instrumentation output in [SR job 149435187399](https://github.com/lsiwo/motionfg-android/actions/runs/48623018477/job/149435187399) contains `packed_translation=PASS moved_channels=108 border_channels=72 translation_max_error=0`, instrumentation code -1. This supersedes pending GPU evidence for the synthetic translation fixture only.

## Borrowed GPU motion identity and reset — implementation pending exact-head CI

- TTZ v1.2 §§4.4, 8.3, 10 Gate 5, 11.4. [9be5e30e](https://github.com/lsiwo/motionfg-android/commit/9be5e30ed158c8d4c24afe29c92cce735ce79317) applies the previously prepared full GPU diagnostic patch. The existing actual pipeline produces borrowed reverse-flow and mask texture handles; assertions check exact adjacent capture identity, distinct live texture handles and metadata, rejection of reversed/same/wrong/nonadjacent identities, reuse for the same pair, and stale-pair rejection after rebuild. The 640x360 group builds a new adjacent pair as a positive control before reset and requires rejection after reset. Existing FG output parity and timing trials are unchanged. The reset control is outside the measured timing trials.
- [6756abab](https://github.com/lsiwo/motionfg-android/commit/6756ababcf8853fe44b7de3b4186116b722c192e) emits `MOTIONFG_SR_MOTION_IDENTITY: size=... identity=PASS reset=...` as a separate line; the existing full-GPU report parser strictly validates the timing-row suffix, so appending fields to that row would be incompatible. The Java assertions fail instrumentation on any contract violation; the separate marker is diagnostic and is not yet a new mandatory parser field. Readback of source blob confirmed. No local Android compilation or execution claimed.
- This qualifies neither actual pixel quality of SR consuming these borrowed textures nor live GlVideo age/session reset, nor physical GPU performance. No production renderer/defaults, acceptance thresholds, main or release changed. Gate 5 remains open. Next: read exact-head full GPU instrumentation lines and then exercise production SR consuming the borrowed flow/mask, retaining the existing fallback and reference checks. Rollback: revert the two isolated probe commits together if necessary.


## Borrowed flow integration and evidence validation — pending exact-head GPU execution

- Previous HEAD `d4c469b24540efcccc5a7fdbd59265524a63a700`: [Android CI 48627235129](https://github.com/lsiwo/motionfg-android/actions/runs/48627235129) completed successfully (22 executed jobs, publication skipped); Native Cost 48627235065 also succeeded. Full GPU job 149453654344 succeeded. Its stdout JSON confirms OUTPUT_COVERAGE_ONLY; the new identity marker itself was not exposed in the retrieved job log, so no independent per-marker assertion is made from that log.
- TTZ v1.2 §4.4, Gate 5, §11.4: apply the two previously prepared patches atomically. Actual same-context flow/mask outputs from the existing isolated GPU flow diagnostic are consumed by the exact production SDR spatial, scene and temporal assets, scale 2, weight 0.08, three 32x24 fixtures. The quantized sRGB CPU contract oracle consumes the expanded GPU motion, checks RGB within one code and rejected blocks exactly, requires opaque alpha and exact flat fallback. CPU oracle compiled and ran on the host; 108 changed channels, two rejected corruptions, three exact fallback modes, two scene cases. Add oracle test to Linux and Windows verify entrypoints.
- Evidence parser requires the three identity rows (reset control at 640x360) and three production-flow SR rows, validates ranges, scope, mode, completeness and exact rejection. No moving accepted blocks is a legitimate negative result, not a quality claim. Existing thresholds and release_qualified=false are preserved. Source patches checked against full exact-head file contents. Full Android compilation, execution and all parser self-tests on the merged tree remain to be confirmed by CI.
- This is offscreen diagnostic-only. Neither GlVideo live pair admission nor physical performance, HUD/ringing/flicker quality or Gate 5 closure is demonstrated. No production defaults or release changes. Rollback: revert this atomic diagnostic-only commit if needed.


## Effective input continuity — runtime fix, local host evidence

- TTZ v1.2 §§4.4, 4.6, 10 Gate 5, 11.3–11.4: GlVideo.capture previously reset history on SurfaceTexture dataspace change only; supplied ColorSignal could change transfer, gamut or range without changing that dataspace. Track effective color interpretation and screen/decoder RGB/decoder YUV/demo source identity by values, not object identity. No new per-frame allocation, GL readback or wait. Preserve dataspace reset and existing first-frame barrier, freshness, confidence, deadline and fallback conditions. Reset tracker on input creation and size resource replacement; do not claim actual source clock discontinuity handling from this fix.
- Local javac + java ran EngineSrInputContinuityTest: 19 checks passed, covering effective signal changes, stable observations, source transitions, resource reset, invalid input with no state mutation. Integrated the host test into both verify entrypoints. Android compilation and live capture transitions are not yet verified; Gate 5 stays open. Previous b338a26 Android CI 48654527780 was still in progress at inspection; Native Cost passed. Research workflow preserves active verification (cancel-in-progress is false for this branch). No release/default/threshold changes.
- Rollback: revert this isolated continuity commit if necessary. Do not treat local state-machine coverage as physical validation.


## OBSERVED — integrated borrowed production flow

- Exact HEAD `b338a26d84485be19dd61fe29e4ac04d7bc4bc95`: [Android CI 48654527780](https://github.com/lsiwo/motionfg-android/actions/runs/48654527780) completed successfully. [Full GPU job 149540578071](https://github.com/lsiwo/motionfg-android/actions/runs/48654527780/job/149540578071) report: identity verified at 640x360, 1280x720 and 1920x1080; explicit reset verified at 640x360 only. Actual production-flow results: mode 0 accepted 708 blocks, expected/actual 396 changed channels; mode 1 scene_cut=true, zero accepted/changed; mode 2 flat, zero accepted/changed. All three 9216-RGB-component rows max code error 0. Moving output changed=false. Offscreen only, no physical or quality claim.

## Source-clock continuity and moderate translation control — implementation pending Android CI

- TTZ v1.2 §§4.4, 4.6, Gate 5, 11.4. Apply the two previously prepared patches together. Raw SurfaceTexture timestamp is retained separately from the arrival/deadline clock and the pacer substitute for invalid timestamps; compare consecutive captured source timestamps only. Invalid/duplicate/backward samples clear the source anchor, the next valid frame cannot reuse them, gap > existing 120 ms resets, exact boundary is admitted. Reset timestamp anchor on input interpretation/size/input replacement. Runtime timestamp reset is gated on SR requested; no FG pacing policy or source clock rewriting. Local javac/java on the patched continuity sources verified 40/40 checks (19 prior, 21 new). Both complete patches checked against exact-head source hunks; Android and live behavior remain unverified.
- Add mode 3, 32x24 moderate-contrast one-pixel translation at scale 2 only, keeping existing nine-case comparator counts and original scene-cut/flat fixtures. Requires scene gate clear, reports actual trusted moving samples separately from changed channels, allows zero as a negative result. No solver/scene threshold change. Parser requires four production-flow rows with bounded mode-3 trust count; previous fixtures extended. No new GPU output claim. Full merged-tree parser tests and GPU execution require CI.
- Current base `db5a9bea0eadb5dc623d81fbc3e5daaf16a7152b` Native Cost success; Android CI 48655163645 already in progress, not queued, with no reported failed jobs at inspection. Workflow preserves active research runs; no manual cancellation, rerun or extra permission. Revert this isolated commit if required. Gate 5, physical qualification, live deadline and HUD/ringing/flicker evidence remain open. No release/main changes.


## Runtime freeze regression — containment, owner decision required

- OBSERVED: exact HEAD `db5a9bea0eadb5dc623d81fbc3e5daaf16a7152b`, [Android CI 48655163645](https://github.com/lsiwo/motionfg-android/actions/runs/48655163645), Linux job 149545442355 and Windows job 149545442990 failed at verifySource / M4_25RuntimeDeltaSmokeTest.py, which delegates to verify_m4_runtime_freeze.py. Both logs contain `SR_INPUT_CONTINUITY: 19 checks passed` followed by freeze rejection: added EngineSrInputContinuity.java and changed GlVideo.java (expected SHA256 295ea609ca0bfcf6ebdf53115e4008b961f11ace3abf9724f462171080a56ae7, actual fe3bc51a833d748c4b5001bb7cb7f13a67a96069d7ff6e060d62c30c6b0a3f60). This is a scope/manifest failure, not evidence that the continuity algorithm fails its host tests.
- Containment: restore the exact GlVideo blob from successful b338a26 (a458ed78390aa8909ecfd2abc2b1d699cc491375). Relocate the unchanged 40-check candidate helper from distributable app/java to tests/research (blob abed51f40bf4a0a068e1822358aba48148988d11), retaining its host test and both verification entrypoints. Preserve the moderate-translation diagnostic and parser. The two runtime fixes are now research candidates, NOT active runtime behavior; proposed integration remains recoverable from commits db5a9be and 2b329e0. Historical claims above about active runtime integration are superseded by this containment entry.
- No modifications to baseline/patch SHA256 manifests, approved paths, freeze verifier, thresholds or release. Owner decision required before adding the new runtime path and approving exact GlVideo digest under the existing freeze policy. Do not treat a passing candidate test or a general continue instruction as this approval. The pending 2b329e0 CI may be superseded by the corrective push under normal GitHub concurrency; no manual cancellation or rerun. Exact-head full verification still required. Gate 5 remains open, no live or physical claim. A-06 and physical qualification remain separately blocked. No main/tag/release changes.


## Research-only local temporal-history mask — GLES prototype

- The next Gate 5 research step adds a separate instrumentation-only fragment shader. It consumes the actual same-context reverse-flow and reverseMask texture handles produced by EngineGpuBidirectionalFlow and EngineGpuConsistency; the test does not upload or substitute a synthetic flow field.
- The existing GPU motion adapter's exact MOTION_FIELDS decode, confidence, consistency, and bounds contract is shared with the local-mask shader. The candidate partitions each 8x8 low-resolution flow cell into four 4x4 low-resolution history subtiles. At scale 2 each output mask cell covers 8x8 reconstructed pixels; the 32x24 fixture therefore has 48 mask cells.
- A subtile is accepted only when every covered reconstructed pixel has a valid reverse-flow sample, an in-bounds warped endpoint, and a maximum per-channel linear-sRGB residual no greater than 0.02. Missing flow and residual failures reject only that subtile. The original global scene-cut result is not overridden.
- GPU binary-mask readback is compared cell-for-cell with an independent Java CPU oracle using the motion vectors read back from the existing GPU adapter and the same current/history spatial outputs. Static mode 0 is a required non-vacuous positive control; flat mode 2 must reject every tile. Moving and moderate-translation modes are reported without requiring a positive result.
- Scope is limited to the offscreen GLES diagnostic on the disposable Android emulator / host software renderer. It does not change the production temporal shader, runtime allocation plan, M4.28 freeze manifest, thresholds, app defaults, or release status. The 0.02 residual bound remains exploratory; this is not physical-device, game-quality, latency, or performance qualification. Exact-head CI results must be appended after execution.

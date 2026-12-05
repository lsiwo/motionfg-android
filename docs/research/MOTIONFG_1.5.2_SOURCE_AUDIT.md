# MotionFG 1.5.2 — Source Audit (initial)

**Baseline:** `55c41be7daaffa5baf07e0e71d52a9f7f7a38fe4`  
**Audit date:** 2026-12-05  
**Status:** source inspection and isolated deadline-policy implementation; no physical device performance test has been performed.

## 1. Confirmed source architecture

The source contains a stable GLES renderer and an isolated experimental 1.4 GPU frame-generation pipeline. The presence of experimental classes does not prove that the experimental pipeline is active in every session or on every device. Runtime selection and fallback transitions remain an audit item.

### Experimental GPU path

The inspected source establishes this stage order:
1. Color textures for frame A and frame B.
2. R8 luma extraction for both frames.
3. Two luma pyramids.
4. A→B and B→A flow estimation.
5. Forward/backward consistency maps in A and B coordinates.
6. Bidirectional reconstruction into a reusable output texture.
7. Deadline re-check before the result is declared presentable.

The EngineGpuFramePipeline validates that flow, consistency, reconstruction, memory planning, timer adapter, and cost model share compatible ownership/configuration. It uses a warm-up phase that discards generated output while collecting measurements.

### Flow shader behavior

**CONFIRMED — source inspection of app/assets/shaders/engine_flow.frag.**
- The solver is a bounded integer patch matcher, not a neural optical-flow model.
- Matching uses local luma patches and absolute-difference/SAD error.
- Search proceeds coarse-to-fine. A coarser flow estimate predicts the finer-level displacement; the prediction is doubled between adjacent pyramid levels.
- Candidate search is bounded by the configured search radius and maximum displacement.
- It tracks best and second-best patch costs. Early termination skips candidate patch reads when partial SAD already exceeds the current second-best cost.
- Confidence combines local texture variance, best-vs-second-best uniqueness, and photometric error.
- Subpixel refinement uses a 1D parabolic minimum around the best integer offset, and only runs above a confidence threshold and inside the local search/displacement bounds.
- Output stores motion, confidence, and photometric error. RGBA16F signed vectors are preferred; RGBA8 uses an encoded vector representation.

**Engineering implications (INFERRED):**
- Repeated textures, low-texture regions, thin moving structures, disocclusion and large illumination changes can make patch correspondence ambiguous. Confidence should therefore be treated as a rejection signal, not a guarantee of correct motion.
- Search radius and patch radius directly trade GPU work against correspondence robustness. Increasing both globally can reduce deadline admission even if local flow quality improves.
- A per-pixel neural model is not present in this shader path.

### Pyramid behavior

**CONFIRMED — source inspection of engine_pyramid.frag.**
Each 2:1 reduction uses a clamped 3×3 binomial footprint with weights equivalent to [1 2 1] × [1 2 1] / 16. Explicit integer texel fetches and edge clamping make odd-dimension handling deterministic.

### Consistency behavior

**CONFIRMED — source inspection of engine_consistency.frag.**
- Each direction is checked against the reverse field sampled at the forward-warped destination.
- The residual is the magnitude of forward plus reverse displacement.
- The rejection threshold is max(alpha + beta * motionMagnitude, epsilon).
- Confidence is bounded by the weaker directional confidence and reduced by normalized residual.
- Output channels encode reliability, rejection, normalized residual and confidence.

**Engineering implication:** this is a useful occlusion/mismatch guard, but a flow-consistency test alone cannot recover true hidden scene content behind an occluder.

### Reconstruction behavior

**CONFIRMED — source inspection of EngineGpuReconstruction.java.**
The reconstruction owner receives frame A/B, forward/backward level-zero flow, two directional consistency masks, encoding/range metadata and a temporal phase. It owns a reusable framebuffer/output target; it does not allocate a new output texture for every frame pair. It prefers a renderable half-float target and falls back to RGBA8 when necessary. The shader path still needs a dedicated visual and numerical audit before its quality can be characterized.

## 2. Timing and deadline behavior

**CONFIRMED — source inspection of EngineGpuStageCostModel, EngineGlesTimerQueryAdapter, EngineGpuFramePipeline, and EngineDeadlineScheduler.**
- Timer queries are optional and used only when GL_EXT_disjoint_timer_query is available with sufficient counter precision.
- Query polling checks result availability before reading; query objects are held in a bounded three-slot ring per stage.
- A disjoint event invalidates timing samples.
- If timer queries are unavailable, aggregate calibration uses GLES 3.0 sync objects polled with timeout zero on later frame boundaries.
- The rolling model uses up to 31 samples per stage, requires at least 8 samples, selects a conservative p95 sample and adds 25% headroom.
- Geometry, output format or EGL context-generation changes invalidate measurements.
- The scheduler rejects cold cost models, invalid/future GL copy-submit times, stale queued copy submissions, expired deadlines, and mandatory work that cannot fit.
- Optional fine refinement and hole-fill are admitted only from remaining time.
- The pipeline checks the absolute presentation deadline again after submitting GPU work; a late result is not marked ready.

**Risk to verify experimentally:** aggregate fence duration includes GPU completion plus the CPU elapsed interval and is not equivalent to a pure GPU timer-query duration. It is conservatively used as a whole-pipeline estimate; calibrating and resetting it under thermal/frequency changes needs real-device validation.

## 3. Frame pacing observations

**CONFIRMED — source inspection of FramePacer.java and MotionEngine.java.**
- Adaptive output is clocked from Choreographer display-vsync callbacks in MotionEngine, not a millisecond handler timer.
- FramePacer carries a content timeline that advances by the target output period rather than re-anchoring on every captured frame.
- A single long gap is treated as a stall/drop candidate; a slower cadence is adopted only after repeated agreement.
- Pending source frames can be replaced while a pair is busy, avoiding an unbounded stale-frame queue.
- Missed output deadlines and replaced pending source frames are counted separately.
- Adaptive synthesis has an explicit phase ceiling.
- Low-latency mode changes pair scheduling policy.

**Confirmed after the first-pass trace:** FramePacer uses the SurfaceTexture producer timestamp as content time, while the experimental freshness gate uses GL copy-submit time recorded immediately after glDrawArrays queues the external-to-color conversion. These are deliberately separate values. The latter does not include producer/BufferQueue delay before latch. End-to-end age and clock-domain compatibility remain runtime-measurement tasks.

## 4. Potential investigation targets (not yet confirmed bugs)

These are audit hypotheses, not defect reports:
1. **Flow precision:** quantify RGBA8 vector quantization error at small/subpixel motion and at maximum displacement against the RGBA16F path.
2. **Texture ambiguity:** add deterministic repeated-pattern and flat-region cases to test confidence rejection.
3. **Boundary behavior:** test clamped patches at image edges and odd dimensions against a CPU reference.
4. **Disocclusion:** measure how often consistency rejection leaves holes and how reconstruction handles them; avoid treating invalid areas as solved.
5. **Temporal stability:** run camera-pan, thin geometry, HUD and text sequences at irregular frame intervals.
6. **Thermal drift:** ensure p95 windows and headroom remain safe after 30-minute sustained sessions; verify timing reset/recalibration behavior after thermal state changes.
7. **Phase cadence:** test every phase independently at 2×, then 3×/4×; verify source-frame fallback when any phase cannot meet deadline.
8. **Stable vs experimental path:** trace exact runtime selection, failure handling and state reset across enable/disable, resize and EGL context loss.
9. **VSync and display cadence:** validate actual presentation behavior on 60/90/120/144/165/240 Hz displays where available; do not infer scanout from software counters.

## 5. Immediate next engineering actions

1. Read the remaining reconstruction shader and the stable renderer's motion/warp shaders; build a stage-by-stage CPU reference.
2. Audit the full MotionEngine draw/present state machine and GlVideo resource lifecycle, including EGL recovery.
3. Trace timestamp creation and propagation from capture callback to output.
4. Create deterministic golden sequences and numerical shader tests before changing flow search or confidence.
5. Capture baseline source-suite, Android build, and CI evidence in a reproducible report.
6. Only after these steps, implement isolated changes behind the existing fallback and compare the same sequences.

## 6. Source files inspected

- app/java/dev/lsiwo/motionfg/MotionEngine.java
- app/java/dev/lsiwo/motionfg/GlVideo.java
- app/java/dev/lsiwo/motionfg/FramePacer.java
- app/java/dev/lsiwo/motionfg/EngineGpuFramePipeline.java
- app/java/dev/lsiwo/motionfg/EngineGpuBidirectionalFlow.java
- app/java/dev/lsiwo/motionfg/EngineGpuFlow.java
- app/java/dev/lsiwo/motionfg/EngineGpuConsistency.java
- app/java/dev/lsiwo/motionfg/EngineGpuReconstruction.java
- app/java/dev/lsiwo/motionfg/EngineDeadlineScheduler.java
- app/java/dev/lsiwo/motionfg/FrameDeadlinePolicy.java
- app/java/dev/lsiwo/motionfg/EngineGpuStageCostModel.java
- app/java/dev/lsiwo/motionfg/EngineGlesTimerQueryAdapter.java
- app/java/dev/lsiwo/motionfg/EngineQualityPolicy.java
- app/assets/shaders/engine_flow.frag
- app/assets/shaders/engine_pyramid.frag
- app/assets/shaders/engine_consistency.frag
- app/assets/shaders/engine_reconstruct.frag
- app/assets/shaders/flow.frag

## 7. Timestamp and presentation-deadline trace — updated after implementation

**CONFIRMED — source inspection of MotionEngine.consumeInput(), MotionEngine.drawTick(), MotionEngine.present(), GlVideo.latch(), GlVideo.capture(), GlVideo.drawExperimentalSafely(), EngineGpuFramePipeline.buildRealtime(), and EngineDeadlineScheduler.**

- SurfaceTexture is latched with updateTexImage(); GlVideo.latch() returns SurfaceTexture.getTimestamp().
- FramePacer receives that SurfaceTexture timestamp as the source/content timeline timestamp.
- After issuing the external-to-color conversion draw call with glDrawArrays(), GlVideo.capture() records frameCopySubmitNs[slot] = System.nanoTime(); GPU completion is not implied.
- The experimental freshness gate receives the minimum CPU timestamp recorded immediately after each external-to-color copy draw call is submitted. The parameter is now explicitly named frameCopySubmit/oldestFrameCopySubmit; this is neither the producer timestamp nor GPU copy completion and does not measure pre-latch BufferQueue age.
- MotionEngine.drawTick(now) now derives one absolute deadline from the scheduled tick using FrameDeadlinePolicy.nextPresentationDeadline(now, effectiveTargetFps()) before the optional motion-estimation submission. The same value is passed through present() into gpu.output().
- In adaptive mode, now is Choreographer.FrameCallback.frameTimeNanos; in free mode it is System.nanoTime(). The generation deadline is no longer restarted immediately before gpu.output().
- The GL render path rechecks frame-arrival age and completion deadline after GPU submissions before declaring the experimental output ready.

### Finding T-01 — GL copy-submit freshness is narrower than end-to-end freshness

This is a confirmed semantic limitation in the current admission gate, not a confirmed visual defect. The freshness value used by the experimental pipeline is recorded immediately after the CPU submits the external-to-color conversion draw call. A frame delayed in the producer/BufferQueue before SurfaceTexture latch, or a copy command still waiting in the GPU queue, is therefore not aged during that part of its lifecycle.

**Test still required:** inject/observe controlled producer cadence and queue delay; log producer/SurfaceTexture timestamp, callback arrival, latch start/end, GL copy-submit time, an instrumented GPU-completion signal if available, pair age at synthesis start, and actual swap. Before subtracting producer timestamp from System.nanoTime, verify that the concrete VirtualDisplay implementation exposes a compatible monotonic timebase. SurfaceTexture timestamps are source-dependent and should not be assumed comparable across instances or process runs.

### Finding T-02 — deadline restart after input/motion work was removed

The previous implementation started the generation window at presentStartedNs + one target period, so work already spent in the current drawTick() was excluded from the experimental budget. The implementation now anchors the window to the scheduled output tick and carries that absolute deadline through GPU submission. This is intentionally conservative: late ticks and slow motion estimation leave less time for synthesis, increasing genuine-frame fallback rather than admitting late synthetic output.

**Remaining limitation:** this is a software admission deadline, not a guarantee of SurfaceFlinger latch or physical scanout by that instant. BufferQueue, compositor scheduling, swap interval, and display timing still require runtime traces.

### New deterministic checks

- FrameDeadlinePolicyTest.java validates 60/120 Hz periods, minimum target cadence, delayed-work non-extension, and overflow handling.
- FrameDeadlineAnchorSourceSmokeTest.py verifies that drawTick computes the deadline before motion estimation and forwards the same value through both present() paths.
- EngineDeadlineSchedulerTest.java now describes its freshness input as GL copy-submit time rather than producer source time.
- The tests were integrated into verify.sh. Passing them locally/through CI must be confirmed separately from physical device behavior.

### Updated priority

1. Capture a Perfetto/FrameTimeline runtime trace and measure callback dispatch, source queueing, tick-to-swap, swap blocking, and actual presentation.
2. Determine whether VirtualDisplay/SurfaceTexture timestamp semantics can be safely correlated with System.nanoTime on target OEMs.
3. Build deterministic CPU/golden references for optical flow and reconstruction before changing shader search or confidence policy.


## 8. Related expanded trace

See [MOTIONFG_FRAME_TIMELINE_AUDIT_RU.md](MOTIONFG_FRAME_TIMELINE_AUDIT_RU.md) for the detailed capture path, Android timestamp contracts, deadline change, and a device-runtime validation matrix.


## 9. Дополнительная проверка stale-source handling

**CONFIRMED — source inspection of `CaptureService.configureCapture()`, `GlVideo.openInput()`, `GlVideo.latch()`, `GlVideo.capture()`, and both `FramePacer` pair-start paths.**

- The capture route is `MediaProjection → VirtualDisplay → Surface → SurfaceTexture → external OES texture`; this app path does not use CPU `ImageReader` readback as its primary capture route.
- Source/content time comes from `SurfaceTexture.getTimestamp()`.
- Local arrival time is recorded after the external-to-color copy draw is submitted.
- Adaptive pair creation checks content-clock expiration; both adaptive and non-adaptive paths now share a local pending-arrival age gate.
- The prior adaptive comparison of local `now` against the absolute SurfaceTexture source timestamp was removed because Android does not guarantee a common zero point for every source/OEM.
- A stale non-adaptive pair is reduced to factor 1 and presented as a genuine source frame, so optical-flow estimation is skipped.

**Initial hypothesis T-03 — ordinary mode may admit a delayed pending pair (code-path gap now closed).** This was not a confirmed user-visible defect. The local monotonic stale-pair gate is now shared by adaptive and ordinary schedulers; runtime traces must establish whether it reduces visible stutter. The local arrival stamp is recorded after latch, so it cannot detect age accumulated before SurfaceTexture delivery.

Do not compare `SurfaceTexture.getTimestamp()` directly against `System.nanoTime()` until the VirtualDisplay producer clock domain has been checked on the target OEM. Android documents the SurfaceTexture timestamp zero point as source-dependent. AOSP reference code queues a VirtualDisplay sink buffer with `systemTime()`, but this is not an all-OEM contract.

### Next diagnostic action

Add diagnostic-only local timestamps around callback, latch, copy submit, pair start, tick/deadline and swap; keep source timestamp in a separate field until clock-domain validation. Correlate logs with Android Perfetto FrameTimeline. The shared `SourceFrameStalenessPolicy` is already implemented and host-tested in both schedulers; runtime traces must determine whether its threshold should be tuned. Do not globally increase flow search radius before this trace.

Detailed procedures and acceptance criteria are in [MOTIONFG_FRAME_TIMELINE_AUDIT_RU.md](MOTIONFG_FRAME_TIMELINE_AUDIT_RU.md), updated with the additional stale-pair and Perfetto protocol.


**Implementation update:** `SourceFrameStalenessPolicy` is now covered by `SourceFrameStalenessPolicyTest`, and both scheduler paths have stale-source regression cases. These host-side checks are integrated into `verify.sh`; execution on the branch still requires CI or a local checkout.

## 10. Experimental reconstruction HUD protection — profile-tiered

**CONFIRMED — source inspection of `interpolate.frag`, `engine_reconstruct.frag`, `EngineQualityPolicy`, `EngineGpuFramePipeline`, and `EngineGpuReconstruction`.**

The stable renderer already has a screen-space HUD guard because MediaProjection supplies the final composited image, not independent game-world and UI layers. The first experimental reconstruction shader did not carry that guard. This could allow a valid world-motion vector to pull fixed or changing screen-space glyphs into a synthetic position.

The research branch now passes a profile-selected HUD guard tier into the experimental reconstruction pass:

- **Performance (tier 1):** four cardinal neighbour comparisons; a dynamic centre is held from the nearer real capture when at least three neighbours remain stable between source images.
- **Native (tier 2):** retains the cardinal comparisons, adds four diagonals, and checks Sobel-like edge direction and magnitude for persistent translucent HUD boundaries. A six-of-eight stable neighbourhood or the translucent-edge test selects the nearer genuine source observation.
- Both tiers share conservative early gates on warped disagreement and motion confidence. Static screen-space pixels are blended at their original coordinates when the source image indicates the world is moving beneath them.
- Tier 0 remains a supported explicit disable mode inside the reconstruction owner, but public Native/Performance profiles select tiers 2/1 respectively.

This is image-space inference only. It is not a true HUD-less buffer, alpha mask, UI resource, or object classification. Animated world elements with locally stable neighbourhoods can still resemble UI; false positives can create a small temporal step because the guard deliberately chooses a real capture rather than inventing a glyph state.

### CPU-reference boundary

`EngineBidirectionalReconstruction` validates vector direction, tile-grid sampling, valid warp bounds, reliability weighting, one-sided fallback, nearest-source fallback, and RGB linear-light-independent sample fusion. It does **not** currently implement the shader's full photometric disagreement policy, screen-space HUD guard, translucent-edge Sobel checks, or exact SDR/PQ transfer functions. Its tests are not a complete golden-image oracle for `engine_reconstruct.frag`.

Before promoting algorithm changes, build a small deterministic shader-vs-CPU corpus with:
- static opaque HUD over a translating background;
- timer/digit change with stable UI outline;
- translucent reticle over a moving high-contrast edge;
- text scroll or animation that must not be mistaken for fixed HUD;
- world object with a locally stable silhouette;
- disocclusion, screen border and large-motion cases;
- SDR and PQ-encoded HDR inputs.

Acceptance requires per-pixel error maps and separate HUD edge/character-region metrics, plus a GPU cost comparison for each profile. The current Python checks validate source wiring and selected threshold logic; they do not compile/run GLES shader output or establish device performance.
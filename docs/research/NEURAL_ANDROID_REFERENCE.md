# MotionFG portable neural execution reference v1

The Python logistic fusion and coverage-repair models share 12 normalized features, 16 tanh units and one scalar logistic residual. Their semantics differ: schema/Kind 1 FG fusion versus Kind 2 context correction. Both remain experimental. No pretrained downloads, no NVIDIA weights, no device-vendor runtime, no root requirement. The new Java class is deliberately uncalled by GlVideo and MotionEngine; no checkpoint bundled in the APK.

## Binary format

Exactly 1805 bytes: ASCII MFG1, one kind byte, 225 IEEE754 binary64 big-endian coefficients (192 row-major hidden, 16 bias, 16 head, one offset). Export validates original JSON and records source/binary SHA256. Java requires an independently supplied 32-byte expected digest, copies bytes before checking, rejects wrong size/kind/magic/nonfinite/out-of-range coefficients and invalid normalized features/prior. Hash alone is not signature, quality approval, or provenance authentication. Future release manifests must pin accepted model, feature contract and backend; no arbitrary model import enabled. Both access modes can eventually use the same unprivileged computation.

## Parity

Same logistic formula as Python including clamped logit. Python generates 96 deterministic feature/prior cases per checkpoint and feeds Java test through binary stdin. Fixture checks four models (two kinds, zero/nonzero heads) = 384 planned comparisons with tolerance 2e-12, invalid/truncated/corrupt/wrong-schema inputs, nonfinite coefficients with matching hash, immutable model and invalid features. Actual trained checkpoints additionally exported and parity checked in research CI (192 more cases, if both training stages succeed). Java test runs through native Linux/Windows verification. Exports remain CI research artifacts. No proof of runtime quality, numerical GPU parity, Android performance, RGB/HDR support or frame pacing. Future step: admission gates tied to validated feature producer, signed/pinned models, device capabilities, resource limits and deadline fallback. Do not select neural backend merely because root is present.

Main and releases unchanged. Historical baseline untouched; new runtime reference explicitly allow-listed and pinned. Full CI pending.

## Coverage feature producer and frame parity

The new [COVERAGE_ANDROID_REFERENCE.md](COVERAGE_ANDROID_REFERENCE.md) extends the scalar Java inference reference with full endpoint splat, analytic baseline, trusted context and learned output. No renderer activation. Prior scalar parity completed on both OSes; full frame parity pending.

## Worker-side optional inference admission

New pure Java EngineInferenceGate separates externally approved model/backend availability, generation/sequence identity, monotonic source freshness, measured preprocess/inference/postprocess costs and presentation reserve. Preflight subtracts costs one at a time to avoid integer overflow. Completion and pre-presentation checks reject stale, malformed or late output. The caller must enforce trusted model approval, provide measured costs, validate tensor/output contents, maintain generation and sequence snapshots, and repeat admission at presentation. No scheduler, worker, model loader change or renderer call is introduced. Non-READY means the caller must retain the existing analytic/GLES path. Timestamp contract uses nonnegative values in one clock domain. OBSERVED: local javac --release 11 and Java test passed 18 checks (exact budget, overflow, unapproved, unavailable, stale identity/age, invalid timestamps, deadline and invalid output). Both host verify scripts register the same test. Full CI pending; no device claim. This is a prerequisite for Gate 3, not completion of Gate 3. Rollback by reverting the isolated research commit.

# GLES Output Capture Adapter — research-only

Статус: source implementation added; CI/build pending; physical-device validation not performed.  
Дата: 2026-12-06.

## Цель

Получать reproducible SDR RGBA8 output texture из отдельного GLES test harness, чтобы сравнивать candidate output с golden-frame references. Это не production capture feature и не изменение renderer output path.

## Реализация

Класс: app/src/test/java/dev/lsiwo/motionfg/EngineGlesOutputCaptureAdapter.java (local unit-test source set; excluded from production APK).

- GLES 3.0 Pixel Pack Buffer ring, 2–4 slots; размеры PBO preallocated from maxWidth × maxHeight × 4.
- Readback issued via glReadPixels into PBO offset 0.
- glFenceSync + glFlush after each submission.
- pollCompleted checks glClientWaitSync with timeout 0 and maps only signaled PBOs.
- If all slots are busy, submitTexture returns false and increments droppedSamples; it never blocks to wait for a free slot.
- CapturedFrame records width/height, frame index, source timestamp, pixel format and bottom-left row origin.
- Caller owns image encoding, row flip, hash generation and dataset metadata.
- Context owner is validated through GlContext; lost contexts abandon handles without issuing GLES deletes.
- glFinish is permitted only during close() when an exceptional readback has no trustworthy fence; it is not called by submitTexture or pollCompleted.

## Supported scope and limitations

- First revision supports SDR RGBA8 only. HDR/PQ/scRGB and half-float readback are deliberately excluded until exact readback format, color-space/transfer-function and conversion behavior are validated.
- Input must be a complete 2D RGBA8 texture attached to a complete framebuffer. External OES textures must first be rendered into a 2D target by the caller.
- Readback is asynchronous by design but driver implementations may still vary. No zero-copy or guaranteed non-blocking GPU claim is made.
- The adapter lives in app/src/test/java, is compiled with the local unit-test source set, and is excluded from the production APK. It is not referenced from MotionEngine.java or GlVideo.java and does not change production GLES rendering.
- It does not persist or log captured screen content. Test harness must use synthetic/public test frames and explicit local export only.

Android GLES30 API reference confirms the PBO-offset glReadPixels overload (available from API 24+) and that glMapBufferRange returns a Buffer guaranteed to be a ByteBuffer [SOURCE_REGISTER S19]. The adapter preserves separate read/draw framebuffer bindings, PBO binding, pack alignment and row/skip pixel-store state.

## Verification

Source guard: tests/EngineGlesOutputCaptureAdapterSourceSmokeTest.py, registered in Linux verify.sh and Windows tools/verify.ps1. It checks PBO/fence/map lifecycle, zero-timeout polling, absence of hot-path glFinish, context-loss cleanup and non-integration into production renderer.

This source test does not execute GLES calls. The following remain mandatory before the adapter can be marked device-validated:
1. Android build compile against the pinned compileSdk.
2. Run on Adreno and at least one Mali device with a synthetic color-pattern texture.
3. Compare captured bytes after bottom-left row flip against CPU reference hashes.
4. Verify slot exhaustion drops diagnostics without delaying presentation.
5. Exercise EGL context loss and cleanup.
6. Measure readback cost separately; never include capture overhead in production FPS claims.

## Rollback

Remove app/src/test/java/dev/lsiwo/motionfg/EngineGlesOutputCaptureAdapter.java, its source guard, verify registrations and this document. No production renderer or capture path depends on the adapter.

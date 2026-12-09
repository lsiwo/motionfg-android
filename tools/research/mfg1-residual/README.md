# MFG1 residual shader parity probe

Research only; not linked into Android. The shader computes the 16-neuron residual from 12 normalized features and 225 MFG1 coefficients (57 vec4 uniform slots, 3 padding lanes). The CPU applies prior logit, offset and sigmoid. It does not consume raw frames or gather-domain features. RGBA32F renderability and a sufficiently large texture are prerequisites of this diagnostic, not new Android compatibility requirements.

From the repository root, in an existing Linux environment with Python/numpy, Mesa EGL/OpenGL ES, javac and java:

```sh
dir=tools/research/mfg1-residual
javac -Xlint:all -Werror -d "$dir/classes" app/java/dev/lsiwo/motionfg/{EngineInferenceWorker,EngineNeuralFusionReference,EngineModelCatalog,EngineInferenceGate}.java "$dir/Mfg1ResidualFixture.java"
python -u "$dir/probe.py"
```

The executed Java dependencies were pinned to e6b2ef42a180e64a52a130985bfb5d24f4a1dce0. The synthetic fixture is regenerated independently for each case; the Java fixture uses the original model loader and FP32/FP64 reference. The script overwrites its own fixture.bin, reference.bin and report.json in this directory; do not commit generated artifacts. No trained checkpoint, frame quality, actual Android delegate or performance is evaluated.

## PBO/fence readback reference

After compiling the same Java fixture, run `python -u "$dir/probe_pbo.py"`. The test reuses the existing trusted local probe setup (before its original fixture loop), then executes independent variable-length batches. Two PBO slots, 4096 rows maximum, zero-timeout fence polls; cancellation suppresses publication, not transfer lifetime. The diagnostic caller owns the dedicated current GL context, bound complete RGBA32F framebuffer, pixel pack state, texture/viewport setup and context discard on uncertain errors. The ring does not enforce thread ownership, implement Android GL context recovery, or promise bounded driver call latency. Its full-pool refusal applies to readback submission; a future caller must reserve capacity before drawing. The two-slot size is a research choice, not a production queue policy. Generated fixture.bin, reference.bin and pbo-report.json are not committed.

## Dedicated research provider

Run `python -u "$dir/probe_provider.py"` after compiling the Java fixture. The Python provider owns its two-slot ring exclusively, validates caller-supplied research pin and feature contract, snapshots inputs, preflights capacity before dispatch, tracks frame identity and age/deadline, and applies the FP64 logistic tail to valid readbacks. Multiple independently identified batches of the same frame may coexist. The caller must provide trusted research inputs, a monotonic clock, a current dedicated context and dispatch implementation, and revalidate freshness at actual consumption. The test uses simulated time; the report field stale_generation_cancelled refers to a sequence advance in the same generation. This is not the Android worker's BatchProvider interface implementation, a hardware delegate, an admission-quality model or a guarantee of driver latency. Context discard is required after uncertain backend faults. No real Android integration.

## Java worker bridge

`Mfg1GlesBatchBridge.java` implements the actual research-only Java BatchProvider boundary, but delegates GPU execution to an injected Transport. It packs normalized rows and padded MFG1 coefficients, preserves the CPU FP64 tail, bounds readback size and residual range, checks marker lanes and cooperatively checks cancellation. Transport must own its context, fence and PBO lifetimes and return only after safe retirement or context abandonment. It is not a concrete Android GLES implementation.

From the repository root:
```sh
dir=tools/research/mfg1-residual
javac -Xlint:all -Werror -d "$dir/classes" app/java/dev/lsiwo/motionfg/{EngineInferenceWorker,EngineNeuralFusionReference,EngineModelCatalog,EngineInferenceGate}.java "$dir/Mfg1GlesBatchBridge.java" "$dir/Mfg1GlesBatchBridgeTest.java"
java -cp "$dir/classes" dev.lsiwo.motionfg.Mfg1GlesBatchBridgeTest
```
This host check uses a simulated CPU transport, synthetic models, and a synthetic clock. No Android GL calls or physical-device evidence.

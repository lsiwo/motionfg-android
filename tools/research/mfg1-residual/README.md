# MFG1 residual shader parity probe

Research only; not linked into Android. The shader computes the 16-neuron residual from 12 normalized features and 225 MFG1 coefficients (57 vec4 uniform slots, 3 padding lanes). The CPU applies prior logit, offset and sigmoid. It does not consume raw frames or gather-domain features. RGBA32F renderability and a sufficiently large texture are prerequisites of this diagnostic, not new Android compatibility requirements.

From the repository root, in an existing Linux environment with Python/numpy, Mesa EGL/OpenGL ES, javac and java:

```sh
dir=tools/research/mfg1-residual
javac -Xlint:all -Werror -d "$dir/classes" app/java/dev/lsiwo/motionfg/{EngineInferenceWorker,EngineNeuralFusionReference,EngineModelCatalog,EngineInferenceGate}.java "$dir/Mfg1ResidualFixture.java"
python -u "$dir/probe.py"
```

The executed Java dependencies were pinned to e6b2ef42a180e64a52a130985bfb5d24f4a1dce0. The synthetic fixture is regenerated independently for each case; the Java fixture uses the original model loader and FP32/FP64 reference. The script overwrites its own fixture.bin, reference.bin and report.json in this directory; do not commit generated artifacts. No trained checkpoint, frame quality, actual Android delegate or performance is evaluated.

# MotionFG selective Rust CPU reference

User decision: use Rust selectively where useful, preserve existing architecture. Dense integer SAD matching and reciprocal evidence are computation-heavy components reused during coverage training. Port only this algorithm into a standard-library-only Rust crate, no unsafe code or third-party dependencies. Existing Python is the correctness oracle; Java/Kotlin capture/UI, GLSL/GLES and Android APK untouched. No native runtime, JNI, NDK/ABI or Vulkan integration claimed.

The crate exports bounded frame-pair matching (max 4096 pixels, integer radius four). Fixed source support, deterministic integer SAD/tie tuple, original variance/confidence and reciprocal reliability semantics. CLI consumes big-endian width/height and two GRAY8 frames, emits forward and backward dx/dy/confidence/reliability; rejects invalid/truncated/trailing data. Rust unit tests and Python comparisons on both Linux/Windows, require identical vector signs/coordinates, <=2e-12 scalar evidence discrepancy and exact downstream coverage bytes for three modes/three phases. Host timing includes process startup and is diagnostic only; no speedup claimed before measurement. No Android compiler or native binary packaged.

Linux research job additionally reproduces legacy Python coverage training and uses the Rust field producer in transfer-consistent sRGB coverage training and evaluation. Compare baseline/context/legacy/retrained on identical recoded data, 180 outputs, separate seeds for training, validation and evaluation. Original checkpoint schema preserved (distinct hash and transfer provenance); no production model admission. Initial linear 8-bit quantization remains. No ground truth at inference. The use of Rust in the experimental pipeline is real; migration of Android rendering is not justified by this host experiment alone. Full CI pending. Main and release unchanged.

Commands: cargo test --manifest-path native/motion-reference/Cargo.toml --locked --offline; cargo build --manifest-path native/motion-reference/Cargo.toml --release --locked --offline; python tools/motionfg_rust_motion.py --binary native/motion-reference/target/release/motionfg-motion-reference.

## First verification and correction

OBSERVED: [47725985986](https://github.com/lsiwo/motionfg-android/actions/runs/47725985986) Linux cargo test failed E0689 (ambiguous numeric type in translated_texture fixture). Windows logged the same failure but proceeded to release build and parity because the multi-command native exit status was masked. Windows parity itself reported 12 pairs, 5686 directional vectors, 25587 identical downstream code pixels, maximum evidence discrepancy 1.6653345369377348e-16; host Python 1.7644345 s vs Rust CLI .1048175 s including process start. This is diagnostic only, not Android speedup or a successful full Rust test run.

Correction: explicitly type fixture dimensions as usize; separate test and release build steps, use Bash fail-fast on both hosts. Add maximum-size reciprocal/swap test and two maximum-size directed parity cases, malformed zero/oversized requests. New full CI pending. No production renderer changes.

## Optional JNI host bridge

See [RUST_JNI_REFERENCE.md](RUST_JNI_REFERENCE.md). The safe core remains unchanged; optional isolated C ABI and JNI adapter exercise Java-to-Rust calls only in a host research job. No Android ABI package or render integration yet.

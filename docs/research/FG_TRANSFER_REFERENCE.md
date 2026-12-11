# MotionFG transfer-consistent FG reference v1

The historical benchmark declares linear_synthetic GRAY8; the edge reconstructor interprets input as sRGB. OBSERVED: factorial ablation reproduced a +4.215 code MAE average effect of linear-light warp. CONFIRMED: transfer contract mismatch exists in source. HYPOTHESIS: applying sRGB encoding after synthetic linear rendering may substantially change the apparent ranking. This is not a claim about real camera/game pixels or proprietary DLSS.

Generate unchanged historical v0.4 dataset, preserve all image hashes and manifest; independently recode every original/source/target image with the existing sRGB OETF into a new dataset with transfer_function sRGB, distinct generator version and source manifest SHA256. The original 8-bit linear quantization remains and is disclosed; no extra information is created. Motion and scene geometry unchanged. Compare exactly two candidates, 011 (encoded-domain warp) and 111 (linear-light warp), both retaining phase and confidence policy. Identical source/target hashes and flow diagnostics required within the recoded comparison. Do not compare raw code MAE between original and recoded datasets as identical units. Report code MAE/PSNR/SSIM/edge/temporal error plus decoded normalized linear MAE/RMSE/temporal derivative error and per-scene results. 90 frames, 60 transitions total. Reference values are decoded from recoded GRAY8, so no artificial quantization floor against unquantized truth. These are grayscale synthetic measurements, not HDR/RGB/device tests. A remaining regression may reflect sampling model or actual motion error; no automatic admission or threshold tuning.

Run `python3 tools/motionfg_fg_transfer.py --self-test --out out/motionfg-fg-transfer-v1`. Linux/Windows source suite includes self-test (LUT, deterministic recoding, hash checks, double encoding rejected, linear metric identity). Independent host research CI job avoids waiting for full model training before measurements. Full existing Android CI retained. No renderer, APK, model admission or stable branch change. Rollback by reverting isolated host test/CI commit. Results pending.

## Verified transfer-consistent results

OBSERVED: dedicated jobs in [47721966082](https://github.com/lsiwo/motionfg-android/actions/runs/47721966082) and [47721970958](https://github.com/lsiwo/motionfg-android/actions/runs/47721970958) succeeded. In the recoded sRGB benchmark, 011 vs 111: code MAE 17.78907335 -> 15.80358073, linear MAE .094257397 -> .084475747, temporal code MAE 20.97822808 -> 18.97333442, edge MAE 20.81831758 -> 19.24923776. SSIM .67926126 -> .67493094 and mean PSNR 22.33533933 -> 21.77651587 regress. Transfer mismatch confounded historical conclusion. Keep existing linear-light shader; no universal or actual-device quality claim. Full Android CI still active at preparation. Next [FG_FRACTIONAL_REFERENCE.md](FG_FRACTIONAL_REFERENCE.md) isolates fractional flow sampling while retaining correct color reconstruction.


## Runtime-flow-mode sRGB results — 2026-12-10

Exact CI run 48551389351, job 149169060119, completed the mode-matched CPU reference comparisons. The sRGB source/reference dataset and source manifest were identical between candidates and between flow modes (dataset SHA-256 59958fb1324cda139e24d368a6b05d7561f2ef76d40368745cc6030d47f38053; source manifest SHA-256 69330a670ba778165079b772a8375ab6acbfc6e43468b59a9248c943e1d70904). Each 011/111 pair contains 45 synthetic frames and 30 transitions.

### Native — correlation with parabolic subpixel refinement

Artifact MotionFG-FG-transfer-native-v1 (16408481419), 011 → 111:

- Code MAE: 17.630519 → 15.556727 (Δ −2.073792; −11.76%).
- Linear-light MAE: 0.0934406 → 0.0835625 (Δ −0.0098781; −10.57%).
- Edge MAE: 20.655004 → 18.927450 (Δ −1.727554; −8.36%).
- Temporal-delta MAE: 20.906434 → 18.729476 (Δ −2.176959; −10.41%).
- PSNR: 18.240629 → 18.502540 dB; SSIM: 0.680961 → 0.677070.

Per-scene MAE regressed in 2/15 scenes (flash +0.000705; integer translation +0.006727); linear MAE and temporal-delta MAE also regressed in those two scenes. SSIM regressed in 9/15 scenes. This is a clear aggregate error reduction but not a uniform structural-similarity win.

### Performance — SAD reference with subpixel refinement

Artifact MotionFG-FG-transfer-performance-v1 (16408421575), 011 → 111:

- Code MAE: 33.478816 → 33.351364 (Δ −0.127452; −0.38%).
- Linear-light MAE: 0.1762748 → 0.1755406 (Δ −0.0007342; −0.42%).
- Edge MAE: 44.283725 → 44.186976 (Δ −0.096749; −0.22%).
- Temporal-delta MAE: 37.5237847 → 37.3630100 (Δ −0.1607747; −0.43%).
- RMSE: 44.449597 → 44.500456; PSNR: 19.537080 → 18.717710 dB; SSIM: 0.381155 → 0.380115.

Per-scene MAE regressed in 3/15 scenes (duplicate, static, integer translation); linear MAE did not regress in any scene, but temporal-delta MAE regressed in those three. RMSE regressed overall and PSNR/SSIM also decreased. The aggregate benefit is very small and comes with a mixed metric trade-off.

### Decision

The transfer-consistent evidence supports the existing linear-light warp more strongly for Native than for Performance. It does not justify a new universal quality claim or an additional production change: the production reconstruction shader already performs sRGB decode before interpolation and re-encodes after reconstruction. Keep current production behavior; do not promote a profile-specific change from these synthetic grayscale CPU comparisons. Physical RGB/HDR and Adreno measurements remain open.

### Other isolated sRGB reference checks in the same CI job

- Fractional sampled flow: baseline reproduced; MAE delta −0.2468533, linear MAE delta −0.0009133.
- Inverse source warp: baseline reproduced; MAE delta +0.0032661, linear MAE delta +0.0000019 (effectively neutral/slight regression).
- Directional cycle gating: baseline reproduced; MAE delta −0.0021521, linear MAE delta −0.0000120 (effectively neutral).
- Local trajectories: baseline reproduced; MAE delta −0.0491573, linear MAE delta −0.0002745 (small aggregate improvement).

These are isolated synthetic CPU-reference comparisons, not live GLES, physical-device, or production-promotion evidence. Retain the analytic fallback and do not spend additional cycles on equivalent micro-ablations before functional completeness.

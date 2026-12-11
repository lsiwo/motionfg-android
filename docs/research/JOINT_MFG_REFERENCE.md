# MotionFG joint MFG trajectory reference v1

Independent offline extension of FG coverage repair. Quality-first, grayscale SDR, not a production scheduler or NVIDIA MFG architecture. Requires the independently trained coverage repair checkpoint from the same workflow; no external model or weights.

## Sequence contract

2x/3x/4x produce 1/2/3 intermediate images between original endpoints. Derive integer timestamps directly from actual source interval (floor division; strict monotonicity and <=1 ns phase-step difference). Reuse one estimated endpoint flow pair. Exact source images at both anchors; no recursively generated input. Reset or unsupported interval yields only real endpoints, duplicate returns exact input at every requested phase. Explicit cut metadata, not automatic detection. No actual display timing or FPS claim.

## Joint candidate

Use independent repair proposals and estimated endpoint trajectories in both directions. Nearest grid mapping at each phase, require positive provisional reliability >=.005, repairable coverage and nontrivial correction at both samples. Reject pairwise votes on opposite correction directions, differing guide or context by >.12 in linear light. Weight proposals by reciprocal motion reliability and phase distance. Blend each eligible strength 50% toward other-phase weighted mean; no recursive vote updates. Clamp to [0,1], change only repairable pixels, retain exact baseline where no compatible votes. A single intermediate cannot gain cross-phase evidence. No true HR/visibility/motion target used during inference. Thresholds are uncalibrated; nearest mapping, inaccurate flow and false guide matches can spread artifacts. A low-support area may have no track at all. No claim to restore invisible surfaces.

## Evaluation and validation

9 fresh test seeds of the existing procedural renderer, two source intervals (16,666,667 and 25,000,003 ns), three factors and three modes (analytic baseline, independently learned repair, joint learned repair), 162 sequences and 324 intermediate outputs. Compare only like factor/interval when assessing cadence. Measure intermediate MAE/edge MAE, time-weighted integral of absolute first derivative error over normalized source interval (total variation of pixel error, including real anchors), normalized second derivative MAE, votes and changed alpha counts. Neither metric is physical display stutter; acceleration scales with phase spacing. Artifacts include all frames, reference and SHA256, timestamp list and model hash. No ground-truth metadata enters generation. Tests cover exact timestamp schedules, synthetic trajectory vote, sign gate, immutable inputs, no-vote single phase, reset/gap/duplicate and temporal metric. Existing checkpoint and image validations reused. CI pending; no claim of improved quality or runtime integration.

Run after training repair: `python3 tools/motionfg_joint_mfg.py --self-test --model out/motionfg-fg-repair-v1/model.json --out out/motionfg-joint-mfg-v1`. Linux/Windows self-tests; Linux artifact comparison. Main/release unchanged.

# Estimated registration v1 — quality-first temporal SR

OBSERVED: known-registration reference passed push CI 47703565078; its deliberately wrong-registration control was worse than single-frame SR. PR Linux failure 47703570268 was a dependency download HTTP 429, not a measured algorithm failure. New code targets registration error before further quality work.

INFERRED independent method: predict a continuous-looking current LR image using bicubic reconstruction, integrate the predicted HR box footprints at integer HR-grid offsets in [-(scale-1), +(scale-1)]. Compare LR samples on fixed interior support for all offsets, using a bounded-influence absolute residual. Use the same search in reverse. Reject low texture, near ties, high residual, non-inverse estimates and zero displacement. Thresholds (STD 4, robust cost 18, absolute margin .30, relative margin .08) are provisional; do not optimize them against the benchmark after observing results. No HR target, ground-truth displacement or true occlusion mask passed into estimate/solve_unregistered. Only epoch, timestamps and LR pixels supplied. Prior known-registration solver is unchanged.

This is global translation under a box acquisition assumption, not dense flow, known camera jitter recovery, or a full DLSS SR equivalent. Phase aliasing, repeated texture, unknown PSF, moving layers and exposure may defeat this registration. Rejection deliberately sacrifices coverage rather than promote uncertain history. Frame-level gates and Huber reconstruction do not establish local visibility. Output can still regress; report accepted-offset accuracy, EPE and coverage separately. No Android GPU integration or real-world claim.

Benchmark: six analytic scenes, one variant, 2/3/4x, clean history, local corruption and epoch reset, spatial/oracle/estimated controls, 162 results. Mixed signed offsets with known box acquisition; evaluation-only offsets are compared to estimated offsets, never passed to candidate. Source pixels and outputs exported to CI. Tests cover signed subpixel translation on affine gradient, inverse consistency, aperture ambiguity, identical/flat-cut rejection and epoch/stale fallback. CI pending. Physical tests later; main unchanged.

Run `python3 tools/motionfg_estimated_registration.py --self-test --out out/motionfg-estimated-registration-v1`. Quality-first next: evaluate registration results, add local validity and motion boundaries, then native AA and RGB reconstruction.


## Observed v1 results (5513f60622e3810d676ed7821f352f1ffce287ef)

Push 47705080185 Linux/Windows passed. Clean-history MAE (spatial / estimated / known) was 17.8262 / 12.0234 / 6.5252 at 2x; 22.4998 / 22.9268 / 9.3972 at 3x; 26.7431 / 27.2623 / 12.2192 at 4x. Correct accepted registrations were 10/10, 11/17 and 21/29 respectively; attempted counts 18,48,90. Regressions at 3x and 4x, and under local corruption, prohibit promotion. Epoch-reset control identical to spatial. These are synthetic data only.

## v2 ablation: local observation feasibility

A necessary condition from the assumed rounded-box imaging model is now applied independently to each shifted historical footprint. Let n=scale^2 and k be the number of pixels intersecting one current LR block, v its rounded observed mean. The sum of those k unknown HR values lies in [max(0,n(v-0.5)-255(n-k)),min(255k,n(v+0.5))]. Sum over intersected blocks and divide by n, expand for historical rounding by ±0.5, clamp to [0,255]. Reject only historical samples outside that interval. No HR target or true mask supplied. This is a conservative necessary test, not a sufficient visibility/motion test; many wrong observations remain feasible, and a mismatched imaging model or photometric change can reject genuine data. No claim of dense local flow.

Existing v1 registration and temporal reconstruction remain default, with opt-in local_guard in the host candidate. The same scene set now exports 270 results (adds guarded oracle and guarded estimated modes), counts tested/rejected/accepted local observations, checks that clean exact-registration data is untouched and reset is byte-identical. Randomized exact box observations and an injected corrupted flat-field sample provide independent self-tests. Thresholds not fitted to observed data. No production changes. CI pending. Physical verification deferred to final phase.

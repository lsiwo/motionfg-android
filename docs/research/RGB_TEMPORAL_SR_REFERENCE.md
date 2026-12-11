# MotionFG RGB temporal SR v1

Quality-first independent reference. Not DLSS, not an actual Android backend. Known registration and linear-light box acquisition assumptions; the public Streamline contract is a functional reference only.

## Algorithm

Use existing transfer functions (SDR sRGB/Rec.709, 8-bit; HDR PQ/Rec.2020, 10-bit) and reuse grayscale Lanczos/constrained box projection in each linear channel. No conversion between SDR and HDR gamuts. Solve a joint RGB inverse problem for registered history with 48 coverage-normalized iterative back-projections, current anchor quadratic weight 2, prior 0.025, and shared vector Huber influence for historical RGB residuals. Provisional deltas 0.08 SDR and 0.012 normalized PQ, not fitted to measured quality. A single shared weight reduces inconsistent channel treatment but does not guarantee perceptual hue preservation.

Guarded candidate uses a necessary quantizer-aware local condition: decode the edges of each LR code bin into possible linear mean bounds, sum minimum/maximum feasible partial block intensities over the shifted footprint, and intersect with the history code bin. Reject all three color components together if any interval cannot intersect. No true HR values, visibility mask or scene labels supplied to solve. Correct box observations must remain feasible including quantization; wrong registration/PSF/exposure may still invalidate correct or admit incorrect history. No dense flow, known camera jitter recovery, or complete occlusion solution. Reset by epoch/time; bounded input geometry and history. No automatic scene-cut detection beyond metadata.

## Tests

2 transfers x 3 scales (2/3/4x) x 4 synthetic scenes x 3 conditions (registered, locally corrupted, epoch reset) x 3 methods (spatial, temporal, guarded) = 216 comparisons. LR acquisition integrates independent HR RGB values then encodes/rounds to the specified transfer. Exports PPM code values and JSON linear RGB/luma MAE, RMSE, signal error and PQ luma nits error. PPM is not a color-managed HDR screenshot. Registered guarded output must equal unguarded, no false rejection on matching synthetic model; reset must equal spatial exactly; continuous objective must descend. Random colors and signed shifts test quantizer intervals independently. Corrupted chromatic sample, age, constant and reset checks. No quality gain claimed before results. No real footage or GPU measurements. Prior RGB AA dedicated comparison/upload and Windows tests succeeded; full previous CI still running at preparation. Main/release unchanged.

Run `python3 tools/motionfg_rgb_temporal_sr.py --self-test --out out/motionfg-rgb-temporal-sr-v1`. Standard library, Linux/Windows self-tests and artifact export. Next: review results and build an independent licensed neural reconstruction candidate rather than treating analytical references as neural models.

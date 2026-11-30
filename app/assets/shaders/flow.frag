#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D before;
uniform sampler2D after;
uniform highp sampler2D prior;
uniform vec2 span;
uniform int refine;
uniform int quality;
uniform int compactFlow;
uniform sampler2D scene;
out vec4 color;

const float zero = 128.0 / 255.0;
const float slope = 127.0 / 255.0;
const float FLOW_COMPACTION = 1.5;

// RGBA8 fallback: reserve more code points for small and medium motion, where
// sub-pixel accuracy matters most. The inverse is exact before 8-bit quantizing.
vec4 encodeFlow(vec4 motion) {
    if (compactFlow == 0) return motion;
    vec4 magnitude = clamp(abs(motion), 0.0, 1.0);
    return sign(motion) * (magnitude * (1.0 + FLOW_COMPACTION)
            / (1.0 + FLOW_COMPACTION * magnitude));
}

vec4 decodeFlow(vec4 encoded) {
    if (compactFlow == 0) return encoded;
    vec4 magnitude = clamp(abs(encoded), 0.0, 1.0);
    vec4 denominator = max(vec4(1.0e-6),
            vec4(1.0 + FLOW_COMPACTION) - FLOW_COMPACTION * magnitude);
    return sign(encoded) * (magnitude / denominator);
}

struct Neighborhood {
    float center;
    vec4 edges;
    vec4 corners;
};
Neighborhood around(sampler2D image, vec2 p, vec2 dx, vec2 dy) {
    return Neighborhood(texture(image, p).r,
        vec4(texture(image, p - dx).r, texture(image, p + dx).r,
             texture(image, p - dy).r, texture(image, p + dy).r),
        quality == 0 && refine != 0 ? vec4(0.0) :
        vec4(texture(image, p - dx - dy).r, texture(image, p + dx - dy).r,
             texture(image, p - dx + dy).r, texture(image, p + dx + dy).r));
}

float patchMean(Neighborhood n) {
    // FAST refinement deliberately skips diagonal taps. Keep its normalization
    // consistent with the five samples that were actually fetched.
    if (quality == 0 && refine != 0)
        return (n.center + dot(n.edges, vec4(1.0))) * 0.2;
    return (n.center + dot(n.edges, vec4(1.0)) + dot(n.corners, vec4(1.0))) / 9.0;
}

float patchContrast(Neighborhood n) {
    vec4 edge = abs(n.edges - vec4(n.center));
    float contrast = max(max(edge.x, edge.y), max(edge.z, edge.w));
    if (!(quality == 0 && refine != 0)) {
        vec4 corner = abs(n.corners - vec4(n.center));
        contrast = max(contrast, max(max(corner.x, corner.y), max(corner.z, corner.w)));
    }
    return contrast;
}

float outsidePenalty(vec2 p) {
    return (any(lessThan(p, vec2(0.0))) || any(greaterThan(p, vec2(1.0)))) ? 0.25 : 0.0;
}

Neighborhood centerReferenceAroundMean(Neighborhood original, float meanA) {
    // The reference-side centered samples are common to all four subpixel
    // flanks. Materialize them once while preserving the original subtraction
    // order used by the structural error expression.
    if (quality == 0 && refine != 0) {
        // FAST has no fetched diagonal samples and its scoring branch reduces
        // their four equal residuals to a scalar. The centered corner vector
        // is therefore dead in this mode; do not spend four subtractions on it.
        return Neighborhood(original.center - meanA,
                            original.edges - vec4(meanA), vec4(0.0));
    }
    return Neighborhood(original.center - meanA,
                        original.edges - vec4(meanA),
                        original.corners - vec4(meanA));
}

float errorFromNeighborhoodWithCenteredOriginalAndRaw(Neighborhood original,
                                                        Neighborhood centeredOriginal,
                                                        Neighborhood comparison,
                                                        float meanA, float contrastA,
                                                        float raw) {
    // Compare local structure around each patch mean as well as absolute luma.
    // This makes matching less sensitive to exposure shifts, flashes and
    // animated brightness while retaining absolute matching on flat regions.
    // A reference contrast at/above the upper smoothstep edge fully saturates
    // the structure weight. Use the exact constant directly: smoothstep(x) is
    // exactly 1 for x >= 0.075, so evaluating it again cannot change the score.
    // Lower-contrast references still need the comparison contrast to decide
    // whether structural work is enabled and, when enabled, its exact weight.
    float structureWeight;
    if (contrastA >= 0.075) {
        structureWeight = 0.72;
    } else {
        float detail = max(contrastA, patchContrast(comparison));
        // At or below the lower smoothstep edge, the structure weight is exactly
        // zero. Return the raw term before computing comparison mean/structure.
        if (detail <= 0.012) return raw;
        structureWeight = 0.72 * smoothstep(0.012, 0.075, detail);
    }

    float meanB = patchMean(comparison);
    float structural = 0.20 * abs(centeredOriginal.center - (comparison.center - meanB))
                     + dot(abs(centeredOriginal.edges - (comparison.edges - vec4(meanB))),
                           vec4(0.11));
    if (quality == 0 && refine != 0) {
        // FAST refinement intentionally supplies zero for all four diagonal
        // taps. After mean-centering, each preserved diagonal residual is the
        // same value (meanB - meanA), so replace four identical vector lanes
        // with one scalar product and two exact pairwise additions.
        float repeatedCornerTerm = 0.09 * abs(meanB - meanA);
        float repeatedCornerPair = repeatedCornerTerm + repeatedCornerTerm;
        structural += repeatedCornerPair + repeatedCornerPair;
    } else {
        structural += dot(abs(centeredOriginal.corners - (comparison.corners - vec4(meanB))),
                          vec4(0.09));
    }
    return mix(raw, structural, structureWeight);
}

float errorFromNeighborhoodWithCenteredOriginal(Neighborhood original,
                                                 Neighborhood centeredOriginal,
                                                 Neighborhood comparison,
                                                 float meanA, float contrastA) {
    float raw;
    if (quality == 0 && refine != 0) {
        // FAST supplies zero corner placeholders on both sides. Their raw
        // corner dot product is exactly +0, so omit that dead vector work.
        raw = 0.20 * abs(original.center - comparison.center)
            + dot(abs(original.edges - comparison.edges), vec4(0.11));
    } else {
        raw = 0.20 * abs(original.center - comparison.center)
            + dot(abs(original.edges - comparison.edges), vec4(0.11))
            + dot(abs(original.corners - comparison.corners), vec4(0.09));
    }

    return errorFromNeighborhoodWithCenteredOriginalAndRaw(
        original, centeredOriginal, comparison, meanA, contrastA, raw);
}

float errorFromNeighborhood(Neighborhood original, Neighborhood comparison) {
    float meanA = patchMean(original);
    Neighborhood centeredOriginal = centerReferenceAroundMean(original, meanA);
    return errorFromNeighborhoodWithCenteredOriginal(original, centeredOriginal, comparison,
                                                       meanA, patchContrast(original));
}

float errorAt(sampler2D image, vec2 p, vec2 dx, vec2 dy, Neighborhood original) {
    return errorFromNeighborhood(original, around(image, p, dx, dy)) + outsidePenalty(p);
}

// The four subpixel flank patches share the same centered source/reference
// samples and contrast descriptor. Their comparison coordinates are distinct,
// so their filtered texture samples remain independent.
float errorAtWithCenteredOriginal(sampler2D image, vec2 p, vec2 dx, vec2 dy,
                                  Neighborhood original, Neighborhood centeredOriginal,
                                  float meanA, float contrastA) {
    return errorFromNeighborhoodWithCenteredOriginal(original, centeredOriginal,
                                                       around(image, p, dx, dy), meanA, contrastA)
         + outsidePenalty(p);
}

// A conservative partial-error bound for candidate pruning. `structureWeight`
// is at most 0.72, while the structural error is non-negative, so the complete
// data error is >= 0.28 * raw. We use 0.27 to leave headroom for float rounding.
// The raw terms accumulated here are a subset of the final `raw` expression.
float errorAtBounded(sampler2D image, vec2 p, vec2 dx, vec2 dy,
                     Neighborhood original, Neighborhood centeredOriginal,
                     float meanA, float contrastA,
                     float bestScore, float motionPenalty) {
    float bounds = outsidePenalty(p);
    float remainingBudget = bestScore - motionPenalty - bounds;
    if (!(remainingBudget > 0.0)) return bestScore;

    Neighborhood comparison;
    comparison.center = texture(image, p).r;
    float rawPartial = 0.20 * abs(original.center - comparison.center);
    if (0.27 * rawPartial >= remainingBudget) return bestScore;

    comparison.edges = vec4(texture(image, p - dx).r, texture(image, p + dx).r,
                            texture(image, p - dy).r, texture(image, p + dy).r);
    rawPartial += dot(abs(original.edges - comparison.edges), vec4(0.11));
    if (0.27 * rawPartial >= remainingBudget) return bestScore;

    comparison.corners = quality == 0 && refine != 0 ? vec4(0.0) :
        vec4(texture(image, p - dx - dy).r, texture(image, p + dx - dy).r,
             texture(image, p - dx + dy).r, texture(image, p + dx + dy).r);
    // `rawPartial` already contains the exact center and edge contributions
    // used by the final raw score. Complete it with the FULL corner term only
    // when those taps exist, then reuse it instead of recomputing center/edges.
    if (!(quality == 0 && refine != 0)) {
        rawPartial += dot(abs(original.corners - comparison.corners), vec4(0.09));
        // The corner taps complete the raw lower-bound prefix. If even this
        // conservative bound cannot beat the current winner, skip comparison
        // statistics and structural scoring. The check is FULL-only and stays
        // inside the existing corner-sampling path; it adds a conditional exit
        // but does not add, remove or reorder any texture fetch.
        if (0.27 * rawPartial >= remainingBudget) return bestScore;
    }
    return errorFromNeighborhoodWithCenteredOriginalAndRaw(
        original, centeredOriginal, comparison, meanA, contrastA, rawPartial) + bounds;
}

void consider(sampler2D image, vec2 test, vec2 px, vec2 dx, vec2 dy,
              Neighborhood original, Neighborhood centeredOriginal,
              float meanA, float contrastA,
              inout vec2 best, inout float score, inout float bestDataError) {
    float penalty = 0.00045 * length(test / px);
    float dataError = errorAtBounded(image, uv + test, dx, dy, original,
                                     centeredOriginal, meanA, contrastA, score, penalty);
    float e = dataError + penalty;
    if (e < score) {
        best = test;
        score = e;
        // Retain the exact unpenalized error of the current winner. Subpixel
        // curvature needs this center value again; it is identical to errorAt()
        // for the winning candidate and avoids another full neighborhood fetch.
        bestDataError = dataError;
    }
}

vec2 decodePrior(ivec2 validXY, bool reverse) {
    // The caller supplies an in-bounds address (clamped on the border path).
    vec4 value = texelFetch(prior, validXY, 0);
    vec4 normalized = decodeFlow((value - vec4(zero)) / slope);
    vec2 v = reverse ? normalized.zw : normalized.xy;
    return v * span;
}

// Prior samples at different texels can still decode to the same motion vector
// (for example, a uniform-motion region). Such candidates have identical patch
// coordinates and identical motion penalties; the strict '<' winner rule means
// later duplicates can never replace the first occurrence.
bool rememberPriorVector(vec2 candidate, inout vec2 seen[10], inout int count) {
    for (int i = 0; i < 10; ++i) {
        if (i >= count) break;
        if (all(equal(candidate, seen[i]))) return false;
    }
    seen[count] = candidate;
    ++count;
    return true;
}

float subpixelOffset(float left, float center, float right) {
    // A flank below the center cannot produce the accepted convex fit.
    // Reject it before evaluating curvature; keep the original arithmetic
    // expression and operation order for all candidates that reach the fit.
    if (min(left, right) < center) return 0.0;
    float curvature = left + right - 2.0 * center;
    if (curvature < 0.002) return 0.0;
    return clamp(0.5 * (left - right) / curvature, -0.5, 0.5);
}

vec2 matchMotion(sampler2D a, sampler2D b, vec2 px, bool reverse) {
    vec2 dx = vec2(px.x * 2.0, 0.0);
    vec2 dy = vec2(0.0, px.y * 2.0);
    Neighborhood original = around(a, uv, dx, dy);
    // The source patch is invariant throughout this motion search. Build its
    // mean, contrast and centered samples once, then share that descriptor with
    // the baseline, every bounded candidate and the subpixel flanks.
    float originalMean = patchMean(original);
    Neighborhood centeredOriginal = centerReferenceAroundMean(original, originalMean);
    float originalContrast = patchContrast(original);
    vec2 best = vec2(0.0);
    float score = errorAtWithCenteredOriginal(b, uv, dx, dy, original,
                                               centeredOriginal, originalMean, originalContrast);
    // The baseline score is the exact unpenalized data error for zero motion.
    // Keep the winning candidate's data-only score alongside its penalized score.
    float bestDataError = score;
    if (score < 0.003) return best;
    if (refine == 0) {
        int radius = quality == 0 ? 3 : 4;
        for (int y = -radius; y <= radius; ++y)
            for (int x = -radius; x <= radius; ++x)
                if (x != 0 || y != 0)
                    consider(b, vec2(x, y) * px * 2.0, px, dx, dy, original,
                             centeredOriginal, originalMean, originalContrast,
                             best, score, bestDataError);
        // errorAt and the motion penalty are non-negative. An exact zero is a
        // global minimum and cannot be replaced by the strict '<' winner rule.
        if (score <= 0.0) return clamp(best / span, -1.0, 1.0);

        // The coarse pyramid is downsampled by roughly 8x. FAST's radius-3
        // search reaches about 48 source pixels; PRECISION's radius-4 search
        // reaches about 64. At low source FPS, objects travel farther between
        // captures, so both modes need the sparse outer ring when the winner
        // approaches the search boundary. The eight extra candidates are paid
        // only for boundary hits, not for every motion cell.
        float coarseDisplacement = max(abs(best.x / px.x), abs(best.y / px.y));
        float ringThreshold = quality == 0 ? 5.5 : 7.5;
        if (refine == 0 && coarseDisplacement >= ringThreshold) {
            vec2 edgeBase = best;
            // The sparse ring uses the same 2-pixel coarse lattice as the
            // regular search: each ring step is four coarse-grid cells.
            // Points that remain inside the already-scanned square (including
            // the zero-motion baseline) cannot add information, so skip them.
            vec2 edgeBaseGrid = edgeBase / (px * 2.0);
            for (int y = -1; y <= 1; ++y)
                for (int x = -1; x <= 1; ++x)
                    if (x != 0 || y != 0) {
                        vec2 candidateGrid = edgeBaseGrid + vec2(x, y) * 4.0;
                        // Grid coordinates are integral by construction. The
                        // 0.25 margin tolerates highp rounding without treating
                        // the next (outside) integer ring as previously tested.
                        if (max(abs(candidateGrid.x), abs(candidateGrid.y))
                                > float(radius) + 0.25)
                            consider(b, edgeBase + vec2(x, y) * px * 8.0,
                                     px, dx, dy, original, centeredOriginal,
                                     originalMean, originalContrast,
                                     best, score, bestDataError);
                    }
            if (score <= 0.0) return clamp(best / span, -1.0, 1.0);
            // Re-evaluate the winner after the sparse outer ring. The wider
            // rescue search below is useful only when motion is still close to
            // the coarse search boundary; running it for low-confidence static
            // patches spends eight extra patch comparisons without extending
            // meaningful motion coverage.
            coarseDisplacement = max(abs(best.x / px.x), abs(best.y / px.y));
        }
        if (quality == 0 && score > 0.018 && coarseDisplacement >= ringThreshold) {
            for (int y = -1; y <= 1; ++y)
                for (int x = -1; x <= 1; ++x)
                    if (x != 0 || y != 0)
                        consider(b, vec2(x, y) * px * 8.0, px, dx, dy, original,
                                 centeredOriginal, originalMean, originalContrast,
                                 best, score, bestDataError);
            if (score <= 0.0) return clamp(best / span, -1.0, 1.0);
        }
    } else {
        // Zero motion was scored before entering the prior tier. Seed the set
        // with it so a zero-valued prior vector cannot trigger a duplicate patch
        // evaluation. At most nine prior samples follow, hence ten slots suffice.
        vec2 seenPrior[10];
        seenPrior[0] = vec2(0.0);
        int seenPriorCount = 1;
        ivec2 size = textureSize(prior, 0);
        ivec2 center = ivec2(uv * vec2(size));
        bool priorWindowTouchesBorder = any(lessThanEqual(center, ivec2(0)))
                                     || any(greaterThanEqual(center, size - 1));
        if (priorWindowTouchesBorder) {
            // At a texture border, adjacent offsets can clamp to the same prior
            // texel. Keep the first row-major occurrence and skip later aliases.
            for (int y = -1; y <= 1; ++y) {
                bool duplicateY = (y == 0 && (center.y <= 0 || center.y >= size.y))
                               || (y == 1 && center.y >= size.y - 1);
                if (duplicateY) continue;
                for (int x = -1; x <= 1; ++x) {
                    bool duplicateX = (x == 0 && (center.x <= 0 || center.x >= size.x))
                                   || (x == 1 && center.x >= size.x - 1);
                    if (duplicateX) continue;
                    ivec2 priorCoord = clamp(center + ivec2(x, y), ivec2(0), size - 1);
                    vec2 priorMotion = decodePrior(priorCoord, reverse);
                    if (rememberPriorVector(priorMotion, seenPrior, seenPriorCount))
                        consider(b, priorMotion, px, dx, dy, original, centeredOriginal,
                                 originalMean, originalContrast, best, score, bestDataError);
                }
            }
        } else {
            // Interior addresses cannot alias after clamping, so keep the direct
            // 3x3 address traversal. Decoded-vector de-duplication below still
            // removes equal motions stored at different interior texels.
            for (int y = -1; y <= 1; ++y)
                for (int x = -1; x <= 1; ++x) {
                    vec2 priorMotion = decodePrior(center + ivec2(x, y), reverse);
                    if (rememberPriorVector(priorMotion, seenPrior, seenPriorCount))
                        consider(b, priorMotion, px, dx, dy, original, centeredOriginal,
                                 originalMean, originalContrast, best, score, bestDataError);
                }
        }
        if (score <= 0.0) return clamp(best / span, -1.0, 1.0);
        vec2 base = best;
        int radius = quality == 0 ? 1 : 2;
        // The prior-stage winner at `base` is already included in `score`.
        // Its exact center coordinate cannot improve a score that only moves
        // downward under the strict `<` rule, even if an earlier neighbor wins.
        // Skip that one redundant patch evaluation and preserve every neighbor.
        for (int y = -radius; y <= radius; ++y)
            for (int x = -radius; x <= radius; ++x)
                if (x != 0 || y != 0)
                    consider(b, base + vec2(x, y) * px, px, dx, dy,
                             original, centeredOriginal, originalMean, originalContrast,
                         best, score, bestDataError);
        if (score <= 0.0) return clamp(best / span, -1.0, 1.0);
    }
    vec2 base = best;
    float stepSize = refine == 0 ? 1.0 : 0.5;
    // The center candidate is already represented by `score`: it is either the
    // zero-motion baseline or the best candidate accepted by an earlier search
    // step. Re-evaluating it performs a complete patch fetch with no possibility
    // of improving the strict `< score` winner.
    for (int y = -1; y <= 1; ++y)
        for (int x = -1; x <= 1; ++x)
            if (x != 0 || y != 0)
                consider(b, base + vec2(x, y) * px * stepSize, px, dx, dy,
                         original, centeredOriginal, originalMean, originalContrast,
                         best, score, bestDataError);
    if (score <= 0.0) return clamp(best / span, -1.0, 1.0);
    float detail = abs(original.edges.x - original.edges.y) + abs(original.edges.z - original.edges.w);
    if (refine != 0 && score < 0.095 && detail > 0.024) {
        vec2 at = uv + best;
        vec2 halfX = vec2(px.x * 0.5, 0.0), halfY = vec2(0.0, px.y * 0.5);
        // bestDataError is the exact error at `at` before motion penalty.
        // Reuse it instead of fetching the same 3x3 comparison neighborhood again.
        float center = bestDataError;
        // All four flank evaluations reuse the same source descriptor that was
        // prepared before the search. Their comparison coordinates remain
        // distinct and retain independent filtered texture samples.
        float leftX = errorAtWithCenteredOriginal(b, at - halfX, dx, dy, original,
                                                  centeredOriginal, originalMean, originalContrast);
        float rightX = errorAtWithCenteredOriginal(b, at + halfX, dx, dy, original,
                                                   centeredOriginal, originalMean, originalContrast);
        float leftY = errorAtWithCenteredOriginal(b, at - halfY, dx, dy, original,
                                                  centeredOriginal, originalMean, originalContrast);
        float rightY = errorAtWithCenteredOriginal(b, at + halfY, dx, dy, original,
                                                   centeredOriginal, originalMean, originalContrast);
        vec2 shift = vec2(subpixelOffset(leftX, center, rightX),
                          subpixelOffset(leftY, center, rightY));
        consider(b, best + shift * px * 0.5, px, dx, dy, original,
                 centeredOriginal, originalMean, originalContrast,
                 best, score, bestDataError);
    }
    return clamp(best / span, -1.0, 1.0);
}

void main() {
    if (refine != 0 && texture(scene, uv).r > 0.5) { color = vec4(zero); return; }
    vec2 px = 1.0 / vec2(textureSize(before, 0));
    vec4 motion = vec4(matchMotion(before, after, px, false),
                       matchMotion(after, before, px, true));
    color = vec4(zero) + slope * encodeFlow(motion);
}

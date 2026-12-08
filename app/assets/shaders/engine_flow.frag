#version 300 es
precision highp float;
precision highp int;

uniform sampler2D previousLuma;
uniform sampler2D currentLuma;
uniform sampler2D coarseFlow;
uniform int hasPrior;
uniform int flowEncoding;
uniform int tileSize;
uniform int searchRadius;
uniform int patchRadius;
// 0 = established SAD, 1 = experimental normalized correlation.
uniform int matchingMode;
uniform int levelScale;
uniform int maxBaseDisplacement;
uniform vec2 flowGridSize;

out vec4 flowConfidence;

// Bounded integer patch match for one motion tile.
// RG = previous-to-current displacement in pixels of this pyramid level;
// B = confidence; A = normalized matching cost (mode-dependent).
// The render target must use RGBA16F (or another signed-float format).
ivec2 clampPixel(ivec2 point, ivec2 size) {
    return clamp(point, ivec2(0), size - ivec2(1));
}

float patchSad(ivec2 center, ivec2 offset, ivec2 previousSize,
        ivec2 currentSize, int radius, float cutoff) {
    float error = 0.0;
    float samples = 0.0;
    float expectedSamples = float((radius * 2 + 1) * (radius * 2 + 1));
    for (int py = -2; py <= 2; ++py) {
        if (abs(py) > radius) continue;
        for (int px = -2; px <= 2; ++px) {
            if (abs(px) > radius) continue;
            ivec2 delta = ivec2(px, py);
            float a = texelFetch(previousLuma,
                    clampPixel(center + delta, previousSize), 0).r;
            float b = texelFetch(currentLuma,
                    clampPixel(center + offset + delta, currentSize), 0).r;
            error += abs(a - b);
            samples += 1.0;
            // SAD terms are non-negative. Once the partial sum exceeds the
            // current second-best complete-patch cost, this candidate cannot
            // enter the best-two set; skip its remaining texture fetches.
            if (cutoff < 1.0e5 && error > cutoff * expectedSamples) {
                return cutoff + 1.0e-5;
            }
        }
    }
    return error / max(samples, 1.0);
}

// Native research candidate: same bounded search grid and <=25 samples per
// candidate, but compare zero-mean normalized correlation instead of raw SAD.
// Invalid target footprints are rejected instead of manufacturing edge matches.
float patchCorrelation(ivec2 center, ivec2 offset, ivec2 previousSize,
        ivec2 currentSize, int radius) {
    ivec2 lo = max(ivec2(-radius), -center);
    ivec2 hi = min(ivec2(radius), previousSize - ivec2(1) - center);
    ivec2 target = center + offset;
    if (any(lessThan(target + lo, ivec2(0)))
            || any(greaterThanEqual(target + hi, currentSize))) return 1.0e6;
    float sumA = 0.0, sumB = 0.0, sumAA = 0.0, sumBB = 0.0, sumAB = 0.0;
    float samples = 0.0;
    for (int py = -2; py <= 2; ++py) {
        if (py < lo.y || py > hi.y) continue;
        for (int px = -2; px <= 2; ++px) {
            if (px < lo.x || px > hi.x) continue;
            ivec2 d = ivec2(px, py);
            float a = texelFetch(previousLuma, center + d, 0).r;
            float b = texelFetch(currentLuma, target + d, 0).r;
            sumA += a; sumB += b;
            sumAA += a * a; sumBB += b * b; sumAB += a * b;
            samples += 1.0;
        }
    }
    if (samples < 4.0) return 1.0e6;
    float va = max(0.0, samples * sumAA - sumA * sumA);
    float vb = max(0.0, samples * sumBB - sumB * sumB);
    // Four squared 8-bit luma units: reject near-flat patches.
    float varianceFloor = (4.0 / 65025.0) * samples * samples;
    if (va < varianceFloor || vb < varianceFloor) return 1.0e6;
    float covariance = samples * sumAB - sumA * sumB;
    float correlation = clamp(covariance * inversesqrt(va * vb), -1.0, 1.0);
    return 0.5 * (1.0 - correlation);
}

float matchingCost(ivec2 center, ivec2 offset, ivec2 previousSize,
        ivec2 currentSize, int radius, float cutoff) {
    if (matchingMode == 1) {
        // SAD's partial-sum cutoff is not valid for correlation.
        return patchCorrelation(center, offset, previousSize, currentSize, radius);
    }
    return patchSad(center, offset, previousSize, currentSize, radius, cutoff);
}

float patchVariance(ivec2 center, ivec2 size, int radius) {
    float sum = 0.0;
    float sumSquared = 0.0;
    float samples = 0.0;
    for (int py = -2; py <= 2; ++py) {
        if (abs(py) > radius) continue;
        for (int px = -2; px <= 2; ++px) {
            if (abs(px) > radius) continue;
            float value = texelFetch(previousLuma,
                    clampPixel(center + ivec2(px, py), size), 0).r;
            sum += value;
            sumSquared += value * value;
            samples += 1.0;
        }
    }
    float mean = sum / max(samples, 1.0);
    return max(0.0, sumSquared / max(samples, 1.0) - mean * mean);
}

float parabolicSubpixel(float minusCost, float centerCost, float plusCost) {
    float curvature = minusCost - 2.0 * centerCost + plusCost;
    if (curvature <= 1.0e-5) return 0.0;
    if (matchingMode == 1 && (minusCost >= 1.0e5 || plusCost >= 1.0e5
            || minusCost < centerCost || plusCost < centerCost)) return 0.0;
    return clamp(0.5 * (minusCost - plusCost) / curvature, -0.5, 0.5);
}

void main() {
    ivec2 previousSize = textureSize(previousLuma, 0);
    ivec2 currentSize = textureSize(currentLuma, 0);
    // A geometry change invalidates this pair; never manufacture motion by
    // clamping samples from differently sized source frames into one another.
    if (any(notEqual(previousSize, currentSize))) {
        vec2 neutralMotion = flowEncoding != 0 ? vec2(128.0 / 255.0) : vec2(0.0);
        flowConfidence = vec4(neutralMotion, 0.0, 1.0);
        return;
    }
    ivec2 tile = ivec2(gl_FragCoord.xy);
    int safeTileSize = clamp(tileSize, 1, 64);
    int safePatchRadius = clamp(patchRadius, 1, 2);
    int safeSearchRadius = clamp(searchRadius, 1, 8);
    int safeScale = max(levelScale, 1);
    int displacementLimit = clamp(
            (maxBaseDisplacement + safeScale - 1) / safeScale, 0, 64);

    ivec2 center = clampPixel(tile * safeTileSize
            + ivec2(safeTileSize / 2), previousSize);

    ivec2 predicted = ivec2(0);
    if (hasPrior != 0) {
        ivec2 coarseSize = textureSize(coarseFlow, 0);
        vec2 normalizedTile = (vec2(tile) + vec2(0.5))
                / max(flowGridSize, vec2(1.0));
        ivec2 coarseTile = clamp(ivec2(normalizedTile * vec2(coarseSize)),
                ivec2(0), coarseSize - ivec2(1));
        vec2 coarseVector = texelFetch(coarseFlow, coarseTile, 0).rg;
        if (flowEncoding != 0) {
            int safeBaseDisplacement = clamp(maxBaseDisplacement, 0, 64);
            int coarseScale = clamp(safeScale * 2, 1, 128);
            int coarseRange = max(1,
                    (safeBaseDisplacement + coarseScale - 1) / coarseScale);
            coarseVector = ((coarseVector * 255.0 - 128.0) / 127.0)
                    * float(coarseRange);
        }
        predicted = ivec2(round(coarseVector * 2.0));
    }
    predicted = clamp(predicted, ivec2(-displacementLimit),
            ivec2(displacementLimit));

    float bestCost = 1.0e6;
    float secondCost = 1.0e6;
    ivec2 bestOffset = predicted;
    bool found = false;

    // Intersect the bounded search window with the displacement limit once.
    // The row-major candidate order is identical to the former guarded loops.
    // At most 17x17 candidates; no approximation or reduction in search quality.
    ivec2 candidateLo = max(ivec2(-safeSearchRadius), ivec2(-displacementLimit) - predicted);
    ivec2 candidateHi = min(ivec2(safeSearchRadius), ivec2(displacementLimit) - predicted);
    for (int candidateY = candidateLo.y; candidateY <= candidateHi.y; ++candidateY) {
        for (int candidateX = candidateLo.x; candidateX <= candidateHi.x; ++candidateX) {
            ivec2 candidate = predicted + ivec2(candidateX, candidateY);
            float cost = matchingCost(center, candidate, previousSize,
                    currentSize, safePatchRadius, secondCost);
            if (cost < bestCost || (matchingMode == 1 && found && cost == bestCost
                    && dot(vec2(candidate), vec2(candidate)) < dot(vec2(bestOffset), vec2(bestOffset)))) {
                secondCost = bestCost;
                bestCost = cost;
                bestOffset = candidate;
                found = true;
            } else if (cost < secondCost) {
                secondCost = cost;
            }
        }
    }

    if (!found) {
        vec2 neutralMotion = flowEncoding != 0 ? vec2(128.0 / 255.0) : vec2(0.0);
        flowConfidence = vec4(neutralMotion, 0.0, 1.0);
        return;
    }

    float variance = patchVariance(center, previousSize, safePatchRadius);
    float textureConfidence = smoothstep(0.0002, 0.008, variance);
    float uniqueness = secondCost < 1.0e5
            ? clamp((secondCost - bestCost) / max(secondCost, 0.02), 0.0, 1.0)
            : 0.0;
    float photometricConfidence = matchingMode == 1
            ? clamp(1.0 - 2.0 * bestCost, 0.0, 1.0)
            : 1.0 - smoothstep(0.04, 0.22, bestCost);
    float confidence = clamp(textureConfidence * uniqueness
            * photometricConfidence, 0.0, 1.0);

    // Refine the integer match to a subpixel minimum only when the local match
    // is reliable and both neighboring candidates remain inside the bounded
    // search window and displacement range. Flat/ambiguous costs return zero.
    vec2 refinedOffset = vec2(bestOffset);
    if (confidence >= 0.15) {
        int localX = bestOffset.x - predicted.x;
        if (localX > -safeSearchRadius && localX < safeSearchRadius
                && bestOffset.x > -displacementLimit
                && bestOffset.x < displacementLimit) {
            float minusCostX = matchingCost(center, bestOffset - ivec2(1, 0),
                    previousSize, currentSize, safePatchRadius, 1.0e6);
            float plusCostX = matchingCost(center, bestOffset + ivec2(1, 0),
                    previousSize, currentSize, safePatchRadius, 1.0e6);
            refinedOffset.x += parabolicSubpixel(minusCostX, bestCost, plusCostX);
        }
        int localY = bestOffset.y - predicted.y;
        if (localY > -safeSearchRadius && localY < safeSearchRadius
                && bestOffset.y > -displacementLimit
                && bestOffset.y < displacementLimit) {
            float minusCostY = matchingCost(center, bestOffset - ivec2(0, 1),
                    previousSize, currentSize, safePatchRadius, 1.0e6);
            float plusCostY = matchingCost(center, bestOffset + ivec2(0, 1),
                    previousSize, currentSize, safePatchRadius, 1.0e6);
            refinedOffset.y += parabolicSubpixel(minusCostY, bestCost, plusCostY);
        }
    }

    vec2 outputMotion = refinedOffset;
    if (flowEncoding != 0) {
        float encodeRange = float(max(displacementLimit, 1));
        outputMotion = (outputMotion / encodeRange * 127.0 + 128.0) / 255.0;
    }
    flowConfidence = vec4(outputMotion, confidence, clamp(bestCost, 0.0, 1.0));
}

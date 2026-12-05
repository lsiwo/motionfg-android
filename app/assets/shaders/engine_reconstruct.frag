#version 300 es
precision highp float;
precision highp int;

uniform sampler2D frameA;
uniform sampler2D frameB;
uniform sampler2D forwardFlow;
uniform sampler2D backwardFlow;
uniform sampler2D consistencyA;
uniform sampler2D consistencyB;
uniform vec2 imageSize;
uniform int tileSize;
uniform int forwardEncoding;
uniform int backwardEncoding;
uniform float forwardRange;
uniform float backwardRange;
uniform float phase;
uniform int hdr;
uniform int hudProtection; // 0=off, 1=Performance four-neighbour, 2=Native eight-neighbour + translucent edge
out vec4 reconstructedFrame;
/* COLOR_FUNCTIONS */

// GlVideo stores captured SDR frames as display-referred sRGB and HDR frames
// as PQ-encoded Rec.2020. Compare and blend in their linear working spaces.
vec3 workingColor(vec3 color) {
    return hdr == 0 ? toLinearSrgb(color) : pqLinear(color);
}

float relativeColorDisagreement(vec3 a, vec3 b) {
    vec3 workingA = workingColor(a);
    vec3 workingB = workingColor(b);
    float lumaA = hdr == 0 ? luminance709(workingA) : luminance2020(workingA);
    float lumaB = hdr == 0 ? luminance709(workingB) : luminance2020(workingB);
    float chromaDifference = length((workingA - vec3(lumaA))
            - (workingB - vec3(lumaB)));
    float referenceLuma = max(max(lumaA, lumaB), 0.02);
    float difference = max(abs(lumaA - lumaB), 0.5 * chromaDifference);
    return clamp(difference / referenceLuma, 0.0, 1.0);
}

vec3 blendWorkingColor(vec3 a, vec3 b, float weightB) {
    if (hdr == 0) {
        return fromLinearSrgb(mix(workingColor(a), workingColor(b), weightB));
    }
    return pqEncode(mix(workingColor(a), workingColor(b), weightB));
}

vec2 decodeMotion(vec2 value, int encoding, float rangeValue) {
    if (encoding == 0) return value;
    return ((value * 255.0 - 128.0) / 127.0) * max(rangeValue, 1.0);
}

vec3 sampleGrid(sampler2D source, vec2 pixel) {
    ivec2 bounds = textureSize(source, 0);
    float safeTile = float(clamp(tileSize, 8, 64));
    vec2 grid = clamp((pixel - vec2(0.5 * safeTile)) / safeTile,
            vec2(0.0), vec2(bounds - ivec2(1)));
    ivec2 p0 = ivec2(floor(grid));
    ivec2 p1 = min(p0 + ivec2(1), bounds - ivec2(1));
    vec2 f = grid - vec2(p0);
    vec3 top = mix(texelFetch(source, ivec2(p0.x, p0.y), 0).rgb,
            texelFetch(source, ivec2(p1.x, p0.y), 0).rgb, f.x);
    vec3 bottom = mix(texelFetch(source, ivec2(p0.x, p1.y), 0).rgb,
            texelFetch(source, ivec2(p1.x, p1.y), 0).rgb, f.x);
    return mix(top, bottom, f.y);
}

vec4 decodeFlowSample(vec4 value, int encoding, float rangeValue) {
    value.rg = decodeMotion(value.rg, encoding, rangeValue);
    return value;
}

float flowEdgeWeight(vec2 candidate, vec2 guide) {
    // Preserve a sharp motion boundary instead of averaging two objects'
    // vectors into an intermediate vector that belongs to neither object.
    vec2 delta = candidate - guide;
    float scale = 1.5 + 0.08 * length(guide);
    return 1.0 / (1.0 + 2.0 * dot(delta, delta) / (scale * scale));
}

float flowSampleWeight(vec4 value, float spatialWeight, vec2 guide) {
    float confidenceWeight = mix(0.05, 1.0, clamp(value.b, 0.0, 1.0));
    return spatialWeight * confidenceWeight * flowEdgeWeight(value.rg, guide);
}

vec4 sampleFlow(sampler2D source, vec2 pixel, int encoding, float rangeValue) {
    ivec2 bounds = textureSize(source, 0);
    float safeTile = float(clamp(tileSize, 8, 64));
    vec2 grid = clamp((pixel - vec2(0.5 * safeTile)) / safeTile,
            vec2(0.0), vec2(bounds - ivec2(1)));
    ivec2 p0 = ivec2(floor(grid));
    ivec2 p1 = min(p0 + ivec2(1), bounds - ivec2(1));
    vec2 f = grid - vec2(p0);

    // Keep four bilinear taps, but make interpolation confidence- and
    // motion-edge-aware. The nearest grid vector is the local motion guide.
    vec4 value00 = decodeFlowSample(texelFetch(source, ivec2(p0.x, p0.y), 0),
            encoding, rangeValue);
    vec4 value10 = decodeFlowSample(texelFetch(source, ivec2(p1.x, p0.y), 0),
            encoding, rangeValue);
    vec4 value01 = decodeFlowSample(texelFetch(source, ivec2(p0.x, p1.y), 0),
            encoding, rangeValue);
    vec4 value11 = decodeFlowSample(texelFetch(source, ivec2(p1.x, p1.y), 0),
            encoding, rangeValue);
    vec4 guide = f.x <= 0.5
            ? (f.y <= 0.5 ? value00 : value01)
            : (f.y <= 0.5 ? value10 : value11);

    float weight00 = flowSampleWeight(value00, (1.0 - f.x) * (1.0 - f.y), guide.rg);
    float weight10 = flowSampleWeight(value10, f.x * (1.0 - f.y), guide.rg);
    float weight01 = flowSampleWeight(value01, (1.0 - f.x) * f.y, guide.rg);
    float weight11 = flowSampleWeight(value11, f.x * f.y, guide.rg);
    float totalWeight = weight00 + weight10 + weight01 + weight11;
    if (totalWeight <= 1.0e-5) return guide;

    vec4 blended = (value00 * weight00 + value10 * weight10
            + value01 * weight01 + value11 * weight11) / totalWeight;
    return vec4(blended.rg, clamp(blended.b, 0.0, 1.0),
            clamp(blended.a, 0.0, 1.0));
}

vec3 sampleFrame(sampler2D source, vec2 pixel) {
    vec2 uv = (pixel + vec2(0.5)) / imageSize;
    return texture(source, uv).rgb;
}


float hudDifference(vec3 a, vec3 b) {
    vec3 delta = abs(a - b);
    return max(delta.r, max(delta.g, delta.b));
}

float hudLuma(vec3 value) {
    return dot(value, vec3(0.2126, 0.7152, 0.0722));
}

// MediaProjection supplies the already-composited game + UI image. When the
// world warp disagrees with the source image, protect screen-space glyphs from
// being pulled along by the background motion field.
bool screenSpaceHudGuard(vec2 pixel, float sourceMotionPx, float warpedMismatch,
        float confidence, out vec3 preserved) {
    if (hudProtection == 0 || warpedMismatch < 0.055 || confidence < 0.30) return false;

    vec3 centerA = sampleFrame(frameA, pixel);
    vec3 centerB = sampleFrame(frameB, pixel);
    float centerDelta = hudDifference(centerA, centerB);
    if (centerDelta <= 0.012) {
        if (sourceMotionPx < 0.50) return false;
        preserved = blendWorkingColor(centerA, centerB, phase);
        return true;
    }

    vec2 maximum = imageSize - vec2(1.0);
    vec3 leftA = sampleFrame(frameA, clamp(pixel + vec2(-1.0, 0.0), vec2(0.0), maximum));
    vec3 rightA = sampleFrame(frameA, clamp(pixel + vec2(1.0, 0.0), vec2(0.0), maximum));
    vec3 downA = sampleFrame(frameA, clamp(pixel + vec2(0.0, -1.0), vec2(0.0), maximum));
    vec3 upA = sampleFrame(frameA, clamp(pixel + vec2(0.0, 1.0), vec2(0.0), maximum));
    vec3 leftB = sampleFrame(frameB, clamp(pixel + vec2(-1.0, 0.0), vec2(0.0), maximum));
    vec3 rightB = sampleFrame(frameB, clamp(pixel + vec2(1.0, 0.0), vec2(0.0), maximum));
    vec3 downB = sampleFrame(frameB, clamp(pixel + vec2(0.0, -1.0), vec2(0.0), maximum));
    vec3 upB = sampleFrame(frameB, clamp(pixel + vec2(0.0, 1.0), vec2(0.0), maximum));

    float stable = 0.0;
    stable += 1.0 - step(0.028, hudDifference(leftA, leftB));
    stable += 1.0 - step(0.028, hudDifference(rightA, rightB));
    stable += 1.0 - step(0.028, hudDifference(downA, downB));
    stable += 1.0 - step(0.028, hudDifference(upA, upB));

    if (hudProtection == 1) {
        if (stable >= 3.0) {
            preserved = phase < 0.5 ? centerA : centerB;
            return true;
        }
        return false;
    }

    vec3 downLeftA = sampleFrame(frameA, clamp(pixel + vec2(-1.0, -1.0), vec2(0.0), maximum));
    vec3 downRightA = sampleFrame(frameA, clamp(pixel + vec2(1.0, -1.0), vec2(0.0), maximum));
    vec3 upLeftA = sampleFrame(frameA, clamp(pixel + vec2(-1.0, 1.0), vec2(0.0), maximum));
    vec3 upRightA = sampleFrame(frameA, clamp(pixel + vec2(1.0, 1.0), vec2(0.0), maximum));
    vec3 downLeftB = sampleFrame(frameB, clamp(pixel + vec2(-1.0, -1.0), vec2(0.0), maximum));
    vec3 downRightB = sampleFrame(frameB, clamp(pixel + vec2(1.0, -1.0), vec2(0.0), maximum));
    vec3 upLeftB = sampleFrame(frameB, clamp(pixel + vec2(-1.0, 1.0), vec2(0.0), maximum));
    vec3 upRightB = sampleFrame(frameB, clamp(pixel + vec2(1.0, 1.0), vec2(0.0), maximum));

    stable += 1.0 - step(0.028, hudDifference(downLeftA, downLeftB));
    stable += 1.0 - step(0.028, hudDifference(downRightA, downRightB));
    stable += 1.0 - step(0.028, hudDifference(upLeftA, upLeftB));
    stable += 1.0 - step(0.028, hudDifference(upRightA, upRightB));

    float edgeA = max(max(hudDifference(centerA, leftA), hudDifference(centerA, rightA)),
            max(max(hudDifference(centerA, downA), hudDifference(centerA, upA)),
                    max(max(hudDifference(centerA, downLeftA), hudDifference(centerA, downRightA)),
                            max(hudDifference(centerA, upLeftA), hudDifference(centerA, upRightA)))));
    float edgeB = max(max(hudDifference(centerB, leftB), hudDifference(centerB, rightB)),
            max(max(hudDifference(centerB, downB), hudDifference(centerB, upB)),
                    max(max(hudDifference(centerB, downLeftB), hudDifference(centerB, downRightB)),
                            max(hudDifference(centerB, upLeftB), hudDifference(centerB, upRightB)))));

    float leftYA = hudLuma(leftA), rightYA = hudLuma(rightA);
    float downYA = hudLuma(downA), upYA = hudLuma(upA);
    float downLeftYA = hudLuma(downLeftA), downRightYA = hudLuma(downRightA);
    float upLeftYA = hudLuma(upLeftA), upRightYA = hudLuma(upRightA);
    float leftYB = hudLuma(leftB), rightYB = hudLuma(rightB);
    float downYB = hudLuma(downB), upYB = hudLuma(upB);
    float downLeftYB = hudLuma(downLeftB), downRightYB = hudLuma(downRightB);
    float upLeftYB = hudLuma(upLeftB), upRightYB = hudLuma(upRightB);
    vec2 gradientA = vec2(
            (rightYA + 2.0 * upRightYA + downRightYA
             - leftYA - 2.0 * upLeftYA - downLeftYA) * 0.125,
            (upYA + 2.0 * upLeftYA + upRightYA
             - downYA - 2.0 * downLeftYA - downRightYA) * 0.125);
    vec2 gradientB = vec2(
            (rightYB + 2.0 * upRightYB + downRightYB
             - leftYB - 2.0 * upLeftYB - downLeftYB) * 0.125,
            (upYB + 2.0 * upLeftYB + upRightYB
             - downYB - 2.0 * downLeftYB - downRightYB) * 0.125);
    float lengthA = length(gradientA), lengthB = length(gradientB);
    float gradientScale = lengthA * lengthB;
    float edgeAgreement = gradientScale > 0.0001
            ? dot(gradientA, gradientB) / gradientScale : -1.0;
    float magnitudeAgreement = max(lengthA, lengthB) > 0.0001
            ? min(lengthA, lengthB) / max(lengthA, lengthB) : 0.0;
    bool persistentTranslucentEdge = sourceMotionPx >= 0.50
            && min(lengthA, lengthB) >= 0.04
            && edgeAgreement >= 0.88 && magnitudeAgreement >= 0.35
            && min(edgeA, edgeB) >= 0.035;

    if (stable >= 6.0 || persistentTranslucentEdge) {
        preserved = phase < 0.5 ? centerA : centerB;
        return true;
    }
    return false;
}

bool insideImage(vec2 pixel) {
    return all(greaterThanEqual(pixel, vec2(0.0)))
            && all(lessThanEqual(pixel, imageSize - vec2(1.0)));
}

void main() {
    vec2 pixel = gl_FragCoord.xy - vec2(0.5);
    float safePhase = clamp(phase, 0.001, 0.999);
    vec4 forward = sampleFlow(forwardFlow, pixel,
            forwardEncoding, forwardRange);
    vec4 backward = sampleFlow(backwardFlow, pixel,
            backwardEncoding, backwardRange);
    float consistencyAValue = sampleGrid(consistencyA, pixel).r;
    float consistencyBValue = sampleGrid(consistencyB, pixel).r;

    vec2 sourceAPixel = pixel - safePhase * forward.xy;
    vec2 sourceBPixel = pixel - (1.0 - safePhase) * backward.xy;
    bool validA = insideImage(sourceAPixel) && forward.z > 0.0;
    bool validB = insideImage(sourceBPixel) && backward.z > 0.0;
    float reliabilityA = clamp(forward.z * consistencyAValue, 0.0, 1.0);
    float reliabilityB = clamp(backward.z * consistencyBValue, 0.0, 1.0);
    validA = validA && reliabilityA > 0.0;
    validB = validB && reliabilityB > 0.0;

    vec3 colorA = vec3(0.0);
    vec3 colorB = vec3(0.0);
    if (validA) colorA = sampleFrame(frameA, sourceAPixel);
    if (validB) colorB = sampleFrame(frameB, sourceBPixel);

    if (validA && validB) {
        // Large disagreement between two motion-compensated samples often
        // signals an occlusion boundary. Keep the more reliable direction;
        // on near-ties, keep the temporally nearer source frame.
        float warpedMismatch = hudDifference(colorA, colorB);
        float sourceMotionPx = max(length(forward.xy), length(backward.xy));
        vec3 preservedHud;
        if (screenSpaceHudGuard(pixel, sourceMotionPx, warpedMismatch,
                min(reliabilityA, reliabilityB), preservedHud)) {
            reconstructedFrame = vec4(preservedHud, 1.0);
            return;
        }

        float disagreement = relativeColorDisagreement(colorA, colorB);
        float agreement = 1.0 - smoothstep(0.08, 0.40, disagreement);
        if (reliabilityA > reliabilityB * 1.15) {
            reliabilityB *= agreement;
        } else if (reliabilityB > reliabilityA * 1.15) {
            reliabilityA *= agreement;
        } else if (safePhase < 0.5) {
            reliabilityB *= agreement;
        } else {
            reliabilityA *= agreement;
        }
        float total = reliabilityA + reliabilityB;
        float weightB = reliabilityB / max(total, 1.0e-5);
        reconstructedFrame = vec4(
                blendWorkingColor(colorA, colorB, weightB), 1.0);
    } else if (validA) {
        reconstructedFrame = vec4(colorA, 1.0);
    } else if (validB) {
        reconstructedFrame = vec4(colorB, 1.0);
    } else {
        // Deterministic temporal-nearest source fallback.
        if (safePhase < 0.5) {
            reconstructedFrame = vec4(sampleFrame(frameA, pixel), 1.0);
        } else {
            reconstructedFrame = vec4(sampleFrame(frameB, pixel), 1.0);
        }
    }
}

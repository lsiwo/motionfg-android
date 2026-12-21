#version 300 es
precision highp float;
precision highp int;

uniform sampler2D frameA;
uniform sampler2D frameB;
// Preserve compact RGBA8 flow codes through normalized texture sampling.
uniform highp sampler2D forwardFlow;
uniform highp sampler2D backwardFlow;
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
    // Do not round-trip exact source codes through PQ/sRGB unnecessarily.
    if (weightB <= 0.0 || all(equal(a, b))) return a;
    if (weightB >= 1.0) return b;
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

vec4 sampleFlow(highp sampler2D source, vec2 pixel, int encoding, float rangeValue) {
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

// Captured RGB textures store nonlinear sRGB or PQ code values in ordinary
// normalized formats (not sRGB-decode texture formats). Hardware GL_LINEAR
// would average those code values before workingColor() can decode them.
// Decode each contributing texel first, then reconstruct in linear light.
vec3 sampleFrame(sampler2D source, vec2 pixel) {
    ivec2 bounds = textureSize(source, 0);
    vec2 bounded = clamp(pixel, vec2(0.0), vec2(bounds - ivec2(1)));
    ivec2 p0 = ivec2(floor(bounded));
    ivec2 p1 = min(p0 + ivec2(1), bounds - ivec2(1));
    vec2 f = bounded - vec2(p0);
    vec3 encoded00 = texelFetch(source, p0, 0).rgb;
    // Exact integer/nearest-frame fallback preserves stored RGB code values.
    if (f.x == 0.0 && f.y == 0.0) return encoded00;
    vec3 encoded10 = texelFetch(source, ivec2(p1.x, p0.y), 0).rgb;
    vec3 encoded01 = texelFetch(source, ivec2(p0.x, p1.y), 0).rgb;
    vec3 encoded11 = texelFetch(source, p1, 0).rgb;
    // Preserve a constant region exactly, including the PQ black code.
    if (all(equal(encoded00, encoded10)) && all(equal(encoded00, encoded01))
            && all(equal(encoded00, encoded11))) return encoded00;
    vec3 top = mix(workingColor(encoded00), workingColor(encoded10), f.x);
    vec3 bottom = mix(workingColor(encoded01), workingColor(encoded11), f.x);
    vec3 linear = mix(top, bottom, f.y);
    return hdr == 0 ? fromLinearSrgb(linear) : pqEncode(linear);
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
    vec2 sourceAPixel = pixel - safePhase * forward.xy;
    vec2 sourceBPixel = pixel - (1.0 - safePhase) * backward.xy;
    bool validA = insideImage(sourceAPixel) && forward.z > 0.0;
    bool validB = insideImage(sourceBPixel) && backward.z > 0.0;
    // Each consistency mask belongs to its source frame. Read visibility
    // where the warp samples color, not at the output pixel; across moving
    // edges these locations can belong to different surfaces.
    float reliabilityA = validA
            ? clamp(forward.z * sampleGrid(consistencyA, sourceAPixel).r, 0.0, 1.0) : 0.0;
    float reliabilityB = validB
            ? clamp(backward.z * sampleGrid(consistencyB, sourceBPixel).r, 0.0, 1.0) : 0.0;
    // Reject effectively unsupported warps, including a lone unreliable
    // direction. The existing nearest-real fallback owns empty coverage.
    const float minimumReliability = 1.0e-5;
    validA = validA && reliabilityA > minimumReliability;
    validB = validB && reliabilityB > minimumReliability;

    vec3 colorA = vec3(0.0);
    vec3 colorB = vec3(0.0);
    if (validA) colorA = sampleFrame(frameA, sourceAPixel);
    if (validB) colorB = sampleFrame(frameB, sourceBPixel);

    if (validA && validB) {
        // Large disagreement between two motion-compensated samples often
        // signals an occlusion boundary. Keep the more reliable direction;
        // on near-ties, keep the temporally nearer source frame.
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
        // Reliability is visibility evidence, not elapsed time. Apply the
        // requested temporal phase after conflict gating. At least the
        // selected direction retains nonzero reliability and phase weight.
        float weightA = (1.0 - safePhase) * reliabilityA;
        float temporalWeightB = safePhase * reliabilityB;
        float weightB = temporalWeightB / (weightA + temporalWeightB);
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

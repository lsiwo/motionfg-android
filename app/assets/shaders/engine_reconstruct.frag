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
out vec4 reconstructedFrame;
/* COLOR_FUNCTIONS */

// GlVideo stores captured SDR frames as display-referred sRGB and HDR frames
// as PQ-encoded Rec.2020. Never blend either nonlinear signal directly.
vec3 blendWorkingColor(vec3 a, vec3 b, float weightB) {
    if (hdr == 0) {
        return fromLinearSrgb(mix(toLinearSrgb(a), toLinearSrgb(b), weightB));
    }
    return pqEncode(mix(pqLinear(a), pqLinear(b), weightB));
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

vec4 sampleFlow(sampler2D source, vec2 pixel, int encoding, float rangeValue) {
    ivec2 bounds = textureSize(source, 0);
    float safeTile = float(clamp(tileSize, 8, 64));
    vec2 grid = clamp((pixel - vec2(0.5 * safeTile)) / safeTile,
            vec2(0.0), vec2(bounds - ivec2(1)));
    ivec2 p0 = ivec2(floor(grid));
    ivec2 p1 = min(p0 + ivec2(1), bounds - ivec2(1));
    vec2 f = grid - vec2(p0);
    vec4 top = mix(texelFetch(source, ivec2(p0.x, p0.y), 0),
            texelFetch(source, ivec2(p1.x, p0.y), 0), f.x);
    vec4 bottom = mix(texelFetch(source, ivec2(p0.x, p1.y), 0),
            texelFetch(source, ivec2(p1.x, p1.y), 0), f.x);
    vec4 value = mix(top, bottom, f.y);
    return vec4(decodeMotion(value.rg, encoding, rangeValue), value.ba);
}

vec3 sampleFrame(sampler2D source, vec2 pixel) {
    vec2 uv = (pixel + vec2(0.5)) / imageSize;
    return texture(source, uv).rgb;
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

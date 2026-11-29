#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D before;
uniform sampler2D after;
uniform highp sampler2D coarseMotion;
uniform vec2 span;
uniform int compactFlow;
out vec4 color;

// A compact spatial mask: one fragment classifies one 1/8 × 1/4 image tile.
// Nine samples are enough to reject a local edit without running a full-resolution
// scene detector. Motion-compensated residuals keep ordinary camera pans from
// being mistaken for cuts.
const vec2 TILE_COUNT = vec2(8.0, 4.0);
const float FLOW_COMPACTION = 1.5;

vec2 decodeSceneFlow(vec2 encoded) {
    vec2 normalized = (encoded * 255.0 - 128.0) / 127.0;
    if (compactFlow == 0) return normalized;
    vec2 magnitude = clamp(abs(normalized), 0.0, 1.0);
    return sign(normalized) * (magnitude / max(vec2(1.0e-6),
            vec2(1.0 + FLOW_COMPACTION) - FLOW_COMPACTION * magnitude));
}

vec2 sampleSceneFlow(vec2 p) {
    // The half-float path is linear, so use the normal hardware bilinear sample.
    if (compactFlow == 0) return decodeSceneFlow(texture(coarseMotion, p).xy);
    // Decode before filtering: nonlinear companding must never be bilinearly
    // averaged in encoded space, especially across foreground/background edges.
    ivec2 size = textureSize(coarseMotion, 0);
    vec2 grid = p * vec2(size) - 0.5;
    ivec2 base = ivec2(floor(grid));
    vec2 f = fract(grid);
    ivec2 hi = size - 1;
    vec2 a = decodeSceneFlow(texelFetch(coarseMotion, clamp(base, ivec2(0), hi), 0).xy);
    vec2 b = decodeSceneFlow(texelFetch(coarseMotion, clamp(base + ivec2(1, 0), ivec2(0), hi), 0).xy);
    vec2 c = decodeSceneFlow(texelFetch(coarseMotion, clamp(base + ivec2(0, 1), ivec2(0), hi), 0).xy);
    vec2 d = decodeSceneFlow(texelFetch(coarseMotion, clamp(base + ivec2(1, 1), ivec2(0), hi), 0).xy);
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

void main() {
    vec2 tile = floor(gl_FragCoord.xy);
    float stationary = 0.0;
    float residual = 0.0;
    float bias = 0.0;
    float widespread = 0.0;

    for (int y = 0; y < 3; ++y) {
        for (int x = 0; x < 3; ++x) {
            vec2 local = (vec2(x, y) + 0.5) / 3.0;
            vec2 at = (tile + local) / TILE_COUNT;
            float a = texture(before, at).r;
            float b = texture(after, at).r;
            vec2 displacement = sampleSceneFlow(at) * span;
            vec2 matched = at + displacement;
            bool inBounds = all(greaterThanEqual(matched, vec2(0.0)))
                         && all(lessThanEqual(matched, vec2(1.0)));
            float difference = abs(a - b);
            float motionResidual = 0.25;
            if (inBounds) {
                // Zero flow maps the matched point to `at`; reuse the sample
                // already fetched for `b` instead of issuing the same texture read.
                float matchedLuma = b;
                if (any(notEqual(matched, at))) matchedLuma = texture(after, matched).r;
                motionResidual = abs(a - matchedLuma);
            }
            stationary += difference;
            widespread += step(0.075, difference);
            residual += motionResidual;
            bias += a - b;
        }
    }

    // The thresholds are scaled from the former 60-point global detector:
    // a strong local exposure step, or a widespread mismatch that motion cannot
    // explain, marks only this tile as unsafe for interpolation/history reuse.
    bool exposureStep = abs(bias) > 1.30;
    bool localCut = widespread > 5.0 && stationary > 0.99
            && residual > 0.81 && stationary - residual < 0.30;
    color = vec4(exposureStep || localCut ? 1.0 : 0.0, 0.0, 0.0, 1.0);
}

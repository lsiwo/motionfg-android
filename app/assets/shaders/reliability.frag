#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D before;
uniform sampler2D after;
uniform highp sampler2D motion;
uniform sampler2D scene;
uniform vec2 span;
uniform vec2 pixel;
uniform int compactFlow;
out vec4 color;

const float FLOW_COMPACTION = 1.5;

vec4 decodeMotionTexel(vec4 encoded) {
    vec4 normalized = (encoded * 255.0 - 128.0) / 127.0;
    if (compactFlow != 0) {
        vec4 magnitude = clamp(abs(normalized), 0.0, 1.0);
        normalized = sign(normalized) * (magnitude / max(vec4(1.0e-6),
                vec4(1.0 + FLOW_COMPACTION) - FLOW_COMPACTION * magnitude));
    }
    return normalized;
}

vec4 flowAt(vec2 p) {
    // Half-float vectors are linearly encoded and can use hardware filtering.
    if (compactFlow == 0) return decodeMotionTexel(texture(motion, p)) * span.xyxy;
    // Decode each compact vector first, then bilinearly combine real motion values.
    ivec2 size = textureSize(motion, 0);
    vec2 grid = p * vec2(size) - 0.5;
    ivec2 base = ivec2(floor(grid));
    vec2 f = fract(grid);
    ivec2 hi = size - 1;
    vec4 a = decodeMotionTexel(texelFetch(motion, clamp(base, ivec2(0), hi), 0));
    vec4 b = decodeMotionTexel(texelFetch(motion, clamp(base + ivec2(1, 0), ivec2(0), hi), 0));
    vec4 c = decodeMotionTexel(texelFetch(motion, clamp(base + ivec2(0, 1), ivec2(0), hi), 0));
    vec4 d = decodeMotionTexel(texelFetch(motion, clamp(base + ivec2(1, 1), ivec2(0), hi), 0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y) * span.xyxy;
}

float consistent(sampler2D a, sampler2D b, vec2 v, bool reverse) {
    vec2 target = uv + v;
    if (any(lessThan(target, vec2(0.0))) || any(greaterThan(target, vec2(1.0)))) return 0.0;
    vec4 paired = flowAt(target);
    vec2 mismatch = (v + (reverse ? paired.xy : paired.zw)) / pixel;
    float cycle = 1.0 / (1.0 + 0.18 * dot(mismatch, mismatch));
    vec2 ox = vec2(pixel.x, 0.0), oy = vec2(0.0, pixel.y);
    float ac = texture(a, uv).r, bc = texture(b, target).r;
    vec4 ae = vec4(texture(a, uv + ox).r, texture(a, uv - ox).r,
                   texture(a, uv + oy).r, texture(a, uv - oy).r);
    vec4 be = vec4(texture(b, target + ox).r, texture(b, target - ox).r,
                   texture(b, target + oy).r, texture(b, target - oy).r);
    float raw = 0.50 * abs(ac - bc) + 0.125 * dot(abs(ae - be), vec4(1.0));

    // Compensate local mean-luma changes before validating the match. A
    // brightness pulse should not invalidate otherwise consistent motion.
    float meanA = (ac + dot(ae, vec4(1.0))) * 0.2;
    float meanB = (bc + dot(be, vec4(1.0))) * 0.2;
    float structural = 0.50 * abs((ac - meanA) - (bc - meanB))
                     + 0.125 * dot(abs((ae - vec4(meanA)) - (be - vec4(meanB))), vec4(1.0));
    float detailA = max(max(abs(ae.x - ac), abs(ae.y - ac)),
                        max(abs(ae.z - ac), abs(ae.w - ac)));
    float detailB = max(max(abs(be.x - bc), abs(be.y - bc)),
                        max(abs(be.z - bc), abs(be.w - bc)));
    float structureWeight = 0.62 * smoothstep(0.012, 0.075, max(detailA, detailB));
    float error = mix(raw, structural, structureWeight);
    // A vector near the search-span limit may be clipped: do not give it the
    // same confidence as a well-contained match, even when the reverse field
    // happens to look plausible.
    vec2 normalizedRange = abs(v) / max(span, vec2(1.0e-6));
    float rangeUse = max(normalizedRange.x, normalizedRange.y);
    float rangeTrust = 1.0 - smoothstep(0.82, 0.995, rangeUse);
    // Reject ambiguous matches earlier. A clean source-frame repeat is preferable
    // to a doubled edge when forward/backward flow is not trustworthy.
    return cycle * (1.0 - smoothstep(0.024, 0.125, error)) * rangeTrust;
}

void main() {
    if (texture(scene, uv).r > 0.5) {
        color = vec4(0.0, 0.0, 0.0, 1.0);
        return;
    }
    vec4 v = flowAt(uv);
    color = vec4(consistent(before, after, v.xy, false),
                 consistent(after, before, v.zw, true), 0.0, 1.0);
}

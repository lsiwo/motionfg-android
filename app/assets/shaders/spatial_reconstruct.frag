#version 300 es
precision highp float;
precision highp int;

in vec2 uv;
uniform highp sampler2D image;
out vec4 color;

vec3 tap(ivec2 pixel, ivec2 last) {
    return texelFetch(image, clamp(pixel, ivec2(0), last), 0).rgb;
}

vec3 cubic(vec3 before, vec3 a, vec3 b, vec3 after, float t) {
    // Hermite interpolation with Catmull-Rom slopes. Limit overshoot at edges.
    vec3 slopeA = 0.5 * (b - before);
    vec3 slopeB = 0.5 * (after - a);
    vec3 delta = b - a;
    vec3 reconstructed = a + t * (slopeA + t * (
            3.0 * delta - 2.0 * slopeA - slopeB
            + t * (slopeA + slopeB - 2.0 * delta)));
    return clamp(reconstructed, min(a, b), max(a, b));
}

void main() {
    ivec2 size = textureSize(image, 0);
    ivec2 last = size - 1;
    vec2 samplePixel = clamp(uv * vec2(size) - 0.5, vec2(0.0), vec2(last));
    ivec2 base = ivec2(samplePixel);
    vec2 phase = fract(samplePixel);
    vec3 a = tap(base, last);
    vec3 b = tap(base + ivec2(1, 0), last);
    vec3 c = tap(base + ivec2(0, 1), last);
    vec3 d = tap(base + ivec2(1, 1), last);

    // Reconstruct along the stronger color gradient and interpolate linearly
    // on the other axis. Flat samples need only the four central reads.
    const vec3 weights = vec3(0.299, 0.587, 0.114);
    float dx = dot(abs(a - b) + abs(c - d), weights);
    float dy = dot(abs(a - c) + abs(b - d), weights);
    vec3 result;
    if (max(dx, dy) <= 1.0 / 255.0) {
        result = mix(mix(a, b, phase.x), mix(c, d, phase.x), phase.y);
    } else if (dx >= dy) {
        vec3 upper = cubic(tap(base + ivec2(-1, 0), last), a, b,
                tap(base + ivec2(2, 0), last), phase.x);
        vec3 lower = cubic(tap(base + ivec2(-1, 1), last), c, d,
                tap(base + ivec2(2, 1), last), phase.x);
        result = mix(upper, lower, phase.y);
    } else {
        vec3 left = cubic(tap(base + ivec2(0, -1), last), a, c,
                tap(base + ivec2(0, 2), last), phase.y);
        vec3 right = cubic(tap(base + ivec2(1, -1), last), b, d,
                tap(base + ivec2(1, 2), last), phase.y);
        result = mix(left, right, phase.x);
    }
    color = vec4(result, 1.0);
}

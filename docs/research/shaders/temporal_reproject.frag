#version 300 es
precision highp float;
precision highp int;

uniform highp sampler2D currentImage;
uniform highp sampler2D historyImage;
uniform highp sampler2D backwardField; // RG in output pixels, B is confidence.
uniform float historyWeight; // Host sets zero on a reset.
out vec4 color;

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    vec3 current = texelFetch(currentImage, pixel, 0).rgb;
    color = vec4(current, 1.0);
    if (!(historyWeight > 0.0)) return;

    vec3 flow = texelFetch(backwardField, pixel, 0).rgb;
    if (!(flow.b > 0.0 && flow.b <= 1.0)) return;
    if (any(isnan(flow.rg)) || any(isinf(flow.rg))) return;
    ivec2 last = textureSize(currentImage, 0) - 1;
    vec2 previousPixel = vec2(pixel) + flow.rg;
    if (any(lessThan(previousPixel, vec2(0.0))) ||
            any(greaterThan(previousPixel, vec2(last)))) return;

    vec3 minimum = current;
    vec3 maximum = current;
    for (int dy = -1; dy <= 1; dy++) {
        for (int dx = -1; dx <= 1; dx++) {
            if (dx == 0 && dy == 0) continue;
            ivec2 location = clamp(pixel + ivec2(dx, dy), ivec2(0), last);
            vec3 neighbor = texelFetch(currentImage, location, 0).rgb;
            minimum = min(minimum, neighbor);
            maximum = max(maximum, neighbor);
        }
    }

    vec2 historyUv = (previousPixel + 0.5) / vec2(last + 1);
    vec3 history = clamp(texture(historyImage, historyUv).rgb, minimum, maximum);
    vec3 difference = abs(history - current);
    float disagreement = max(difference.r, max(difference.g, difference.b));
    float weight = min(historyWeight, 0.12) * flow.b * max(0.0, 1.0 - 4.0 * disagreement);
    color.rgb = mix(current, history, weight);
}

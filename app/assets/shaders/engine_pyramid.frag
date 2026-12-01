#version 300 es
precision highp float;

in vec2 uv;
uniform sampler2D source;
out vec4 color;

// Experimental MotionFG 1.4.0 pyramid reduction.
// A separable-equivalent 3x3 binomial footprint suppresses aliasing before
// each 2:1 reduction. texelFetch + explicit clamping makes odd image edges
// deterministic and independent of sampler filtering state.
void main() {
    ivec2 sourceSize = textureSize(source, 0);
    ivec2 destination = ivec2(gl_FragCoord.xy);
    ivec2 center = destination * 2;
    ivec2 maximum = sourceSize - ivec2(1);

    float topLeft = texelFetch(source, clamp(center + ivec2(-1, -1), ivec2(0), maximum), 0).r;
    float top = texelFetch(source, clamp(center + ivec2(0, -1), ivec2(0), maximum), 0).r;
    float topRight = texelFetch(source, clamp(center + ivec2(1, -1), ivec2(0), maximum), 0).r;
    float middleLeft = texelFetch(source, clamp(center + ivec2(-1, 0), ivec2(0), maximum), 0).r;
    float middle = texelFetch(source, clamp(center, ivec2(0), maximum), 0).r;
    float middleRight = texelFetch(source, clamp(center + ivec2(1, 0), ivec2(0), maximum), 0).r;
    float bottomLeft = texelFetch(source, clamp(center + ivec2(-1, 1), ivec2(0), maximum), 0).r;
    float bottom = texelFetch(source, clamp(center + ivec2(0, 1), ivec2(0), maximum), 0).r;
    float bottomRight = texelFetch(source, clamp(center + ivec2(1, 1), ivec2(0), maximum), 0).r;

    float reduced =
          topLeft + 2.0 * top + topRight
        + 2.0 * middleLeft + 4.0 * middle + 2.0 * middleRight
        + bottomLeft + 2.0 * bottom + bottomRight;
    float luminance = reduced * (1.0 / 16.0);
    color = vec4(luminance, 0.0, 0.0, 1.0);
}

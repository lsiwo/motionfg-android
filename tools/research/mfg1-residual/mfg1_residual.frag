#version 300 es
precision highp float;
precision highp int;

// Research-only MFG1 residual, one row per output pixel. Input: 3 RGBA32F
// texels per row, 12 normalized features. 225 coefficients in MFG1 order,
// padded to 57 vec4s. The prior logit, offset and sigmoid stay on the CPU.
uniform highp sampler2D features;
uniform vec4 weights[57];
out vec4 result;

float weight(int index) {
    return weights[index / 4][index % 4];
}

void main() {
    int row = int(gl_FragCoord.y);
    vec4 a = texelFetch(features, ivec2(0, row), 0);
    vec4 b = texelFetch(features, ivec2(1, row), 0);
    vec4 c = texelFetch(features, ivec2(2, row), 0);
    float residual = 0.0;
    for (int j = 0; j < 16; ++j) {
        int base = 12 * j;
        float dotValue = 0.0;
        for (int k = 0; k < 4; ++k) dotValue += weight(base + k) * a[k];
        for (int k = 0; k < 4; ++k) dotValue += weight(base + 4 + k) * b[k];
        for (int k = 0; k < 4; ++k) dotValue += weight(base + 8 + k) * c[k];
        residual += weight(208 + j) * tanh(dotValue + weight(192 + j));
    }
    result = vec4(residual, 0.0, 0.0, 1.0);
}

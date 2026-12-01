#version 300 es
precision highp float;
precision highp int;

uniform sampler2D forwardFlow;
uniform sampler2D backwardFlow;
uniform vec2 gridSize;
uniform vec2 imageSize;
uniform int tileSize;
uniform int forwardEncoding;
uniform int backwardEncoding;
uniform float forwardRange;
uniform float backwardRange;
uniform float alpha;
uniform float beta;
uniform float minimumConfidence;

out vec4 consistencyMask;

vec2 decodeMotion(vec2 encoded, int encoding, float displacementRange) {
    if (encoding == 0) return encoded;
    return ((encoded * 255.0 - 128.0) / 127.0) * max(displacementRange, 1.0);
}

vec3 readBackward(ivec2 pixel) {
    ivec2 bounds = textureSize(backwardFlow, 0);
    vec4 value = texelFetch(backwardFlow,
            clamp(pixel, ivec2(0), bounds - ivec2(1)), 0);
    return vec3(decodeMotion(value.rg, backwardEncoding, backwardRange), value.b);
}

vec3 sampleBackward(vec2 gridPosition) {
    ivec2 bounds = textureSize(backwardFlow, 0);
    vec2 position = clamp(gridPosition, vec2(0.0), vec2(bounds - ivec2(1)));
    ivec2 p0 = ivec2(floor(position));
    ivec2 p1 = min(p0 + ivec2(1), bounds - ivec2(1));
    vec2 fraction = position - vec2(p0);
    vec3 top = mix(readBackward(ivec2(p0.x, p0.y)),
            readBackward(ivec2(p1.x, p0.y)), fraction.x);
    vec3 bottom = mix(readBackward(ivec2(p0.x, p1.y)),
            readBackward(ivec2(p1.x, p1.y)), fraction.x);
    return mix(top, bottom, fraction.y);
}

void main() {
    ivec2 tile = ivec2(gl_FragCoord.xy);
    ivec2 forwardSize = textureSize(forwardFlow, 0);
    ivec2 backwardSize = textureSize(backwardFlow, 0);
    if (any(greaterThanEqual(tile, forwardSize))
            || any(notEqual(forwardSize, backwardSize))
            || any(notEqual(forwardSize, ivec2(gridSize)))) {
        consistencyMask = vec4(0.0, 1.0, 1.0, 0.0);
        return;
    }

    vec4 forwardValue = texelFetch(forwardFlow, tile, 0);
    vec2 forwardVector = decodeMotion(
            forwardValue.rg, forwardEncoding, forwardRange);
    float forwardConfidence = clamp(forwardValue.b, 0.0, 1.0);

    float safeTileSize = float(clamp(tileSize, 8, 64));
    vec2 center = min((vec2(tile) + vec2(0.5)) * safeTileSize,
            imageSize - vec2(1.0));
    vec2 destination = center + forwardVector;
    if (any(lessThan(destination, vec2(0.0)))
            || any(greaterThan(destination, imageSize - vec2(1.0)))) {
        consistencyMask = vec4(0.0, 1.0, 1.0, 0.0);
        return;
    }

    vec2 reverseGridPosition = (destination - vec2(0.5 * safeTileSize))
            / safeTileSize;
    vec3 backward = sampleBackward(reverseGridPosition);
    float backwardConfidence = clamp(backward.z, 0.0, 1.0);

    vec2 residualVector = forwardVector + backward.xy;
    float residual = length(residualVector);
    float motionMagnitude = length(forwardVector) + length(backward.xy);
    float threshold = max(alpha + beta * motionMagnitude, 0.0001);
    float confidence = min(forwardConfidence, backwardConfidence);
    bool rejected = confidence < minimumConfidence || residual > threshold;
    float reliability = rejected ? 0.0
            : confidence * clamp(1.0 - residual / threshold, 0.0, 1.0);

    // R = reliability, G = rejected flag, B = residual / 64 px, A = confidence.
    consistencyMask = vec4(reliability, rejected ? 1.0 : 0.0,
            clamp(residual / 64.0, 0.0, 1.0), confidence);
}

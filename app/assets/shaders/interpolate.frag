#version 300 es
precision highp float;
in vec2 uv;
uniform highp sampler2D before;
uniform highp sampler2D after;
uniform highp sampler2D motion;
uniform sampler2D reliability;
uniform sampler2D scene;
uniform vec2 span;
uniform vec2 sourceSize;
uniform float phase;
uniform int quality;
uniform int hdr;
uniform int hdrWindow;
uniform int predictive;
uniform int motionAvailable;
uniform int compactFlow;
out vec4 color;
/* COLOR_FUNCTIONS */

bool valid(vec2 point) {
    return all(greaterThanEqual(point, vec2(0.0))) && all(lessThanEqual(point, vec2(1.0)));
}

float difference(vec3 a, vec3 b) {
    vec3 d = abs(a - b);
    return max(d.r, max(d.g, d.b));
}

const float FLOW_COMPACTION = 1.5;

vec4 decodeFlow(vec4 encoded) {
    vec4 normalized = (encoded * 255.0 - 128.0) / 127.0;
    if (compactFlow != 0) {
        vec4 magnitude = clamp(abs(normalized), 0.0, 1.0);
        normalized = sign(normalized) * (magnitude / max(vec4(1.0e-6),
                vec4(1.0 + FLOW_COMPACTION) - FLOW_COMPACTION * magnitude));
    }
    return normalized * span.xyxy;
}

vec4 sampleFlow(vec2 at) {
    // Quality must reconstruct in vector space, not in nonlinear encoded space.
    // FAST keeps the original single bilinear fetch to minimize mobile GPU cost.
    if (compactFlow == 0 || quality == 0) return decodeFlow(texture(motion, at));
    ivec2 size = textureSize(motion, 0);
    vec2 grid = at * vec2(size) - 0.5;
    ivec2 base = ivec2(floor(grid));
    vec2 f = fract(grid);
    ivec2 hi = size - 1;
    vec4 a = decodeFlow(texelFetch(motion, clamp(base, ivec2(0), hi), 0));
    vec4 b = decodeFlow(texelFetch(motion, clamp(base + ivec2(1, 0), ivec2(0), hi), 0));
    vec4 c = decodeFlow(texelFetch(motion, clamp(base + ivec2(0, 1), ivec2(0), hi), 0));
    vec4 d = decodeFlow(texelFetch(motion, clamp(base + ivec2(1, 1), ivec2(0), hi), 0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

// The motion texture is deliberately much smaller than the captured image.
// Hardware bilinear filtering averages foreground and background vectors at
// object boundaries, producing the classic split/doubled silhouette. Keep the
// fast bilinear path in flat regions; near edges, select/merge only vectors whose
// warped samples agree photometrically and whose forward/backward confidence is high.
void considerFlowCandidate(vec2 at, vec4 candidate, float spatial,
        inout vec4 sum, inout float total, inout vec4 bestFlow, inout float bestCost) {
    vec2 pA = at - phase * candidate.xy;
    vec2 pB = at - (1.0 - phase) * candidate.zw;
    if (!valid(pA) || !valid(pB)) return;

    // Reject unusable motion before the full-resolution colour reads below.
    // The caller falls back to the original bilinear vector if every candidate
    // is invalid or below this confidence floor.
    float confidenceA = texture(reliability, pA).r;
    float confidenceB = texture(reliability, pB).g;
    float trust = min(confidenceA, confidenceB);
    if (trust < 0.08) return;

    float mismatch = difference(texture(before, pA).rgb, texture(after, pB).rgb);
    float cost = mismatch + (1.0 - trust) * 0.12 + (1.0 - spatial) * 0.012;
    float weight = spatial * exp(-mismatch * 20.0) * (0.04 + 0.96 * trust);
    if (weight > 0.00001) {
        sum += candidate * weight;
        total += weight;
    }
    if (cost < bestCost) {
        bestCost = cost;
        bestFlow = candidate;
    }
}

vec4 flowAt(vec2 at, bool edgeAware, bool expandedSupport) {
    vec4 linearFlow = sampleFlow(at);
    if (!edgeAware) return linearFlow;
    vec2 px = 1.0 / max(sourceSize, vec2(1.0));
    vec3 centerA = texture(before, at).rgb;
    vec3 centerB = texture(after, at).rgb;
    float edge = 0.0;
    if (quality == 0) {
        // Performance keeps a cheap two-diagonal edge gate. It detects the common
        // horizontal/vertical/diagonal silhouette transitions with four neighbour
        // samples, then lets the confidence + warped-colour checks below reject
        // ambiguous vectors. Native retains the full eight-direction detector.
        vec2 diagonal = px;
        vec3 a0 = texture(before, at + vec2(-diagonal.x, -diagonal.y)).rgb;
        vec3 a1 = texture(before, at + vec2(diagonal.x, diagonal.y)).rgb;
        vec3 b0 = texture(after, at + vec2(-diagonal.x, diagonal.y)).rgb;
        vec3 b1 = texture(after, at + vec2(diagonal.x, -diagonal.y)).rgb;
        edge = max(max(difference(centerA, a0), difference(centerA, a1)),
                   max(difference(centerB, b0), difference(centerB, b1)));
    } else {
        edge = max(edge, difference(centerA, texture(before, at + vec2(px.x, 0.0)).rgb));
        edge = max(edge, difference(centerA, texture(before, at - vec2(px.x, 0.0)).rgb));
        edge = max(edge, difference(centerA, texture(before, at + vec2(0.0, px.y)).rgb));
        edge = max(edge, difference(centerA, texture(before, at - vec2(0.0, px.y)).rgb));
        edge = max(edge, difference(centerB, texture(after, at + vec2(px.x, 0.0)).rgb));
        edge = max(edge, difference(centerB, texture(after, at - vec2(px.x, 0.0)).rgb));
        edge = max(edge, difference(centerB, texture(after, at + vec2(0.0, px.y)).rgb));
        edge = max(edge, difference(centerB, texture(after, at - vec2(0.0, px.y)).rgb));
    }

    // Quality mode checks diagonal structure only for the initial expanded
    // support query. Endpoint refinements keep the cheaper cardinal detector.
    if (edge < 0.035 && quality == 1 && expandedSupport) {
        vec2 diagonal = px;
        edge = max(edge, difference(centerA,
                texture(before, at + vec2(-diagonal.x, diagonal.y)).rgb));
        edge = max(edge, difference(centerA,
                texture(before, at + vec2(diagonal.x, -diagonal.y)).rgb));
        edge = max(edge, difference(centerB,
                texture(after, at + vec2(-diagonal.x, diagonal.y)).rgb));
        edge = max(edge, difference(centerB,
                texture(after, at + vec2(diagonal.x, -diagonal.y)).rgb));
    }
    if (edge < 0.035) return linearFlow;

    ivec2 gridSize = textureSize(motion, 0);
    vec2 gridPos = at * vec2(gridSize) - 0.5;
    ivec2 base = ivec2(floor(gridPos));
    vec2 fraction = fract(gridPos);
    int candidateCount = expandedSupport && quality == 1 ? 3 : 2;
    int extraX = fraction.x < 0.5 ? -1 : 2;
    int extraY = fraction.y < 0.5 ? -1 : 2;
    vec4 sum = vec4(0.0), bestFlow = linearFlow;
    float total = 0.0, bestCost = 1.0e6;

    for (int y = 0; y < 3; ++y) {
        if (y >= candidateCount) continue;
        for (int x = 0; x < 3; ++x) {
            if (x >= candidateCount) continue;
            int offsetX = x == 2 ? extraX : x;
            int offsetY = y == 2 ? extraY : y;
            ivec2 cell = clamp(base + ivec2(offsetX, offsetY), ivec2(0), gridSize - 1);
            vec4 candidate = decodeFlow(texelFetch(motion, cell, 0));
            float spatial;
            if (candidateCount == 3) {
                vec2 offset = vec2(cell) - gridPos;
                spatial = exp(-1.10 * dot(offset, offset));
            } else {
                spatial = (x == 0 ? 1.0 - fraction.x : fraction.x)
                        * (y == 0 ? 1.0 - fraction.y : fraction.y);
            }
            considerFlowCandidate(at, candidate, spatial, sum, total, bestFlow, bestCost);
        }
    }
    if (total <= 0.0001) return linearFlow;
    vec4 filtered = sum / total;
    // If candidates describe distinct motion layers, do not average them:
    // averaging foreground/background vectors creates a vector belonging to neither.
    float spread = max(length((filtered.xy - bestFlow.xy) * sourceSize),
                       length((filtered.zw - bestFlow.zw) * sourceSize));
    return spread > 1.75 ? bestFlow : filtered;
}

// FAST keeps the low-cost bilinear 2x2 candidate support.
// The two-argument overload deliberately preserves that inexpensive path
// at endpoint-refinement sites unless the call explicitly asks for expansion.
vec4 flowAt(vec2 at, bool edgeAware) {
    return flowAt(at, edgeAware, false);
}

vec3 blend(vec3 a, vec3 b, float t) {
    // Captured SDR frames are stored as display-referred sRGB. Blend in
    // linear light to avoid dark midpoints and luminance pumping on moving edges.
    if (hdr == 0) return fromLinearSrgb(mix(toLinearSrgb(a), toLinearSrgb(b), t));
    // PQ is also non-linear; reconstruct in linear-light absolute luminance.
    return pqEncode(mix(pqLinear(a), pqLinear(b), t));
}

vec4 nearestFrame() { return phase < 0.5 ? texture(before, uv) : texture(after, uv); }

vec4 outputColor(vec3 c) {
    return vec4(displayColor(c, hdr, hdrWindow), 1.0);
}

bool stableEdge(vec2 at, vec2 offset, vec3 center) {
    if (difference(texture(before, at).rgb, center) >= 0.018) return false;
    vec3 a = texture(after, at - offset).rgb, b = texture(after, at + offset).rgb;
    return max(difference(a, center), difference(b, center)) > 0.09
        && difference(a, texture(before, at - offset).rgb) < 0.032
        && difference(b, texture(before, at + offset).rgb) < 0.032;
}

// A screen capture contains the game and its HUD already composited. Motion
// vectors can therefore describe the moving game behind a fixed HUD glyph.
// Static HUD pixels are reconstructed at their original screen coordinate.
// For animated HUD (numbers, blinking icons, cooldown rings), a changed centre
// surrounded by a stable local neighbourhood is taken from the nearer real
// capture instead of being blended into a ghost glyph. A persistent edge with
// the same orientation in both captures also supports translucent HUD edges.
float hudLuma(vec3 value) {
    return dot(value, vec3(0.2126, 0.7152, 0.0722));
}

bool screenSpaceHudGuard(vec2 at, float sourceMotionPx, float warpedMismatch,
        float confidence, out vec3 preserved) {
    // The guard runs only where reconstruction has a meaningful temporal conflict.
    // Do not require a large motion vector for animated UI: a stationary scene can
    // still contain a changing score, counter, cursor, or cooldown icon.
    if (warpedMismatch < 0.055 || confidence < 0.30) return false;

    vec3 centerA = texture(before, at).rgb;
    vec3 centerB = texture(after, at).rgb;
    float centerDelta = difference(centerA, centerB);

    // Opaque fixed HUD pixels are identical at the same screen coordinate even
    // while the game world moves underneath other parts of the image. Reconstruct
    // them from the two genuine observations, not the displaced world samples.
    if (centerDelta <= 0.012) {
        if (sourceMotionPx < 0.50) return false;
        preserved = blend(centerA, centerB, phase);
        return true;
    }

    // Animated HUD changes its centre (digits, timers, icons) while the local
    // screen-space shape remains mostly anchored. Performance uses four cardinal
    // samples and a proportional 3-of-4 stability threshold; Native keeps the
    // full 3x3 ring and translucent-edge orientation test below.
    if (quality == 0) {
        vec2 px = 1.0 / max(sourceSize, vec2(1.0));
        vec2 dx = vec2(px.x, 0.0), dy = vec2(0.0, px.y);
        vec3 leftA = texture(before, clamp(at - dx, vec2(0.0), vec2(1.0))).rgb;
        vec3 rightA = texture(before, clamp(at + dx, vec2(0.0), vec2(1.0))).rgb;
        vec3 downA = texture(before, clamp(at - dy, vec2(0.0), vec2(1.0))).rgb;
        vec3 upA = texture(before, clamp(at + dy, vec2(0.0), vec2(1.0))).rgb;
        vec3 leftB = texture(after, clamp(at - dx, vec2(0.0), vec2(1.0))).rgb;
        vec3 rightB = texture(after, clamp(at + dx, vec2(0.0), vec2(1.0))).rgb;
        vec3 downB = texture(after, clamp(at - dy, vec2(0.0), vec2(1.0))).rgb;
        vec3 upB = texture(after, clamp(at + dy, vec2(0.0), vec2(1.0))).rgb;
        float stable = 0.0;
        stable += 1.0 - step(0.028, difference(leftA, leftB));
        stable += 1.0 - step(0.028, difference(rightA, rightB));
        stable += 1.0 - step(0.028, difference(downA, downB));
        stable += 1.0 - step(0.028, difference(upA, upB));
        if (stable >= 3.0) {
            preserved = phase < 0.5 ? centerA : centerB;
            return true;
        }
        return false;
    }
    vec2 px = 1.0 / max(sourceSize, vec2(1.0));
    vec2 dx = vec2(px.x, 0.0), dy = vec2(0.0, px.y);
    vec2 leftAt = clamp(at - dx, vec2(0.0), vec2(1.0));
    vec2 rightAt = clamp(at + dx, vec2(0.0), vec2(1.0));
    vec2 downAt = clamp(at - dy, vec2(0.0), vec2(1.0));
    vec2 upAt = clamp(at + dy, vec2(0.0), vec2(1.0));
    vec2 downLeftAt = clamp(at - dx - dy, vec2(0.0), vec2(1.0));
    vec2 downRightAt = clamp(at + dx - dy, vec2(0.0), vec2(1.0));
    vec2 upLeftAt = clamp(at - dx + dy, vec2(0.0), vec2(1.0));
    vec2 upRightAt = clamp(at + dx + dy, vec2(0.0), vec2(1.0));

    vec3 leftA = texture(before, leftAt).rgb;
    vec3 rightA = texture(before, rightAt).rgb;
    vec3 downA = texture(before, downAt).rgb;
    vec3 upA = texture(before, upAt).rgb;
    vec3 downLeftA = texture(before, downLeftAt).rgb;
    vec3 downRightA = texture(before, downRightAt).rgb;
    vec3 upLeftA = texture(before, upLeftAt).rgb;
    vec3 upRightA = texture(before, upRightAt).rgb;
    vec3 leftB = texture(after, leftAt).rgb;
    vec3 rightB = texture(after, rightAt).rgb;
    vec3 downB = texture(after, downAt).rgb;
    vec3 upB = texture(after, upAt).rgb;
    vec3 downLeftB = texture(after, downLeftAt).rgb;
    vec3 downRightB = texture(after, downRightAt).rgb;
    vec3 upLeftB = texture(after, upLeftAt).rgb;
    vec3 upRightB = texture(after, upRightAt).rgb;

    float stable = 0.0;
    stable += 1.0 - step(0.028, difference(leftA, leftB));
    stable += 1.0 - step(0.028, difference(rightA, rightB));
    stable += 1.0 - step(0.028, difference(downA, downB));
    stable += 1.0 - step(0.028, difference(upA, upB));
    stable += 1.0 - step(0.028, difference(downLeftA, downLeftB));
    stable += 1.0 - step(0.028, difference(downRightA, downRightB));
    stable += 1.0 - step(0.028, difference(upLeftA, upLeftB));
    stable += 1.0 - step(0.028, difference(upRightA, upRightB));

    float edgeA = max(max(difference(centerA, leftA), difference(centerA, rightA)),
                      max(max(difference(centerA, downA), difference(centerA, upA)),
                          max(max(difference(centerA, downLeftA), difference(centerA, downRightA)),
                              max(difference(centerA, upLeftA), difference(centerA, upRightA)))));
    float edgeB = max(max(difference(centerB, leftB), difference(centerB, rightB)),
                      max(max(difference(centerB, downB), difference(centerB, upB)),
                          max(max(difference(centerB, downLeftB), difference(centerB, downRightB)),
                              max(difference(centerB, upLeftB), difference(centerB, upRightB)))));

    // Sobel-like gradients compare the local edge orientation in screen space.
    // This catches semi-transparent HUD boundaries whose RGB changes because the
    // moving game is composited underneath them. The magnitude-ratio test rejects
    // many ordinary scene edges that merely pass through the same pixel.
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
        // Never blend two different glyph states into a doubled/blurred glyph.
        // A nearest real capture can step animated UI slightly, but it avoids
        // fabricating characters and is safer than inventing intermediate text.
        preserved = phase < 0.5 ? centerA : centerB;
        return true;
    }
    return false;
}

vec3 forecast() {
    vec3 latest = texture(after, uv).rgb;
    vec2 initial = flowAt(uv, true, quality == 1).zw;
    vec2 point = uv + phase * initial;
    if (!valid(point)) return latest;

    vec2 refined = flowAt(point, quality == 1, false).zw;
    vec2 dimensions = max(sourceSize, vec2(1.0));
    float motion = length(refined * dimensions);
    vec2 jump = (refined - initial) * dimensions;
    // A vector from the other side of an object boundary must not drive this pixel.
    vec2 limits = vec2(1.5, 4.0) + vec2(0.08, 0.14) * motion;
    float agreement = 1.0 - smoothstep(limits.x * limits.x, limits.y * limits.y, dot(jump, jump));
    if (agreement <= 0.0) return latest;
    point = uv + phase * refined;
    if (!valid(point)) return latest;

    float trust = min(texture(reliability, point).g, texture(reliability, uv).g + 0.12);
    float coverage = agreement * smoothstep(0.52, 0.88, trust);
    if (coverage <= 0.02) return latest;
    vec3 moved = texture(after, point).rgb;
    float delta = difference(latest, moved);
    vec3 preservedHud;
    float sourceMotionPx = length(initial * dimensions);
    if (screenSpaceHudGuard(uv, sourceMotionPx, delta, trust, preservedHud)) return preservedHud;
    if (delta > 0.009) {
        vec2 offset = refined * (min(3.0, phase * motion) / max(motion, 0.001));
        if (stableEdge(uv, offset, latest) || stableEdge(point, offset, moved)) return latest;
    }
    // Choose a position in the image rather than overlaying displaced silhouettes.
    if (delta > 0.13) return coverage >= 0.84 ? moved : latest;
    return coverage >= 0.99 ? moved : texture(after, mix(uv, point, coverage)).rgb;
}

void main() {
    if (motionAvailable == 0) {
        color = outputColor(nearestFrame().rgb);
        return;
    }
    if (texture(scene, uv).r > 0.5) {
        color = outputColor(predictive != 0 ? texture(after, uv).rgb : nearestFrame().rgb);
        return;
    }
    if (predictive != 0) {
        color = outputColor(forecast());
        return;
    }
    vec4 field = flowAt(uv, true, quality == 1);
    vec2 pA = uv - phase * field.xy;
    vec2 pB = uv - (1.0 - phase) * field.zw;
    if (quality == 1) {
        pA = uv - phase * flowAt(pA, quality == 1, false).xy;
        pB = uv - (1.0 - phase) * flowAt(pB, quality == 1, false).zw;
    }
    float confA = valid(pA) ? texture(reliability, pA).r : 0.0;
    float confB = valid(pB) ? texture(reliability, pB).g : 0.0;
    float wa = (1.0 - phase) * confA, wb = phase * confB;
    float support = wa + wb;
    if (support < 0.22) {
        color = outputColor(nearestFrame().rgb);
        return;
    }

    vec3 a = texture(before, pA).rgb;
    vec3 b = texture(after, pB).rgb;
    float mismatch = difference(a, b);
    float weakest = min(confA, confB);

    // Keep both fixed and animated UI in screen space when the motion field
    // is actually following the world behind the composited HUD.
    float sourceMotionPx = max(length(field.xy * sourceSize),
                              length(field.zw * sourceSize));
    vec3 preservedHud;
    if (screenSpaceHudGuard(uv, sourceMotionPx, mismatch, weakest, preservedHud)) {
        color = outputColor(preservedHud);
        return;
    }

    vec2 edgeStep = 1.0 / max(sourceSize, vec2(1.0));
    float edgeRisk = 0.0;
    float confidenceGap = abs(confA - confB);
    if (quality == 1) {
        vec2 edgeX = vec2(edgeStep.x, 0.0);
        vec2 edgeY = vec2(0.0, edgeStep.y);
        vec3 aLeft = texture(before, pA - edgeX).rgb;
        vec3 aRight = texture(before, pA + edgeX).rgb;
        vec3 aDown = texture(before, pA - edgeY).rgb;
        vec3 aUp = texture(before, pA + edgeY).rgb;
        vec3 bLeft = texture(after, pB - edgeX).rgb;
        vec3 bRight = texture(after, pB + edgeX).rgb;
        vec3 bDown = texture(after, pB - edgeY).rgb;
        vec3 bUp = texture(after, pB + edgeY).rgb;
        float edgeA = max(max(difference(a, aLeft), difference(a, aRight)),
                          max(difference(a, aDown), difference(a, aUp)));
        float edgeB = max(max(difference(b, bLeft), difference(b, bRight)),
                          max(difference(b, bDown), difference(b, bUp)));
        edgeRisk = smoothstep(0.035, 0.16, max(edgeA, edgeB));

        vec2 gradientA = vec2(hudLuma(aRight) - hudLuma(aLeft), hudLuma(aUp) - hudLuma(aDown));
        vec2 gradientB = vec2(hudLuma(bRight) - hudLuma(bLeft), hudLuma(bUp) - hudLuma(bDown));
        float alignment = dot(gradientA, gradientB);
        float gradientScale = max(length(gradientA) * length(gradientB), 0.0001);
        float normalizedAlignment = alignment / gradientScale;
        float edgeMagnitude = min(length(gradientA), length(gradientB));
        float edgeConflict = smoothstep(0.025, 0.10, edgeMagnitude);
        edgeConflict *= 1.0 - smoothstep(0.65, 0.92, normalizedAlignment);
        bool oneSidedEdgeResolve = confidenceGap > 0.24
                || (weakest > 0.68 && mismatch > 0.065);
        if (edgeConflict > 0.45 && mismatch > 0.035
                && oneSidedEdgeResolve && max(confA, confB) > 0.62) {
            color = outputColor(wb >= wa ? b : a);
            return;
        }
    } else {
        // Four diagonal neighbour reads preserve an inexpensive contour-risk
        // signal in Performance. Severe disagreements are still handled by the
        // same confidence and colour-mismatch fallbacks below.
        vec2 diagonal = edgeStep;
        vec3 a0 = texture(before, pA + vec2(-diagonal.x, -diagonal.y)).rgb;
        vec3 a1 = texture(before, pA + vec2(diagonal.x, diagonal.y)).rgb;
        vec3 b0 = texture(after, pB + vec2(-diagonal.x, diagonal.y)).rgb;
        vec3 b1 = texture(after, pB + vec2(diagonal.x, -diagonal.y)).rgb;
        float edgeA = max(difference(a, a0), difference(a, a1));
        float edgeB = max(difference(b, b0), difference(b, b1));
        edgeRisk = smoothstep(0.035, 0.16, max(edgeA, edgeB));
    }
    if (edgeRisk > 0.30 && confidenceGap > 0.62 && max(confA, confB) > 0.72) {
        color = outputColor(confA >= confB ? a : b);
        return;
    }
    float mismatchLimit = mix(0.22, 0.13, edgeRisk);
    float weakLimit = mix(0.105, 0.065, edgeRisk);
    // At high-contrast motion boundaries, even moderate disagreement is enough
    // to create a visible double contour. Prefer one real observation there.
    if (mismatch > mismatchLimit || (mismatch > weakLimit && weakest < 0.54)) {
        // Occlusions can make only one of the source samples valid.
        bool validA = confA >= 0.56, validB = confB >= 0.56;
        vec3 chosen;
        if (validA && validB) chosen = wb >= wa ? b : a;
        else if (validA || validB) chosen = validB ? b : a;
        else chosen = nearestFrame().rgb;
        color = outputColor(chosen);
        return;
    }
    float weightB = wb / support;
    float temporalBias = smoothstep(0.095, 0.28, mismatch)
            * smoothstep(0.025, 0.17, abs(wa - wb));
    // Disocclusion-aware reconstruction: when forward/backward validation says
    // one warped endpoint is unreliable, do not mix its pixels into the other
    // endpoint merely because their colours happen to be similar. Smoothly
    // transfer the reconstruction to the better-supported motion layer.
    float occlusionResolve = smoothstep(0.16, 0.48, confidenceGap)
            * (1.0 - smoothstep(0.16, 0.44, weakest));
    float temporalSide = step(wa, wb);
    float reliableSide = step(confA, confB);
    float preferredSide = mix(temporalSide, reliableSide, occlusionResolve);
    float bias = max(temporalBias, occlusionResolve);
    weightB = mix(weightB, preferredSide, bias);
    vec3 result = blend(a, b, weightB);
    float certainty = smoothstep(0.22, 0.62, support);
    if (certainty < 1.0) {
        vec3 nearest = nearestFrame().rgb;
        result = mix(nearest, result, certainty);
    }
    color = outputColor(result);
}

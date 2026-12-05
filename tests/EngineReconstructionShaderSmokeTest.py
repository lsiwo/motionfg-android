#!/usr/bin/env python3
"""Source and numerical guards for the isolated GLES bidirectional reconstruction pass."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SHADER = (ROOT / "app/assets/shaders/engine_reconstruct.frag").read_text(encoding="utf-8")
CPU_REFERENCE = (ROOT / "app/java/dev/lsiwo/motionfg/EngineBidirectionalReconstruction.java").read_text(encoding="utf-8")

for token in (
    "#version 300 es",
    "uniform sampler2D frameA;",
    "uniform sampler2D frameB;",
    "uniform sampler2D forwardFlow;",
    "uniform sampler2D backwardFlow;",
    "uniform sampler2D consistencyA;",
    "uniform sampler2D consistencyB",
    "uniform int hdr;",
    "/* COLOR_FUNCTIONS */",
    "vec3 blendWorkingColor(vec3 a, vec3 b, float weightB)",
    "fromLinearSrgb(mix(workingColor(a), workingColor(b), weightB))",
    "pqEncode(mix(workingColor(a), workingColor(b), weightB))",
    "blendWorkingColor(colorA, colorB, weightB)",
    "decodeMotion(value.rg, encoding, rangeValue)",
    "pixel - safePhase * forward.xy",
    "pixel - (1.0 - safePhase) * backward.xy",
    "forward.z * consistencyAValue",
    "backward.z * consistencyBValue",
    "sampleFrame(frameA, pixel)",
    "sampleFrame(frameB, pixel)",
    "(pixel - vec2(0.5 * safeTile)) / safeTile",
    "texture(source, uv).rgb",
):
    if token not in SHADER:
        raise SystemExit(f"FAIL: reconstruction shader missing: {token}")

for token in (
    "float sourceBx = x - (1.0f - phase) * bx;",
    "float sourceBy = y - (1.0f - phase) * by;",
    "float gx = clamp((x - 0.5f * tileSize) / tileSize",
    "float gy = clamp((y - 0.5f * tileSize) / tileSize",
):
    if token not in CPU_REFERENCE:
        raise SystemExit(f"FAIL: CPU reconstruction convention missing: {token}")

for forbidden in ("glReadPixels", "glFinish", "glClientWaitSync", "glWaitSync", "while ("):
    if forbidden in SHADER:
        raise SystemExit(f"FAIL: blocking/readback operation is forbidden: {forbidden}")

# Numerical contract mirrored from the shader: exact tile-center addressing,
# transfer-correct reliability fusion, single-direction fallback and nearest-frame fallback.
def srgb_to_linear(value):
    return value / 12.92 if value <= 0.04045 else ((value + 0.055) / 1.055) ** 2.4


def linear_to_srgb(value):
    value = max(0.0, min(1.0, value))
    return 12.92 * value if value <= 0.0031308 else 1.055 * value ** (1.0 / 2.4) - 0.055


def pq_linear(signal):
    t = max(0.0, min(1.0, signal)) ** (1.0 / 78.84375)
    return (max(t - 0.8359375, 0.0) / max(18.8515625 - 18.6875 * t, 0.0001)) ** (1.0 / 0.1593017578125)


def pq_encode(linear):
    t = max(0.0, min(1.0, linear)) ** 0.1593017578125
    return ((0.8359375 + 18.8515625 * t) / (1.0 + 18.6875 * t)) ** 78.84375


def blend_encoded(a, b, weight_b, hdr):
    if hdr:
        return pq_encode(pq_linear(a) * (1.0 - weight_b) + pq_linear(b) * weight_b)
    return linear_to_srgb(srgb_to_linear(a) * (1.0 - weight_b) + srgb_to_linear(b) * weight_b)


# The midpoint of black/white is 0.735356983 sRGB and is computed from
# the average decoded luminance, not from the average encoded code point.
def fuse(a, b, wa, wb, valid_a=True, valid_b=True, phase=0.5):
    if valid_a and valid_b and wa + wb > 0.0:
        return (a * wa + b * wb) / (wa + wb)
    if valid_a:
        return a
    if valid_b:
        return b
    return a if phase < 0.5 else b

# Flow grid samples are centered at tileSize * (index + 0.5).
for tile_size in (8, 16, 32, 64):
    for index in (0, 1, 7):
        center = tile_size * (index + 0.5)
        grid_position = (center - 0.5 * tile_size) / tile_size
        assert abs(grid_position - index) < 1e-7

assert abs(fuse(0.2, 0.6, 1.0, 1.0) - 0.4) < 1e-7
assert abs(fuse(0.2, 0.8, 1.0, 0.0, True, False) - 0.2) < 1e-7
assert abs(fuse(0.2, 0.8, 0.0, 1.0, False, True) - 0.8) < 1e-7
assert abs(fuse(0.2, 0.8, 0.0, 0.0, False, False, 0.75) - 0.8) < 1e-7
sdr_midpoint = blend_encoded(0.0, 1.0, 0.5, False)
pq_midpoint = blend_encoded(0.0, 1.0, 0.5, True)
assert abs(sdr_midpoint - 0.735356983) < 1e-6
assert abs(pq_midpoint - 0.926546704) < 1e-6, f"Unexpected PQ midpoint: {pq_midpoint:.9f}"
assert abs(blend_encoded(0.25, 0.25, 0.37, False) - 0.25) < 1e-7
assert abs(blend_encoded(0.25, 0.25, 0.37, True) - 0.25) < 1e-7

print("Engine bidirectional reconstruction shader source and transfer-correct fusion checks passed.")


# M1.4.5: confidence- and motion-edge-aware flow upsampling.
for token in (
    "float flowEdgeWeight(vec2 candidate, vec2 guide)",
    "float flowSampleWeight(vec4 value, float spatialWeight, vec2 guide)",
    "confidenceWeight = mix(0.05, 1.0, clamp(value.b, 0.0, 1.0))",
    "vec3 workingColor(vec3 color)",
    "float relativeColorDisagreement(vec3 a, vec3 b)",
    "smoothstep(0.08, 0.40, disagreement)",
    "reliabilityB *= agreement",
    "reliabilityA *= agreement",
):
    if token not in SHADER:
        raise SystemExit(f"FAIL: M1.4.5 quality guard is missing: {token}")

def local_clamp(value, low, high):
    return min(high, max(low, value))

def edge_weight(candidate, guide):
    dx, dy = candidate[0]-guide[0], candidate[1]-guide[1]
    scale = 1.5 + 0.08 * (guide[0]**2 + guide[1]**2)**0.5
    return 1.0 / (1.0 + 2.0*(dx*dx+dy*dy)/(scale*scale))

def edge_sample(vectors, confidences, fx, fy):
    # Ordering: 00, 10, 01, 11.
    nearest_x, nearest_y = (0 if fx<=0.5 else 1), (0 if fy<=0.5 else 1)
    guide = vectors[nearest_y*2+nearest_x]
    spatial=((1-fx)*(1-fy), fx*(1-fy), (1-fx)*fy, fx*fy)
    sx=sy=total=0.0
    for v,c,w0 in zip(vectors,confidences,spatial):
        w=w0*(0.05+0.95*local_clamp(c,0.0,1.0))*edge_weight(v,guide)
        sx+=v[0]*w; sy+=v[1]*w; total+=w
    return guide if total<=1.0e-5 else (sx/total,sy/total)

uniform=(3.25,-1.5)
assert all(abs(a-b)<1.0e-7 for a,b in zip(
    edge_sample((uniform,)*4,(1.0,)*4,0.37,0.61),uniform))
left,right=(0.0,0.0),(12.0,0.0)
vectors=(left,right,left,right)
near_left=edge_sample(vectors,(1.0,)*4,0.49,0.5)
near_right=edge_sample(vectors,(1.0,)*4,0.51,0.5)
assert near_left[0]<0.15,near_left
assert near_right[0]>11.7,near_right

def smoothstep01(a,b,x):
    t=local_clamp((x-a)/(b-a),0.0,1.0)
    return t*t*(3.0-2.0*t)

def color_disagreement(a,b):
    la=0.2126*a[0]+0.7152*a[1]+0.0722*a[2]
    lb=0.2126*b[0]+0.7152*b[1]+0.0722*b[2]
    chroma=sum(((a[i]-la)-(b[i]-lb))**2 for i in range(3))**0.5
    return local_clamp(max(abs(la-lb),0.5*chroma)/max(la,lb,0.02),0.0,1.0)

def confidence_gate(ra,rb,phase,agreement):
    if ra>rb*1.15: rb*=agreement
    elif rb>ra*1.15: ra*=agreement
    elif phase<0.5: rb*=agreement
    else: ra*=agreement
    return ra,rb

assert color_disagreement((0.2,0.3,0.4),(0.2,0.3,0.4))==0.0
conflict=color_disagreement((0.0,0.0,0.0),(1.0,1.0,1.0))
assert conflict==1.0
agreement=1.0-smoothstep01(0.08,0.40,conflict)
assert confidence_gate(0.9,0.7,0.75,agreement)==(0.9,0.0)
assert confidence_gate(0.8,0.8,0.25,agreement)==(0.8,0.0)
assert confidence_gate(0.8,0.8,0.75,agreement)==(0.0,0.8)
assert confidence_gate(0.8,0.8,0.5,1.0)==(0.8,0.8)
print("Engine reconstruction quality tests passed: edge-aware flow and linear-light color conflict gating.")


# Screen-space HUD protection contract. Capture contains the already-composited UI,
# so these checks validate only conservative image-space inference, not a true HUD mask.
for token in (
    "uniform int hudProtection;",
    "float hudDifference(vec3 a, vec3 b)",
    "bool screenSpaceHudGuard(vec2 pixel, float sourceMotionPx, float warpedMismatch",
    "if (hudProtection == 0 || warpedMismatch < 0.055 || confidence < 0.30)",
    "if (hudProtection == 1)",
    "if (stable >= 3.0)",
    "if (stable >= 6.0 || persistentTranslucentEdge)",
    "edgeAgreement >= 0.88 && magnitudeAgreement >= 0.35",
    "screenSpaceHudGuard(pixel, sourceMotionPx, warpedMismatch",
):
    if token not in SHADER:
        raise SystemExit(f"FAIL: screen-space HUD protection contract missing: {token}")

def hud_guard_model(level, mismatch, confidence, motion_px, center_delta,
                    cardinal_stable, diagonal_stable=0, translucent_edge=False):
    if level == 0 or mismatch < 0.055 or confidence < 0.30:
        return False
    if center_delta <= 0.012:
        return motion_px >= 0.50
    if level == 1:
        return cardinal_stable >= 3
    return cardinal_stable + diagonal_stable >= 6 or translucent_edge

assert not hud_guard_model(0, 0.20, 0.9, 5.0, 0.20, 4, 4)
assert not hud_guard_model(1, 0.20, 0.9, 5.0, 0.20, 2, 4)
assert hud_guard_model(1, 0.20, 0.9, 5.0, 0.20, 3, 0)
assert hud_guard_model(2, 0.20, 0.9, 5.0, 0.20, 4, 2)
assert hud_guard_model(2, 0.20, 0.9, 5.0, 0.20, 2, 4)
assert hud_guard_model(2, 0.20, 0.9, 5.0, 0.20, 1, 1, translucent_edge=True)
assert not hud_guard_model(2, 0.20, 0.20, 5.0, 0.20, 4, 4)
assert not hud_guard_model(2, 0.03, 0.9, 5.0, 0.20, 4, 4)
assert hud_guard_model(2, 0.20, 0.9, 5.0, 0.005, 0, 0)
assert not hud_guard_model(2, 0.20, 0.9, 0.1, 0.005, 0, 0)
print("Engine reconstruction HUD guard checks passed: fixed UI, animated glyph stability, translucent-edge fallback and quality-tier gating.")

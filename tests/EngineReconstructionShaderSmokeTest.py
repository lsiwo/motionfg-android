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
    "uniform highp sampler2D forwardFlow;",
    "uniform highp sampler2D backwardFlow;",
    "vec4 sampleFlow(highp sampler2D source",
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
    "forward.z * sampleGrid(consistencyA, sourceAPixel).r",
    "backward.z * sampleGrid(consistencyB, sourceBPixel).r",
    "sampleFrame(frameA, pixel)",
    "sampleFrame(frameB, pixel)",
    "(pixel - vec2(0.5 * safeTile)) / safeTile",
    "vec2 bounded = clamp(pixel, vec2(0.0), vec2(bounds - ivec2(1)));",
    "if (f.x == 0.0 && f.y == 0.0) return encoded00;",
    "mix(workingColor(encoded00), workingColor(encoded10), f.x)",
    "mix(workingColor(encoded01), workingColor(encoded11), f.x)",
    "vec3 linear = mix(top, bottom, f.y);",
    "return hdr == 0 ? fromLinearSrgb(linear) : pqEncode(linear);",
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


# MotionFG 2.0: spatial warp taps must be decoded before interpolation.
# Host numerical contract, not execution of GLSL or a device quality claim.
import itertools
import json
import math

sample_shader = SHADER.split("vec3 sampleFrame(", 1)[1].split("bool insideImage(", 1)[0]
assert "texture(source," not in sample_shader
assert sample_shader.count("texelFetch(source,") == 4
assert "all(equal(encoded00, encoded10))" in sample_shader

def sample_rgb(image, w, h, x, y, hdr, linear):
    x,y=local_clamp(x,0,w-1),local_clamp(y,0,h-1)
    ix,iy=math.floor(x),math.floor(y)
    jx,jy=min(ix+1,w-1),min(iy+1,h-1)
    fx,fy=x-ix,y-iy
    taps=(image[iy*w+ix],image[iy*w+jx],image[jy*w+ix],image[jy*w+jx])
    if (fx==0 and fy==0) or all(t==taps[0] for t in taps):
        return taps[0]
    weights=((1-fx)*(1-fy),fx*(1-fy),(1-fx)*fy,fx*fy)
    decode,encode=(pq_linear,pq_encode) if hdr else (srgb_to_linear,linear_to_srgb)
    if linear:
        return tuple(encode(sum(a*decode(t[c]) for a,t in zip(weights,taps))) for c in range(3))
    return tuple(sum(a*t[c] for a,t in zip(weights,taps)) for c in range(3))

for hdr in (False,True):
    decode,encode=(pq_linear,pq_encode) if hdr else (srgb_to_linear,linear_to_srgb)
    for code in (0.0,0.01,0.25,0.5,0.75,1.0):
        assert abs(decode(encode(code))-code)<1e-7
    black=(0.,0.,0.)
    white=(1.,1.,1.)
    diagonal=(black,white,white,black)
    center=sample_rgb(diagonal,2,2,.5,.5,hdr,True)
    assert all(abs(decode(v)-.5)<1e-7 for v in center)
    assert sample_rgb(diagonal,2,2,0,0,hdr,True)==black
    assert sample_rgb(diagonal,2,2,10,-10,hdr,True)==white
    constant=(.25,.51,.73)
    assert sample_rgb((constant,)*4,2,2,.27,.68,hdr,True)==constant
    assert sample_rgb((constant,),1,1,-1,2,hdr,True)==constant
    # Ground truth is a defined convex combination in physical linear light.
    # No claim about unknown true scene radiance between actual game pixels.
    levels=(0.002,0.018,0.08,.25,1.0) if not hdr else (0.00001,.001,.0203,.1,.4)
    fixtures=(
        (black,white,white,black),
        ((1.,0.,0.),(0.,1.,0.),(0.,0.,1.),(1.,1.,1.)),
        tuple(tuple(encode(levels[(i+c)%len(levels)]) for c in range(3)) for i in range(4)),
        ((.03,.21,.6),(.6,.11,.08),(.1,.8,.41),(.45,.32,.71)),
    )
    old_errors,new_errors=[],[]
    for image in fixtures:
        for fx,fy in itertools.product((.125,.25,.5,.75,.875),repeat=2):
            weights=((1-fx)*(1-fy),fx*(1-fy),(1-fx)*fy,fx*fy)
            target=tuple(sum(a*decode(t[c]) for a,t in zip(weights,image)) for c in range(3))
            old=sample_rgb(image,2,2,fx,fy,hdr,False)
            new=sample_rgb(image,2,2,fx,fy,hdr,True)
            old_errors.extend(abs(decode(v)-t) for v,t in zip(old,target))
            new_errors.extend(abs(decode(v)-t) for v,t in zip(new,target))
    old_mae=sum(old_errors)/len(old_errors)
    new_mae=sum(new_errors)/len(new_errors)
    assert old_mae>0.001 and new_mae<1e-7,(hdr,old_mae,new_mae)
    print("RGB_WARP_CONTRACT",json.dumps({"transfer":"PQ" if hdr else "sRGB",
        "positions":100,"channel_count":len(old_errors),"old_linear_mae":old_mae,
        "new_linear_mae":new_mae,"black_white_midpoint_encoded":center[0]},sort_keys=True))
print("MotionFG 2.0 RGB warp numerical contract passed: linear-light SDR/PQ, boundaries, exact samples and constant colors.")


# Consistency is built in each source frame's coordinate system.
assert "sampleGrid(consistencyA, pixel)" not in SHADER
assert "sampleGrid(consistencyB, pixel)" not in SHADER

# MotionFG 2.0 phase-correct, bounded confidence fusion.
# Mirrors the policy in shader; no claim to execute GLSL.
for token in (
    "const float minimumReliability = 1.0e-5;",
    "validA = validA && reliabilityA > minimumReliability;",
    "validB = validB && reliabilityB > minimumReliability;",
    "float weightA = (1.0 - safePhase) * reliabilityA;",
    "float temporalWeightB = safePhase * reliabilityB;",
    "float weightB = temporalWeightB / (weightA + temporalWeightB);",
    "if (weightB <= 0.0 || all(equal(a, b))) return a;",
    "if (weightB >= 1.0) return b;",
):
    assert token in SHADER, token
assert "reliabilityB / max(total, 1.0e-5)" not in SHADER

def phase_weight(ra,rb,t,agreement=1.,inside_a=True,inside_b=True):
    t=local_clamp(t,.001,.999)
    va,vb=inside_a and ra>1e-5,inside_b and rb>1e-5
    if not va and not vb:
        return None
    if not va:
        return 1.
    if not vb:
        return 0.
    ra,rb=confidence_gate(ra,rb,t,agreement)
    wa,wb=(1-t)*ra,t*rb
    assert wa+wb>0
    return wb/(wa+wb)

phases=(.25,1/3,.5,2/3,.75)
for t in phases:
    assert abs(phase_weight(.8,.8,t)-t)<1e-12
    assert phase_weight(1e-6,1e-6,t) is None
    assert phase_weight(0.,1e-6,t) is None
    assert phase_weight(.9,0.,t)==0.
    assert phase_weight(0.,.9,t)==1.
    assert phase_weight(.9,.9,t,inside_a=False)==1.
    assert phase_weight(.9,.9,t,inside_a=False,inside_b=False) is None
    assert phase_weight(.9,.6,t,0.)==0.
    assert phase_weight(.6,.9,t,0.)==1.
    assert phase_weight(.8,.8,t,0.)==(0. if t<.5 else 1.)
# Away from the deliberate equal-phase conflict tie, exchanging endpoints
# and time must complement the blend weight.
for ra,rb,agreement,t in itertools.product((.000011,.2,.6,.9),(.000011,.2,.6,.9),
                                              (0.,.25,1.),(.25,1/3,2/3,.75)):
    p=phase_weight(ra,rb,t,agreement)
    q=phase_weight(rb,ra,1-t,agreement)
    assert 0<=p<=1 and abs(p+q-1)<1e-12
# A controlled agreeing linear-light ramp (not an actual visibility scene).
# The old 50/50 equal-reliability fusion ignored phase and yielded an
# identical color at every target phase.
old_error=sum(abs(.5-t) for t in phases)/len(phases)
new_error=sum(abs(phase_weight(.8,.8,t)-t) for t in phases)/len(phases)
assert new_error<1e-12 and old_error>0
print("FG_PHASE_CONTRACT",json.dumps({"phases":list(phases),
    "old_weight_mae":old_error,"new_weight_mae":new_error,
    "reciprocal_cases":192,"minimum_reliability":1e-5},sort_keys=True))

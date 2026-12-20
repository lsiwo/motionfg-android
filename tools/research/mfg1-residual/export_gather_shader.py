#!/usr/bin/env python3
"""Export a separate, GPU-resident gather fusion research shader.

Not a live renderer or a deployment approval. The existing MFG1 splat model
is incompatible; only the separately trained pull-fusion schema is accepted.
No intermediate feature textures, CPU readback or 4096-pixel batch cap.
"""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import struct
import sys

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "tools"))
import motionfg_pull_fusion as pull

BASE = ROOT / "app/assets/shaders/engine_reconstruct.frag"
COLOR = ROOT / "app/assets/shaders/color.glsl"
# Reviewed source-space visibility sampling (1261b48); preserve the fail-closed pin.
BASE_BLOB = "f367d20a65de7361bfe7ed7ae424536ca416f239"
COLOR_BLOB = "f33c2662ced15d2a394758a0602acb94ab160a11"
SCHEMA = "motionfg-gles-pull-fusion-research-v1"


def git_blob(data):
    return hashlib.sha1(b"blob " + str(len(data)).encode("ascii") + b"\0" + data).hexdigest()


def read_pinned(path, expected):
    data = path.read_bytes()
    if git_blob(data) != expected:
        raise ValueError(f"Unreviewed source change: {path}")
    return data.decode("utf-8")


def replace_once(source, old, new):
    if source.count(old) != 1:
        raise ValueError("Unexpected reconstruction shader contract")
    return source.replace(old, new, 1)


def literal(value):
    # Round once to FP32, then emit a round-trippable GLSL float literal.
    f = struct.unpack(">f", struct.pack(">f", value))[0]
    s = format(f, ".9g")
    return s if "." in s or "e" in s else s + ".0"


def build(raw, expected_sha256, rgb_luma=False):
    if len(raw) > 65536 or hashlib.sha256(raw).hexdigest() != expected_sha256:
        raise ValueError("Gather checkpoint size or digest mismatch")
    model = json.loads(raw)
    pull.validate_model(model)
    if type(rgb_luma) is not bool:
        raise ValueError("Explicit RGB research scope required")
    base = read_pinned(BASE, BASE_BLOB)
    color = read_pinned(COLOR, COLOR_BLOB)
    source = replace_once(base, "/* COLOR_FUNCTIONS */", color)
    # Embed a small reviewed-shape checkpoint as constants; no arbitrary shader
    # snippets, no model supplied by captured input. Model values validated above.
    coefficients = [v for row in model["hidden"] for v in row]
    coefficients += model["bias"] + model["head"] + [model["offset"]]
    if len(coefficients) != 225:
        raise ValueError("Unexpected gather checkpoint shape")
    # Exact baseline for a zero residual model, useful for an A/B control.
    if all(v == 0 for v in model["head"]) and model["offset"] == 0:
        return source
    packed = coefficients + [0.0] * 3
    vectors = ",\n    ".join("vec4(" + ", ".join(literal(v) for v in packed[i:i+4]) + ")"
                            for i in range(0, 228, 4))
    helper = """// Separate pull/gather research checkpoint; never the splat MFG1.
const vec4 gatherWeights[57] = vec4[57](
    """ + vectors + """
);
float gatherWeight(int i) { return gatherWeights[i / 4][i % 4]; }
float gatherNeuralWeight(vec3 colorA, vec3 colorB, vec4 forward, vec4 backward,
        float ca, float cb, float t, float prior, float disagreement) {
    // Match the training contract conservatively: tile 8, radius 4,
    // open prior, bounded source vectors, SDR only. Outside it keep analytic.
    if (hdr != 0 || tileSize != 8 || forwardRange != 4.0 || backwardRange != 4.0
            || any(greaterThan(abs(forward.xy), vec2(4.0)))
            || any(greaterThan(abs(backward.xy), vec2(4.0)))
            || prior <= 0.000001 || prior >= 0.999999) return prior;
    """ + ("" if rgb_luma else """
    // Strict grayscale domain by default; chromatic samples remain analytic.
    if (colorA.r != colorA.g || colorA.g != colorA.b ||
            colorB.r != colorB.g || colorB.g != colorB.b) return prior;
    """) + """
    float la = clamp(luminance709(workingColor(colorA)), 0.0, 1.0);
    float lb = clamp(luminance709(workingColor(colorB)), 0.0, 1.0);
    vec4 a = vec4(la, lb, abs(la-lb), clamp(ca, 0.0, 1.0));
    vec4 b = vec4(clamp(cb, 0.0, 1.0), clamp(forward.z, 0.0, 1.0),
            clamp(backward.z, 0.0, 1.0), t);
    vec4 c = vec4(prior, clamp(length(forward.xy) / 5.656854249, 0.0, 1.0),
            clamp(length(backward.xy) / 5.656854249, 0.0, 1.0), disagreement);
    float residual = gatherWeight(224);
    for (int j = 0; j < 16; ++j) {
        int base = 12 * j;
        float z = gatherWeight(192 + j);
        for (int k = 0; k < 4; ++k) z += gatherWeight(base+k)*a[k];
        for (int k = 0; k < 4; ++k) z += gatherWeight(base+4+k)*b[k];
        for (int k = 0; k < 4; ++k) z += gatherWeight(base+8+k)*c[k];
        residual += gatherWeight(208+j)*tanh(z);
    }
    if (isnan(residual) || isinf(residual) || residual == 0.0) return prior;
    float z = clamp(log(prior/(1.0-prior)) + residual, -30.0, 30.0);
    return 1.0 / (1.0 + exp(-z));
}
"""
    source = replace_once(source, "void main() {", helper + "\nvoid main() {")
    anchor = "        float weightB = temporalWeightB / (weightA + temporalWeightB);"
    source = replace_once(source, anchor, anchor + """
        // After analytic conflict exclusion; zero/one-sided weights cannot revive.
        weightB = gatherNeuralWeight(colorA, colorB, forward, backward,
                reliabilityA, reliabilityB, safePhase, weightB, disagreement);""")
    return source


RGB_SCHEMA = "motionfg-pull-fusion-rgb-sdr-v1"


def build_rgb(raw, expected_sha256):
    """Separate RGB-trained contract. Never accept grayscale or splat weights.

    Same 12-16-1 shape and one shared linear RGB fusion weight; feature 2
    uses maximum absolute linear-channel difference, not luma difference.
    The existing analytic visibility gate and SDR bounds remain unchanged.
    """
    if len(raw) > 65536 or hashlib.sha256(raw).hexdigest() != expected_sha256:
        raise ValueError("RGB gather checkpoint size or digest mismatch")
    model = json.loads(raw)
    if not isinstance(model, dict) or model.get("schema") != RGB_SCHEMA:
        raise ValueError("Wrong RGB gather checkpoint schema")
    adapted = dict(model, schema=pull.SCHEMA)
    pull.validate_model(adapted)
    internal = json.dumps(adapted, sort_keys=True, allow_nan=False).encode()
    source = build(internal, hashlib.sha256(internal).hexdigest(), rgb_luma=True)
    if all(v == 0 for v in model["head"]) and model["offset"] == 0:
        return source
    source = replace_once(source,
        "    vec4 a = vec4(la, lb, abs(la-lb), clamp(ca, 0.0, 1.0));",
        """    vec3 channelDifference = abs(workingColor(colorA) - workingColor(colorB));
    float rgbDifference = clamp(max(channelDifference.r,
            max(channelDifference.g, channelDifference.b)), 0.0, 1.0);
    vec4 a = vec4(la, lb, rgbDifference, clamp(ca, 0.0, 1.0));""")
    return replace_once(source, "// Separate pull/gather research checkpoint; never the splat MFG1.",
        "// Separate RGB-trained SDR gather research checkpoint.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model", required=True, type=Path)
    parser.add_argument("--sha256", required=True)
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("--rgb-luma-research", action="store_true",
                        help="Explicit unqualified RGB luminance adaptation")
    args = parser.parse_args()
    if args.model.stat().st_size > 65536:
        parser.error("checkpoint too large")
    raw = args.model.read_bytes()
    shader = build(raw, args.sha256, args.rgb_luma_research)
    # Exclusive creation: never overwrite the existing runtime shader.
    args.out.mkdir(parents=True, exist_ok=True)
    fragment = args.out / "gather_reconstruct_research.frag"
    report = args.out / "manifest.json"
    if fragment.exists() or report.exists():
        parser.error("Use a fresh output directory")
    data = shader.encode("utf-8")
    with fragment.open("xb") as f:
        f.write(data)
    with report.open("x", encoding="utf-8") as f:
        json.dump({"schema": SCHEMA, "source_blob": BASE_BLOB, "color_blob": COLOR_BLOB,
                   "model_sha256": args.sha256, "model_schema": pull.SCHEMA,
                   "shader_sha256": hashlib.sha256(data).hexdigest(),
                   "rgb_luma_adaptation": args.rgb_luma_research,
                   "scope": "offline-export-only", "production_approved": False},
                  f, indent=2, allow_nan=False)
        f.write("\n")


if __name__ == "__main__":
    main()

#!/usr/bin/env python3
"""Verify the research-only MFM1 learned correspondence model and its provenance."""
from __future__ import annotations

import argparse
import hashlib
import math
from pathlib import Path
import struct
import sys

ROOT = Path(__file__).resolve().parents[1]
ASSET = ROOT / "app/src/learnedPreview/assets/research/learned_motion.mfm.hex"
EXPECTED_SHA256 = "c5335b73e36abe085eaf481b6b6f9c001578e2d901da4b6a2d2289acfeadf62f"
EXPECTED_BYTES = 4 + 97 * 8


def require(condition: bool, message: str) -> None:
    if not condition:
        raise SystemExit("FAIL: " + message)


def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--trained", type=Path,
                        help="optional freshly trained motion.mfm to compare byte-for-byte")
    args = parser.parse_args()

    encoded = ASSET.read_text(encoding="ascii").strip()
    require(len(encoded) == EXPECTED_BYTES * 2, "MFM1 hex asset has unexpected length")
    require(encoded == encoded.lower(), "MFM1 hex asset must use lowercase hexadecimal")
    try:
        raw = bytes.fromhex(encoded)
    except ValueError as error:
        raise SystemExit("FAIL: invalid MFM1 hexadecimal: " + str(error))
    require(len(raw) == EXPECTED_BYTES, "MFM1 binary size mismatch")
    require(raw[:4] == b"MFM1", "MFM1 magic mismatch")
    coefficients = struct.unpack(">97d", raw[4:])
    require(all(math.isfinite(value) and abs(value) <= 100.0
                for value in coefficients), "MFM1 coefficients violate loader bounds")
    digest = hashlib.sha256(raw).hexdigest()
    require(digest == EXPECTED_SHA256, "MFM1 pinned SHA-256 mismatch: " + digest)

    trainer = read("tools/motionfg_learned_motion.py")
    java = read("app/java/dev/lsiwo/motionfg/EngineNeuralFgFrameReference.java")
    shader = read("app/assets/shaders/engine_flow.frag")
    gl_program = read("app/java/dev/lsiwo/motionfg/GlProgram.java")
    gl_video = read("app/java/dev/lsiwo/motionfg/GlVideo.java")
    gradle = read("app/build.gradle.kts")
    catalog = read("app/java/dev/lsiwo/motionfg/EngineModelCatalog.java")
    card = read("docs/research/LEARNED_MOTION_MFM1_MODEL_CARD.ru.md")

    for token in ('SCHEMA = "motionfg-learned-correspondence-v1"',
                  "FEATURES, HIDDEN = 6, 12", "SEED = 89173",
                  "rows=train_rows(SEED,64)", "held=train_rows(SEED+1000,12)",
                  'struct.pack(">97d",*coeff)'):
        require(token in trainer, "training source contract missing: " + token)
    for token in ("static final int BYTES=4+97*8", "0x4d464d31",
                  "MessageDigest.isEqual", "Math.abs(v)>100"):
        require(token in java, "Java MFM1 loader guard missing: " + token)
    for token in ("uniform float motionWeights[97]", "j<12", "i<6",
                  "return 1.0/(1.0+exp(clamp(score,-30.0,30.0)))"):
        require(token in shader, "GLES MFM1 scoring contract missing: " + token)
    require("values.length != 97" in gl_program and "glUniform1fv" in gl_program,
            "GLES MFM1 uniform upload contract missing")
    require(EXPECTED_SHA256 in gl_video and "if (egl.mode == GlContext.SDR)" in gl_video,
            "GlVideo must pin the checkpoint and restrict learned preview to SDR")
    require('== "true"' in gradle
            and 'sourceSets.getByName("debug").assets.directories.add("src/learnedPreview/assets")' in gradle,
            "MFM1 asset must remain explicit opt-in debug-only")
    require("static EngineModelCatalog production() { return new EngineModelCatalog(true); }" in catalog,
            "research MFM1 must not silently become a production catalog pin")
    require(EXPECTED_SHA256 in card and "исследовательск" in card.lower(),
            "MFM1 model card missing pinned research-only identity")

    if args.trained is not None:
        trained = args.trained if args.trained.is_absolute() else ROOT / args.trained
        candidate = trained.read_bytes()
        require(candidate == raw, "freshly trained MFM1 differs byte-for-byte from pinned debug asset")
        print("MFM1_REPRODUCIBILITY: fresh training output matches pinned 780-byte asset byte-for-byte")

    print("LEARNED_MOTION_MODEL_CARD: MFM1, 97 finite big-endian FP64 coefficients, "
          "pinned digest, source contract and debug-only SDR boundary passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())

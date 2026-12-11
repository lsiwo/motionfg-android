#!/usr/bin/env python3
"""Dependency-free deterministic golden-frame benchmark for Motion FG."""
from __future__ import annotations

import argparse
import hashlib
import json
import math
import re
import shutil
import subprocess
import sys
import tempfile
from collections import defaultdict
from pathlib import Path
from typing import Any

SCHEMA_VERSION = 1
GENERATOR_VERSION = "motionfg-golden-v0.4"
PHASES = (0.25, 0.50, 0.75)


class BenchmarkError(Exception):
    pass


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def safe_path(root: Path, relative: str) -> Path:
    candidate = (root / relative).resolve()
    try:
        candidate.relative_to(root.resolve())
    except ValueError as exc:
        raise BenchmarkError("Manifest path escapes dataset root: " + relative) from exc
    return candidate


def write_pgm(path: Path, width: int, height: int, pixels: bytes) -> None:
    if width <= 0 or height <= 0 or len(pixels) != width * height:
        raise BenchmarkError("Invalid PGM dimensions or pixel count")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(b"P5\n" + str(width).encode("ascii") + b" "
                     + str(height).encode("ascii") + b"\n255\n" + pixels)


def read_pgm(path: Path) -> tuple[int, int, bytes]:
    raw = path.read_bytes()
    position = 0

    def token() -> str:
        nonlocal position
        while position < len(raw):
            byte = raw[position]
            if byte in b" \t\r\n":
                position += 1
                continue
            if byte == 35:
                while position < len(raw) and raw[position] not in b"\r\n":
                    position += 1
                continue
            break
        start = position
        while position < len(raw) and raw[position] not in b" \t\r\n#":
            position += 1
        if start == position:
            raise BenchmarkError("Malformed PGM header: " + str(path))
        return raw[start:position].decode("ascii")

    if token() != "P5":
        raise BenchmarkError("Only binary PGM (P5) is supported: " + str(path))
    try:
        width, height, maximum = int(token()), int(token()), int(token())
    except ValueError as exc:
        raise BenchmarkError("Malformed PGM dimensions: " + str(path)) from exc

    if position >= len(raw) or raw[position] not in b" \t\r\n":
        raise BenchmarkError("PGM header has no raster separator: " + str(path))
    if raw[position:position + 2] == b"\r\n":
        position += 2
    else:
        position += 1
    pixels = raw[position:]
    if width <= 0 or height <= 0 or maximum != 255 or len(pixels) != width * height:
        raise BenchmarkError("Unsupported or truncated PGM raster: " + str(path))
    return width, height, pixels


def texture(width: int, height: int, seed: int) -> bytes:
    output = bytearray(width * height)
    for y in range(height):
        for x in range(width):
            cell = ((x // 3) * 73 + (y // 2) * 151
                    + (x // 3) * (y // 2) * 19
                    + ((x // 3) ^ ((y // 2) * 3)) * 29 + seed * 37)
            fine = x * 17 + y * 31 + x * y * 7
            output[y * width + x] = (cell + fine) & 255
    return bytes(output)


def sample_bilinear(image: bytes, width: int, height: int, x: float, y: float) -> int:
    x = max(0.0, min(width - 1.0, x))
    y = max(0.0, min(height - 1.0, y))
    x0, y0 = int(math.floor(x)), int(math.floor(y))
    x1, y1 = min(x0 + 1, width - 1), min(y0 + 1, height - 1)
    fx, fy = x - x0, y - y0
    a, b = image[y0 * width + x0], image[y0 * width + x1]
    c, d = image[y1 * width + x0], image[y1 * width + x1]
    top = a + (b - a) * fx
    bottom = c + (d - c) * fx
    return max(0, min(255, int(round(top + (bottom - top) * fy))))


def translate(image: bytes, width: int, height: int, dx: float, dy: float) -> bytes:
    output = bytearray(width * height)
    for y in range(height):
        for x in range(width):
            output[y * width + x] = sample_bilinear(
                image, width, height, x - dx, y - dy)
    return bytes(output)



def affine_transform(image: bytes, width: int, height: int,
                     angle_radians: float, scale: float = 1.0) -> bytes:
    if scale <= 0.0:
        raise BenchmarkError("Affine scale must be positive")
    center_x, center_y = (width - 1.0) * 0.5, (height - 1.0) * 0.5
    cosine, sine = math.cos(angle_radians), math.sin(angle_radians)
    output = bytearray(width * height)
    for y in range(height):
        for x in range(width):
            rx, ry = x - center_x, y - center_y
            source_x = center_x + (cosine * rx + sine * ry) / scale
            source_y = center_y + (-sine * rx + cosine * ry) / scale
            output[y * width + x] = sample_bilinear(
                image, width, height, source_x, source_y)
    return bytes(output)

def render_scene(scene: str, width: int, height: int, seed: int,
                 motion: dict[str, Any], t: float) -> bytes:
    base = texture(width, height, seed)
    if scene in ("static", "duplicate"):
        return base
    if scene in ("translation_integer", "translation_subpixel",
                 "diagonal", "variable_interval", "long_gap"):
        return translate(base, width, height,
                         float(motion["dx"]) * t, float(motion["dy"]) * t)
    if scene == "rotation":
        return affine_transform(base, width, height,
                                float(motion["angle_radians"]) * t, 1.0)
    if scene == "scale":
        return affine_transform(base, width, height, 0.0, 1.0 + 0.18 * t)
    if scene == "motion_blur":
        samples = []
        for offset in (-0.08, -0.04, 0.0, 0.04, 0.08):
            sample_t = max(0.0, min(1.0, t + offset))
            samples.append(translate(
                base, width, height,
                float(motion["dx"]) * sample_t,
                float(motion["dy"]) * sample_t))
        return bytes(sum(sample[index] for sample in samples) // len(samples)
                     for index in range(width * height))
    if scene == "hud_over_motion":
        output = bytearray(translate(
            base, width, height, float(motion["dx"]) * t, float(motion["dy"]) * t))
        for y in range(2, 11):
            for x in range(3, min(width - 3, 25)):
                output[y * width + x] = 26 if 3 < x < 24 and 2 < y < 10 else 104
        glyphs = {
            "H": ("10001", "10001", "11111", "10001", "10001"),
            "U": ("10001", "10001", "10001", "10001", "01110"),
            "D": ("11110", "10001", "10001", "10001", "11110"),
        }
        for char_index, character in enumerate("HUD"):
            pattern = glyphs[character]
            origin_x, origin_y = 5 + char_index * 6, 4
            for glyph_y, line in enumerate(pattern):
                for glyph_x, bit in enumerate(line):
                    if bit == "1":
                        x, y = origin_x + glyph_x, origin_y + glyph_y
                        output[y * width + x] = 238
        for x in range(4, min(width - 4, 33)):
            output[(height - 5) * width + x] = 218 if x % 4 else 88
        return bytes(output)
    if scene == "transparent_particles":
        output = bytearray(translate(
            base, width, height, float(motion["dx"]) * t, float(motion["dy"]) * t))
        centers = (
            (12.0 + 22.0 * t, height * 0.36, 3.0),
            (width * 0.62 - 13.0 * t, height * 0.64, 4.0),
            (width * 0.42 + 8.0 * t, height * 0.24 + 6.0 * t, 2.5),
        )
        for center_x, center_y, radius in centers:
            for y in range(max(0, int(center_y - radius - 1)),
                           min(height, int(center_y + radius + 2))):
                for x in range(max(0, int(center_x - radius - 1)),
                               min(width, int(center_x + radius + 2))):
                    if (x - center_x) ** 2 + (y - center_y) ** 2 <= radius ** 2:
                        index = y * width + x
                        output[index] = int(round(0.56 * output[index] + 0.44 * 238))
        return bytes(output)
    if scene == "thin_foreground":
        output = bytearray(translate(base, width, height, 2.0 * t, 1.0 * t))
        left = int(round(18 + 10 * t))
        top = 8
        object_height = max(8, height - 16)
        for y in range(top, min(height, top + object_height)):
            for x in range(max(0, left), min(width, left + 2)):
                output[y * width + x] = 238 if (y + seed) % 3 else 196
        return bytes(output)
    if scene == "occlusion_foreground":
        output = bytearray(translate(base, width, height, 3.0 * t, 1.0 * t))
        left = int(round(8 + 14 * t))
        top = 14
        object_width = max(5, width // 5)
        object_height = max(7, height // 3)
        for y in range(top, min(height, top + object_height)):
            for x in range(max(0, left), min(width, left + object_width)):
                output[y * width + x] = min(
                    255, 205 + ((x * 11 + y * 7 + seed * 13) % 46))
        return bytes(output)
    if scene == "flash_with_motion":
        moved = translate(
            base, width, height,
            float(motion["dx"]) * t, float(motion["dy"]) * t)
        gain = 0.58 + 0.38 * t
        return bytes(max(0, min(255, int(round(value * gain)))) for value in moved)
    if scene == "flash":
        gain = 0.58 + 0.38 * t
        return bytes(max(0, min(255, int(round(v * gain)))) for v in base)
    if scene == "scene_cut":
        return texture(width, height, seed if t < 0.5 else seed + 17)
    raise BenchmarkError("Unknown synthetic scene: " + scene)


def write_image_record(root: Path, relative: str, width: int, height: int,
                       pixels: bytes) -> dict[str, Any]:
    path = safe_path(root, relative)
    write_pgm(path, width, height, pixels)
    return {
        "path": relative, "sha256": sha256_file(path),
        "width": width, "height": height, "format": "PGM-P5-GRAY8",
    }


def generate_dataset(root: Path, width: int = 96, height: int = 64) -> dict[str, Any]:
    if width < 24 or height < 24 or width > 2048 or height > 2048:
        raise BenchmarkError("Dimensions must be in [24, 2048]")
    if root.exists() and (not root.is_dir() or any(root.iterdir())):
        raise BenchmarkError("Output directory is not empty: " + str(root))
    root.mkdir(parents=True, exist_ok=True)

    configurations = [
        ("static", 1, {"dx": 0.0, "dy": 0.0}, 50_000_000, True, None),
        ("translation_integer", 2, {"dx": 8.0, "dy": -4.0}, 50_000_000, True, None),
        ("translation_subpixel", 3, {"dx": 5.5, "dy": -1.25}, 50_000_000, True, None),
        ("diagonal", 4, {"dx": -6.0, "dy": 5.0}, 50_000_000, True, None),
        ("rotation", 11, {"angle_radians": 0.18}, 50_000_000, True, None),
        ("scale", 12, {"scale_end": 1.18}, 50_000_000, True, None),
        ("hud_over_motion", 13, {"dx": 4.0, "dy": 1.0}, 50_000_000, True, None),
        ("transparent_particles", 14, {"dx": 2.5, "dy": 0.5}, 50_000_000, True, None),
        ("motion_blur", 15, {"dx": 7.0, "dy": 1.5}, 50_000_000, True, None),
        ("thin_foreground", 17, {"dx": 2.0, "dy": 1.0, "foreground_dx": 10.0, "foreground_dy": 0.0}, 50_000_000, True, None),
        ("occlusion_foreground", 5, {"dx": 3.0, "dy": 1.0}, 50_000_000, True, None),
        ("flash", 6, {"exposure_start": 0.58, "exposure_end": 0.96}, 50_000_000, True, None),
        ("flash_with_motion", 16, {"dx": 6.0, "dy": -2.0, "exposure_start": 0.58, "exposure_end": 0.96}, 50_000_000, True, None),
        ("scene_cut", 7, {"cut": True}, 50_000_000, False, "scene_cut"),
        ("duplicate", 8, {"dx": 0.0, "dy": 0.0}, 50_000_000, True, None),
        ("long_gap", 9, {"dx": 18.0, "dy": -9.0}, 360_000_000, False, "source_gap_exceeded"),
        ("variable_interval", 10, {"dx": 4.0, "dy": 3.0}, 37_500_000, True, None),
    ]

    sequences = []
    for index, (scene, seed, motion, interval_ns, synthesize, fallback_reason) in enumerate(configurations):
        sequence_id = scene
        pair_id = "pair_0"
        t_a_ns = 1_000_000_000 + index * 1_000_000_000
        t_b_ns = t_a_ns + interval_ns
        source_a = write_image_record(
            root, sequence_id + "/source_a.pgm", width, height,
            render_scene(scene, width, height, seed, motion, 0.0))
        source_b = write_image_record(
            root, sequence_id + "/source_b.pgm", width, height,
            render_scene(scene, width, height, seed, motion, 1.0))

        phase_records = []
        if synthesize:
            for phase in PHASES:
                suffix = int(round(phase * 100))
                reference = write_image_record(
                    root, sequence_id + "/reference_p" + str(suffix).zfill(2) + ".pgm",
                    width, height, render_scene(scene, width, height, seed, motion, phase))
                phase_records.append({
                    "phase": phase,
                    "timestamp_ns": t_a_ns + int(round(interval_ns * phase)),
                    "reference": reference,
                    "candidate_path": sequence_id + "/" + pair_id
                                      + "/phase_" + str(suffix).zfill(3) + ".pgm",
                })

        sequences.append({
            "sequence_id": sequence_id, "scene": scene, "seed": seed,
            "pair_id": pair_id, "width": width, "height": height,
            "source_a": dict(source_a, timestamp_ns=t_a_ns, frame_id=sequence_id + "_a"),
            "source_b": dict(source_b, timestamp_ns=t_b_ns, frame_id=sequence_id + "_b"),
            "source_interval_ns": interval_ns, "ground_truth": motion,
            "expected": {"synthesize": synthesize, "fallback_reason": fallback_reason},
            "phases": phase_records,
        })

    manifest = {
        "schema_version": SCHEMA_VERSION, "generator_version": GENERATOR_VERSION,
        "pixel_format": "GRAY8", "transfer_function": "linear_synthetic",
        "width": width, "height": height, "phase_samples": list(PHASES),
        "sequences": sequences,
    }
    (root / "manifest.json").write_text(
        json.dumps(manifest, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    return manifest


def load_and_verify_dataset(root: Path) -> dict[str, Any]:
    manifest_path = root / "manifest.json"
    if not manifest_path.is_file():
        raise BenchmarkError("Dataset manifest.json was not found")
    try:
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise BenchmarkError("Could not parse dataset manifest") from exc
    if manifest.get("schema_version") != SCHEMA_VERSION:
        raise BenchmarkError("Unsupported dataset schema version")
    sequences = manifest.get("sequences")
    if not isinstance(sequences, list) or not sequences:
        raise BenchmarkError("Dataset must contain at least one sequence")

    for sequence in sequences:
        width, height = int(sequence["width"]), int(sequence["height"])
        records = [sequence["source_a"], sequence["source_b"]]
        records.extend(item["reference"] for item in sequence.get("phases", []))
        for record in records:
            path = safe_path(root, record["path"])
            if not path.is_file():
                raise BenchmarkError("Dataset image is missing: " + record["path"])
            if sha256_file(path) != record["sha256"]:
                raise BenchmarkError("SHA-256 mismatch: " + record["path"])
            image_width, image_height, _ = read_pgm(path)
            if (image_width, image_height) != (width, height):
                raise BenchmarkError("Image geometry mismatch: " + record["path"])
    return manifest


def candidate_frame(mode: str, source_a: bytes, source_b: bytes, phase: float) -> bytes:
    if len(source_a) != len(source_b):
        raise BenchmarkError("Candidate input images have different sizes")
    if mode == "nearest":
        return source_a if phase < 0.5 else source_b
    if mode == "blend":
        return bytes(max(0, min(255, int(round(a * (1.0 - phase) + b * phase))))
                     for a, b in zip(source_a, source_b))
    raise BenchmarkError("Unknown baseline candidate mode: " + mode)


def render_baseline(root: Path, output: Path, mode: str) -> int:
    manifest = load_and_verify_dataset(root)
    count = 0
    for sequence in manifest["sequences"]:
        if not sequence["expected"]["synthesize"]:
            continue
        _, _, source_a = read_pgm(safe_path(root, sequence["source_a"]["path"]))
        _, _, source_b = read_pgm(safe_path(root, sequence["source_b"]["path"]))
        for phase in sequence["phases"]:
            pixels = candidate_frame(mode, source_a, source_b, float(phase["phase"]))
            write_pgm(output / phase["candidate_path"], sequence["width"],
                      sequence["height"], pixels)
            count += 1
    return count



def _inside_circle(x: float, y: float,
                    center_x: float, center_y: float, radius: float) -> bool:
    return (x - center_x) ** 2 + (y - center_y) ** 2 <= radius ** 2


def _particle_centers(width: int, height: int, t: float) -> tuple[tuple[float, float, float], ...]:
    return (
        (12.0 + 22.0 * t, height * 0.36, 3.0),
        (width * 0.62 - 13.0 * t, height * 0.64, 4.0),
        (width * 0.42 + 8.0 * t, height * 0.24 + 6.0 * t, 2.5),
    )


def _hud_pixel(x: float, y: float, width: int, height: int) -> bool:
    # Matches the fixed screen-space overlay primitives in render_scene().
    if 3 <= x < min(width - 3, 25) and 2 <= y < 11:
        return True
    if y == height - 5 and 4 <= x < min(width - 4, 33):
        return True
    return False


def analytic_flow_pixel_target(sequence: dict[str, Any],
                               x: float, y: float) -> tuple[float, float, int] | None:
    """Pixel-wise previous-to-current flow and validity region from scene transforms.

    Region 0 is background/global motion; region 1 is independently moving
    foreground. None denotes disocclusion, composited layers, or invalid borders.
    """
    scene = sequence["scene"]
    motion = sequence["ground_truth"]
    width, height = int(sequence["width"]), int(sequence["height"])

    if scene in ("static", "duplicate", "flash"):
        dx, dy, region = 0.0, 0.0, 0
    elif scene in ("translation_integer", "translation_subpixel", "diagonal",
                   "variable_interval", "flash_with_motion"):
        dx, dy, region = float(motion["dx"]), float(motion["dy"]), 0
    elif scene == "rotation":
        angle = float(motion["angle_radians"])
        cosine, sine = math.cos(angle), math.sin(angle)
        center_x, center_y = (width - 1.0) * 0.5, (height - 1.0) * 0.5
        rx, ry = x - center_x, y - center_y
        mapped_x = center_x + cosine * rx - sine * ry
        mapped_y = center_y + sine * rx + cosine * ry
        dx, dy, region = mapped_x - x, mapped_y - y, 0
    elif scene == "scale":
        scale = float(motion["scale_end"])
        center_x, center_y = (width - 1.0) * 0.5, (height - 1.0) * 0.5
        dx = center_x + scale * (x - center_x) - x
        dy = center_y + scale * (y - center_y) - y
        region = 0
    elif scene == "thin_foreground":
        top = 8.0
        object_height = max(8, height - 16)
        in_foreground_a = (18.0 <= x < 20.0
                           and top <= y < top + object_height)
        if in_foreground_a:
            dx, dy, region = 10.0, 0.0, 1
        else:
            dx, dy, region = 2.0, 1.0, 0
    elif scene == "occlusion_foreground":
        top = 14
        object_width = max(5, width // 5)
        object_height = max(7, height // 3)
        left_a, left_b = 8.0, 22.0
        in_foreground_a = (left_a <= x < left_a + object_width
                           and top <= y < top + object_height)
        if in_foreground_a:
            dx, dy, region = 14.0, 0.0, 1
        else:
            dx, dy, region = 3.0, 1.0, 0
    elif scene == "hud_over_motion":
        dx, dy, region = float(motion["dx"]), float(motion["dy"]), 0
        if _hud_pixel(x, y, width, height):
            return None
    elif scene == "transparent_particles":
        dx, dy, region = float(motion["dx"]), float(motion["dy"]), 0
        if any(_inside_circle(x, y, *particle)
               for particle in _particle_centers(width, height, 0.0)):
            return None
    else:
        # Motion blur, scene cuts and long gaps have no single valid flow field.
        return None

    mapped_x, mapped_y = x + dx, y + dy
    if (mapped_x < 0.0 or mapped_y < 0.0
            or mapped_x >= width - 1.0 or mapped_y >= height - 1.0):
        return None

    if scene == "thin_foreground":
        left_b = 28.0
        top = 8.0
        object_height = max(8, height - 16)
        mapped_in_foreground_b = (left_b <= mapped_x < left_b + 2.0
                                  and top <= mapped_y < top + object_height)
        if region == 0 and mapped_in_foreground_b:
            return None
        if region == 1 and not mapped_in_foreground_b:
            return None

    if scene == "occlusion_foreground":
        top = 14
        object_width = max(5, width // 5)
        object_height = max(7, height // 3)
        left_b = 22.0
        mapped_in_foreground_b = (left_b <= mapped_x < left_b + object_width
                                  and top <= mapped_y < top + object_height)
        if region == 0 and mapped_in_foreground_b:
            return None
        if region == 1 and not mapped_in_foreground_b:
            return None

    if scene == "hud_over_motion" and _hud_pixel(mapped_x, mapped_y, width, height):
        return None

    if scene == "transparent_particles":
        if any(_inside_circle(mapped_x, mapped_y, *particle)
               for particle in _particle_centers(width, height, 1.0)):
            return None

    return dx, dy, region


def attach_analytic_flow_metrics(sequence: dict[str, Any],
                                 diagnostic: dict[str, Any],
                                 tile_size: int) -> None:
    """Score tile flow against a deterministic per-pixel transform/layer mask.

    A tile is scored only when at least 75% of its pixels have valid ground truth
    and at least 90% of valid pixels belong to one motion region. This excludes
    mixed foreground/background boundaries and disocclusions rather than
    incorrectly treating them as one global vector.
    """
    tiles = diagnostic.get("forward_tiles")
    if not isinstance(tiles, list):
        raise BenchmarkError("CPU flow diagnostics are missing per-tile vectors")
    width, height = int(sequence["width"]), int(sequence["height"])
    grid_width = (width + tile_size - 1) // tile_size
    grid_height = (height + tile_size - 1) // tile_size
    if len(tiles) != grid_width * grid_height:
        raise BenchmarkError("Per-tile flow count does not match the manifest geometry")

    pixel_targets: list[list[tuple[float, float, int] | None]] = []
    valid_pixel_count = 0
    for y in range(height):
        row = []
        for x in range(width):
            target = analytic_flow_pixel_target(sequence, float(x), float(y))
            row.append(target)
            if target is not None:
                valid_pixel_count += 1
        pixel_targets.append(row)

    samples: list[tuple[float, float, float, float]] = []
    ambiguous_tiles = 0
    for tile_index, item in enumerate(tiles):
        if not isinstance(item, list) or len(item) != 7:
            raise BenchmarkError("Malformed per-tile flow diagnostic")
        x, y, actual_dx, actual_dy, confidence, best_cost, second_best_cost = (
            float(value) for value in item)
        values = (x, y, actual_dx, actual_dy, confidence, best_cost, second_best_cost)
        if not all(math.isfinite(value) for value in values):
            raise BenchmarkError("Per-tile flow diagnostic contains a non-finite value")
        if not (0.0 <= confidence <= 1.0 and 0.0 <= best_cost <= 1.0
                and 0.0 <= second_best_cost <= 1.0):
            raise BenchmarkError("Per-tile confidence/cost is outside its normalized range")

        column, row_index = tile_index % grid_width, tile_index // grid_width
        left, top = column * tile_size, row_index * tile_size
        right, bottom = min(width, left + tile_size), min(height, top + tile_size)
        tile_area = (right - left) * (bottom - top)
        region_samples: dict[int, list[tuple[float, float]]] = {}
        for py in range(top, bottom):
            for px in range(left, right):
                target = pixel_targets[py][px]
                if target is None:
                    continue
                dx, dy, region = target
                region_samples.setdefault(region, []).append((dx, dy))

        valid_count = sum(len(values) for values in region_samples.values())
        if valid_count < math.ceil(tile_area * 0.75) or not region_samples:
            ambiguous_tiles += 1
            continue
        dominant_region, dominant_values = max(
            region_samples.items(), key=lambda entry: len(entry[1]))
        if len(dominant_values) < math.ceil(valid_count * 0.90):
            ambiguous_tiles += 1
            continue

        expected_dx = sum(value[0] for value in dominant_values) / len(dominant_values)
        expected_dy = sum(value[1] for value in dominant_values) / len(dominant_values)
        error = math.hypot(actual_dx - expected_dx, actual_dy - expected_dy)
        samples.append((error, confidence, best_cost, second_best_cost))

    # Measure how the runtime's bilinear tile-grid sampling smears vectors
    # across independently moving regions. This is a diagnostic only: it does
    # not feed ground truth into the candidate algorithm.
    def sample_tile_component(component: int, x: float, y: float) -> float:
        gx = max(0.0, min(grid_width - 1.0, (x - 0.5 * tile_size) / tile_size))
        gy = max(0.0, min(grid_height - 1.0, (y - 0.5 * tile_size) / tile_size))
        x0, y0 = int(math.floor(gx)), int(math.floor(gy))
        x1, y1 = min(x0 + 1, grid_width - 1), min(y0 + 1, grid_height - 1)
        tx, ty = gx - x0, gy - y0
        def value(column: int, row: int) -> float:
            return float(tiles[row * grid_width + column][component])
        top = value(x0, y0) + (value(x1, y0) - value(x0, y0)) * tx
        bottom = value(x0, y1) + (value(x1, y1) - value(x0, y1)) * tx
        return top + (bottom - top) * ty

    interpolation_errors: dict[str, list[float]] = {
        "all": [], "motion_boundary": [], "validity_boundary": [],
        "region_interior": []}
    for py in range(height):
        for px in range(width):
            target = pixel_targets[py][px]
            if target is None:
                continue
            actual_dx = sample_tile_component(2, float(px), float(py))
            actual_dy = sample_tile_component(3, float(px), float(py))
            error = math.hypot(actual_dx - target[0], actual_dy - target[1])
            interpolation_errors["all"].append(error)
            motion_boundary = False
            validity_boundary = False
            for ny in range(max(0, py - 1), min(height, py + 2)):
                for nx in range(max(0, px - 1), min(width, px + 2)):
                    if nx == px and ny == py:
                        continue
                    neighbor = pixel_targets[ny][nx]
                    if neighbor is None:
                        validity_boundary = True
                    elif neighbor[2] != target[2]:
                        motion_boundary = True
                if motion_boundary:
                    break
            if motion_boundary:
                interpolation_errors["motion_boundary"].append(error)
            elif validity_boundary:
                interpolation_errors["validity_boundary"].append(error)
            else:
                interpolation_errors["region_interior"].append(error)

    def error_summary(values: list[float]) -> dict[str, Any]:
        ordered = sorted(values)
        return {
            "pixel_count": len(values),
            "mean_epe_px": sum(values) / len(values) if values else None,
            "p95_epe_px": (ordered[min(len(ordered) - 1,
                int(math.ceil(len(ordered) * 0.95)) - 1)] if ordered else None),
        }

    # Controlled offline ablation. Candidate selection sees only runtime-like
    # tile vectors, confidence and matching costs; analytic pixel targets are
    # consulted exclusively below for scoring.
    ablation: dict[str, dict[str, Any]] = {}
    categories = ("all_valid_pixels", "motion_boundary_pixels",
                  "validity_boundary_pixels", "region_interior_pixels")
    for mode in ("bilinear", "confidence_weighted",
                 "consistency_reject", "nearest_valid_region"):
        errors_by_category: dict[str, list[float]] = {key: [] for key in categories}
        eligible_by_category = {key: 0 for key in categories}
        fallback_by_category = {key: 0 for key in categories}
        fallback_count = 0
        for py in range(height):
            for px in range(width):
                target = pixel_targets[py][px]
                pixel_category = None
                if target is not None:
                    eligible_by_category["all_valid_pixels"] += 1
                    motion_boundary = False
                    validity_boundary = False
                    for ny in range(max(0, py-1), min(height, py+2)):
                        for nx in range(max(0, px-1), min(width, px+2)):
                            if nx == px and ny == py:
                                continue
                            neighbor = pixel_targets[ny][nx]
                            if neighbor is None:
                                validity_boundary = True
                            elif neighbor[2] != target[2]:
                                motion_boundary = True
                        if motion_boundary:
                            break
                    if motion_boundary:
                        pixel_category = "motion_boundary_pixels"
                    elif validity_boundary:
                        pixel_category = "validity_boundary_pixels"
                    else:
                        pixel_category = "region_interior_pixels"
                    eligible_by_category[pixel_category] += 1
                gx = max(0.0, min(grid_width - 1.0,
                    (float(px) - 0.5 * tile_size) / tile_size))
                gy = max(0.0, min(grid_height - 1.0,
                    (float(py) - 0.5 * tile_size) / tile_size))
                x0, y0 = int(math.floor(gx)), int(math.floor(gy))
                x1, y1 = min(x0 + 1, grid_width - 1), min(y0 + 1, grid_height - 1)
                tx, ty = gx - x0, gy - y0
                corners = ((x0, y0, (1.0-tx)*(1.0-ty)),
                           (x1, y0, tx*(1.0-ty)),
                           (x0, y1, (1.0-tx)*ty),
                           (x1, y1, tx*ty))
                # Deduplicate clamped corner indices on image edges.
                unique: dict[tuple[int, int], float] = {}
                for cx, cy, spatial in corners:
                    unique[(cx, cy)] = unique.get((cx, cy), 0.0) + spatial
                candidates = []
                for (cx, cy), spatial in unique.items():
                    item = tiles[cy * grid_width + cx]
                    dx, dy = float(item[2]), float(item[3])
                    confidence = max(0.0, min(1.0, float(item[4])))
                    best_cost = max(0.0, min(1.0, float(item[5])))
                    second_cost = max(0.0, min(1.0, float(item[6])))
                    margin = max(0.01, second_cost - best_cost)
                    reliability = max(0.001, confidence) * max(0.01, 1.0-best_cost) * margin
                    candidates.append({
                        "dx": dx, "dy": dy, "spatial": spatial,
                        "weight": spatial * reliability,
                        "confidence": confidence, "best_cost": best_cost,
                        "distance": math.hypot((cx * tile_size + 0.5 * tile_size) - px,
                                               (cy * tile_size + 0.5 * tile_size) - py),
                    })
                if mode == "bilinear":
                    selected = candidates
                    weights = [item["spatial"] for item in selected]
                elif mode == "confidence_weighted":
                    selected = candidates
                    weights = [item["weight"] for item in selected]
                else:
                    # Select a weighted medoid from observed vectors, then
                    # reject neighbors inconsistent with that local motion.
                    medoid = min(candidates, key=lambda candidate: sum(
                        other["weight"] * math.hypot(
                            candidate["dx"] - other["dx"],
                            candidate["dy"] - other["dy"])
                        for other in candidates))
                    selected = [item for item in candidates
                                if math.hypot(item["dx"] - medoid["dx"],
                                              item["dy"] - medoid["dy"]) <= 2.5]
                    if not selected:
                        selected = [medoid]
                    if mode == "consistency_reject":
                        weights = [item["weight"] for item in selected]
                    else:
                        # Nearest reliable vector avoids blending across a
                        # detected local motion discontinuity.
                        selected = [max(selected, key=lambda item: (
                            item["confidence"] * max(0.01, 1.0-item["best_cost"]),
                            -item["distance"]))]
                        weights = [1.0]
                weight_sum = sum(weights)
                if (not selected or weight_sum <= 1e-12
                        or (mode != "bilinear" and max(
                            item["confidence"] for item in selected) < 0.05)):
                    fallback_count += 1
                    if pixel_category is not None:
                        fallback_by_category["all_valid_pixels"] += 1
                        fallback_by_category[pixel_category] += 1
                    continue
                estimate_dx = sum(item["dx"] * weight for item, weight
                                  in zip(selected, weights)) / weight_sum
                estimate_dy = sum(item["dy"] * weight for item, weight
                                  in zip(selected, weights)) / weight_sum
                if target is None:
                    continue
                error = math.hypot(estimate_dx - target[0], estimate_dy - target[1])
                errors_by_category["all_valid_pixels"].append(error)
                errors_by_category[pixel_category].append(error)
        ablation[mode] = {
            key: error_summary(values) for key, values in errors_by_category.items()
        }
        ablation[mode]["genuine_frame_fallback_rate"] = (
            fallback_count / float(width * height))
        ablation[mode]["genuine_frame_fallback_pixels"] = fallback_count
        ablation[mode]["category_coverage"] = {
            key: {
                "eligible_pixels": eligible_by_category[key],
                "reconstructed_pixels": len(errors_by_category[key]),
                "genuine_frame_fallback_pixels": fallback_by_category[key],
                "reconstruction_coverage": (
                    len(errors_by_category[key]) / eligible_by_category[key]
                    if eligible_by_category[key] else None),
                "genuine_frame_fallback_rate": (
                    fallback_by_category[key] / eligible_by_category[key]
                    if eligible_by_category[key] else None),
            }
            for key in categories
        }

    diagnostic["edge_aware_sampling_ablation"] = {
        "methods": ablation,
        "selection_inputs": ["tile_dx_dy", "tile_confidence",
                             "best_matching_cost", "second_best_matching_cost"],
        "ground_truth_usage": "analytic per-pixel masks are used only for evaluation, never candidate selection",
        "fallback_semantics": "fallback pixels use the genuine source frame; this offline diagnostic does not render a replacement image",
        "thresholds": {"motion_vector_consistency_px": 2.5, "minimum_confidence": 0.05},
        "interpretation": "synthetic offline flow EPE and fallback-rate ablation; not device latency or perceptual ghosting measurement",
    }

    diagnostic["pixel_flow_interpolation"] = {
        "sampling": "bilinear interpolation of the reported tile-centred forward vectors",
        "all_valid_pixels": error_summary(interpolation_errors["all"]),
        "motion_boundary_pixels": error_summary(interpolation_errors["motion_boundary"]),
        "validity_boundary_pixels": error_summary(interpolation_errors["validity_boundary"]),
        "region_interior_pixels": error_summary(interpolation_errors["region_interior"]),
        "interpretation": "offline synthetic flow-field diagnostic; boundary leakage is not a device or perceptual measurement",
    }

    errors = [sample[0] for sample in samples]
    confident_errors = [sample[0] for sample in samples if sample[1] > 0.0]
    ground_truth = {
        "valid_pixel_count": valid_pixel_count,
        "valid_tile_count": len(samples),
        "ambiguous_or_occluded_tile_count": ambiguous_tiles,
        "mean_epe_px": sum(errors) / len(errors) if errors else None,
        "confident_tile_count": len(confident_errors),
        "mean_confident_epe_px": (sum(confident_errors) / len(confident_errors)
                                  if confident_errors else None),
        "scope": "per-pixel analytic transform and layer-validity mask; homogeneous tiles only",
    }
    diagnostic["analytic_flow_ground_truth"] = ground_truth
    diagnostic["pixel_flow_ground_truth"] = {
        "valid_pixel_count": valid_pixel_count,
        "valid_tile_count": len(samples),
        "ambiguous_or_occluded_tile_count": ambiguous_tiles,
        "mask_policy": ">=75% valid pixels and >=90% dominant motion region per tile",
        "scope": "deterministic per-pixel previous-to-current displacement; not a learned or device flow map",
    }

    # Descriptive empirical calibration only; confidence is not a probability.
    confidence_bins = []
    for lower, upper in ((0.0, 0.2), (0.2, 0.4), (0.4, 0.6),
                         (0.6, 0.8), (0.8, 1.000001)):
        selected = [sample for sample in samples if lower <= sample[1] < upper]
        confidence_bins.append({
            "lower": lower,
            "upper": min(1.0, upper),
            "tile_count": len(selected),
            "mean_epe_px": (sum(sample[0] for sample in selected) / len(selected)
                            if selected else None),
            "mean_best_cost": (sum(sample[2] for sample in selected) / len(selected)
                               if selected else None),
            "mean_second_best_cost": (sum(sample[3] for sample in selected) / len(selected)
                                      if selected else None),
        })
    diagnostic["confidence_calibration"] = {
        "bins": confidence_bins,
        "interpretation": "empirical mean EPE and matching costs by confidence bin; not a calibrated probability",
    }


def render_cpu_reference(root: Path, output: Path, tile_size: int = 8,
                          patch_radius: int = 3, max_displacement: int = 32,
                          photometric_mode: str = "none",
                          reconstruction_mode: str = "reference",
                          flow_mode: str = "reference") -> int:
    manifest = load_and_verify_dataset(root)
    if flow_mode not in ("reference", "correlation", "correlation-shortlist", "correlation-fractional"):
        raise BenchmarkError("Unsupported flow mode: " + flow_mode)
    if reconstruction_mode not in ("reference", "edge-aware-sdr", "edge-inverse-sdr", "edge-cycle-sdr", "edge-local-sdr") and not re.fullmatch(r"edge-ablation-[01]{3}", reconstruction_mode):
        raise BenchmarkError("Unsupported reconstruction mode: " + reconstruction_mode)
    if photometric_mode not in ("none", "auto-mean-std", "auto-mean-gain"):
        raise BenchmarkError("Unsupported photometric mode: " + photometric_mode)
    if output.exists() and (not output.is_dir() or any(output.iterdir())):
        raise BenchmarkError("CPU reference output directory is not empty: " + str(output))
    javac = shutil.which("javac")
    java = shutil.which("java")
    if not javac or not java:
        raise BenchmarkError("The CPU reference candidate requires JDK tools javac and java")

    project_root = Path(__file__).resolve().parents[1]
    source_paths = [
        project_root / "app/java/dev/lsiwo/motionfg/ReferenceMotionSolver.java",
        project_root / "app/java/dev/lsiwo/motionfg/EngineFlowConsistency.java",
        project_root / "app/java/dev/lsiwo/motionfg/EngineBidirectionalReconstruction.java",
        project_root / "tools/MotionFGBenchmarkCpuReference.java",
        project_root / "tools/MotionFGBenchmarkEdgeReconstruction.java",
        project_root / "tools/MotionFGBenchmarkCorrelationFlow.java",
    ]
    for source in source_paths:
        if not source.is_file():
            raise BenchmarkError("CPU reference source is missing: " + str(source))

    sequences = [item for item in manifest["sequences"] if item["expected"]["synthesize"]]
    if not sequences:
        raise BenchmarkError("Dataset has no synthesis-eligible sequences")

    with tempfile.TemporaryDirectory(prefix="motionfg-cpu-reference-") as temporary:
        classes = Path(temporary) / "classes"
        classes.mkdir(parents=True, exist_ok=True)
        compile_command = [javac, "-encoding", "UTF-8", "-d", str(classes)]
        compile_command.extend(str(source) for source in source_paths)
        compiled = subprocess.run(
            compile_command, cwd=project_root, text=True,
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
            timeout=120, check=False,
        )
        if compiled.returncode != 0:
            raise BenchmarkError("Could not compile MotionFG CPU reference adapter:\n" + compiled.stdout)

        command = [
            java, "-cp", str(classes), "dev.lsiwo.motionfg.MotionFGBenchmarkCpuReference",
            str(root.resolve()), str(output.resolve()),
            str(tile_size), str(patch_radius), str(max_displacement),
            photometric_mode, reconstruction_mode, flow_mode, str(len(sequences)),
        ]
        expected_frames = 0
        for sequence in sequences:
            ground_truth = sequence.get("ground_truth", {})
            # Only these scenes have one known global translation for all pixels.
            # Occlusion/HUD/particles and affine camera scenes need pixel-level flow GT.
            if sequence["scene"] not in {
                "static", "duplicate", "translation_integer", "translation_subpixel",
                "diagonal", "variable_interval", "flash_with_motion"
            }:
                ground_truth = {}
            command.extend([
                str(sequence["width"]), str(sequence["height"]),
                sequence["sequence_id"],
                sequence["source_a"]["path"], sequence["source_b"]["path"],
                str(len(sequence["phases"])),
                str(ground_truth["dx"]) if "dx" in ground_truth else "none",
                str(ground_truth["dy"]) if "dy" in ground_truth else "none",
            ])
            for phase in sequence["phases"]:
                command.extend([str(phase["phase"]), phase["candidate_path"]])
                expected_frames += 1

        rendered = subprocess.run(
            command, cwd=project_root, text=True,
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
            timeout=180, check=False,
        )
        if rendered.returncode != 0:
            raise BenchmarkError("MotionFG CPU reference candidate failed:\n" + rendered.stdout)
        if "CPU reference candidate rendered " + str(expected_frames) + " frames" not in rendered.stdout:
            raise BenchmarkError("CPU reference adapter did not render the expected frame count:\n" + rendered.stdout)
        normalized_match = re.search(r"normalized_pairs=(\d+)", rendered.stdout)
        if not normalized_match:
            raise BenchmarkError("CPU reference adapter did not report normalized-pair accounting:\n" + rendered.stdout)
        normalized_pairs = int(normalized_match.group(1))
        work_match = re.search(r"flow_ns=(\d+); sparse_samples=(\d+); full_samples=(\d+)", rendered.stdout)
        if not work_match:
            raise BenchmarkError("Missing flow work accounting:\n" + rendered.stdout)
        flow_elapsed, sparse_samples, full_samples = map(int, work_match.groups())
        if flow_mode != "reference" and full_samples < 1:
            raise BenchmarkError("Correlation flow did not account for exact patch samples")
        if flow_mode == "correlation-shortlist" and sparse_samples < 1:
            raise BenchmarkError("Shortlist flow did not account for sparse patch samples")
        if flow_mode in ("correlation", "correlation-fractional") and sparse_samples != 0:
            raise BenchmarkError("Exhaustive control must not use sparse screening")
        if photometric_mode == "auto-mean-std" and normalized_pairs < 1:
            raise BenchmarkError("Photometric normalization experiment did not activate on any synthetic pair")
        diagnostics_path = output / "flow-diagnostics.json"
        if not diagnostics_path.is_file():
            raise BenchmarkError("CPU reference adapter did not write flow-diagnostics.json")
        try:
            flow_diagnostics = json.loads(diagnostics_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            raise BenchmarkError("Could not parse CPU flow diagnostics") from exc
        diagnostic_sequences = flow_diagnostics.get("sequences")
        if not isinstance(diagnostic_sequences, list) or len(diagnostic_sequences) != len(sequences):
            raise BenchmarkError("Flow diagnostics sequence count does not match the dataset")
        sequence_by_id = {item["sequence_id"]: item for item in sequences}
        for diagnostic in diagnostic_sequences:
            sequence = sequence_by_id.get(diagnostic.get("sequence_id"))
            if sequence is None:
                raise BenchmarkError("Flow diagnostics contain an unknown sequence ID")
            attach_analytic_flow_metrics(sequence, diagnostic, tile_size)
        metadata = {
            "candidate": "motionfg-cpu-reference",
            "flow_diagnostics": diagnostic_sequences,
            "photometric_mode": photometric_mode,
            "reconstruction_mode": reconstruction_mode,
            "flow_mode": flow_mode,
            "matching_cost_semantics": "normalized-absolute-difference" if flow_mode == "reference" else "half-one-minus-normalized-correlation",
            "flow_work": {
                "host_flow_elapsed_ns": flow_elapsed,
                "sparse_patch_samples": sparse_samples if flow_mode != "reference" else None,
                "full_patch_samples": full_samples if flow_mode != "reference" else None,
                "total_patch_samples": sparse_samples + full_samples if flow_mode != "reference" else None,
            },
            "normalized_pairs": normalized_pairs,
            "eligible_pairs": len(sequences),
            "flow_tile_size": tile_size,
            "flow_patch_radius": patch_radius,
            "flow_max_displacement_px": max_displacement,
            "global_mean_shift_threshold": 0.12 if photometric_mode in ("auto-mean-std", "auto-mean-gain") else None,
            "note": "Offline CPU comparison; reconstruction uses original source frames. Edge-aware SDR is a shader-oriented approximation, not actual GLES output. No candidate is promoted to production.",
        }
        output.mkdir(parents=True, exist_ok=True)
        (output / "candidate-metadata.json").write_text(
            json.dumps(metadata, indent=2, sort_keys=True) + "\n", encoding="utf-8")

    return expected_frames

def image_metrics(reference: bytes, candidate: bytes) -> dict[str, Any]:
    if len(reference) != len(candidate) or not reference:
        raise BenchmarkError("Candidate and reference image size mismatch")
    n = len(reference)
    errors = [float(a) - float(b) for a, b in zip(candidate, reference)]
    mse = sum(value * value for value in errors) / n
    mae = sum(abs(value) for value in errors) / n
    rmse = math.sqrt(mse)
    psnr = None if mse == 0.0 else 20.0 * math.log10(255.0 / rmse)

    mean_a = sum(candidate) / n
    mean_b = sum(reference) / n
    variance_a = sum((value - mean_a) ** 2 for value in candidate) / n
    variance_b = sum((value - mean_b) ** 2 for value in reference) / n
    covariance = sum((float(a) - mean_a) * (float(b) - mean_b)
                     for a, b in zip(candidate, reference)) / n
    c1, c2 = (0.01 * 255.0) ** 2, (0.03 * 255.0) ** 2
    denominator = ((mean_a * mean_a + mean_b * mean_b + c1)
                   * (variance_a + variance_b + c2))
    ssim = (((2.0 * mean_a * mean_b + c1) * (2.0 * covariance + c2))
            / denominator) if denominator else 1.0
    return {
        "mae": mae, "rmse": rmse, "psnr_db": psnr,
        "ssim_global": ssim, "perfect_match": mse == 0.0,
    }


def edge_mae(reference: bytes, candidate: bytes, width: int, height: int) -> float:
    total = 0.0
    samples = 0
    for y in range(height):
        row = y * width
        for x in range(width):
            index = row + x
            if x + 1 < width:
                total += abs((candidate[index + 1] - candidate[index])
                             - (reference[index + 1] - reference[index]))
                samples += 1
            if y + 1 < height:
                total += abs((candidate[index + width] - candidate[index])
                             - (reference[index + width] - reference[index]))
                samples += 1
    return total / max(samples, 1)


def region_image_metrics(sequence: dict[str, Any], reference: bytes,
                        candidate: bytes) -> dict[str, dict[str, Any]]:
    """Score image reconstruction by analytic motion/validity region.

    Ground-truth masks are evaluation-only; they are never passed to a candidate.
    A one-pixel neighborhood marks motion boundaries before validity boundaries.
    """
    width, height = int(sequence["width"]), int(sequence["height"])
    if len(reference) != width * height or len(candidate) != width * height:
        raise BenchmarkError("Region image metric dimensions do not match")
    categories = ("all_valid_pixels", "motion_boundary_pixels",
                  "validity_boundary_pixels", "region_interior_pixels")
    errors: dict[str, list[float]] = {key: [] for key in categories}
    for y in range(height):
        for x in range(width):
            target = analytic_flow_pixel_target(sequence, float(x), float(y))
            if target is None:
                continue
            category = "region_interior_pixels"
            motion_boundary = False
            validity_boundary = False
            for ny in range(max(0, y - 1), min(height, y + 2)):
                for nx in range(max(0, x - 1), min(width, x + 2)):
                    if nx == x and ny == y:
                        continue
                    neighbor = analytic_flow_pixel_target(sequence, float(nx), float(ny))
                    if neighbor is None:
                        validity_boundary = True
                    elif neighbor[2] != target[2]:
                        motion_boundary = True
                if motion_boundary:
                    break
            if motion_boundary:
                category = "motion_boundary_pixels"
            elif validity_boundary:
                category = "validity_boundary_pixels"
            error = abs(float(candidate[y * width + x]) -
                        float(reference[y * width + x]))
            errors["all_valid_pixels"].append(error)
            errors[category].append(error)
    output = {}
    for category, values in errors.items():
        count = len(values)
        output[category] = {
            "pixel_count": count,
            "mae": sum(values) / count if count else None,
            "max_abs_error": max(values) if count else None,
        }
    output["evaluation_scope"] = {
        "mask_source": "analytic synthetic scene transforms; evaluation only",
        "candidate_access": "no ground-truth mask or per-pixel target is passed to candidate",
        "boundary_priority": "motion boundary, then validity/disocclusion boundary, then region interior",
    }
    return output


def aggregate_metrics(items: list[dict[str, Any]]) -> dict[str, Any]:
    keys = ("mae", "rmse", "psnr_db", "ssim_global", "edge_mae")
    output: dict[str, Any] = {
        "image_count": len(items),
        "perfect_matches": sum(1 for item in items if item["perfect_match"]),
    }
    for key in keys:
        values = [item[key] for item in items if item.get(key) is not None]
        output[key + "_mean"] = sum(values) / len(values) if values else None
    return output


def temporal_pair_metrics(reference_previous: bytes, reference_current: bytes,
                         candidate_previous: bytes, candidate_current: bytes) -> dict[str, Any]:
    if not (len(reference_previous) == len(reference_current)
            == len(candidate_previous) == len(candidate_current)) or not reference_previous:
        raise BenchmarkError("Temporal frame dimensions do not match")
    count = len(reference_previous)
    derivative_errors = []
    candidate_activity = 0.0
    reference_activity = 0.0
    for rp, rc, cp, cc in zip(
            reference_previous, reference_current, candidate_previous, candidate_current):
        reference_delta = float(rc) - float(rp)
        candidate_delta = float(cc) - float(cp)
        derivative_errors.append(candidate_delta - reference_delta)
        candidate_activity += abs(candidate_delta)
        reference_activity += abs(reference_delta)
    temporal_mae = sum(abs(value) for value in derivative_errors) / count
    temporal_mse = sum(value * value for value in derivative_errors) / count
    candidate_activity /= count
    reference_activity /= count
    return {
        "temporal_delta_mae": temporal_mae,
        "temporal_delta_rmse": math.sqrt(temporal_mse),
        "candidate_temporal_activity": candidate_activity,
        "reference_temporal_activity": reference_activity,
        "temporal_activity_ratio": (
            candidate_activity / reference_activity if reference_activity > 0.0 else None),
    }



def temporal_region_metrics(sequence: dict[str, Any],
                            reference_previous: bytes, reference_current: bytes,
                            candidate_previous: bytes, candidate_current: bytes) -> dict[str, Any]:
    """Measure temporal derivative error inside analytic image-region classes."""
    width, height = int(sequence["width"]), int(sequence["height"])
    expected = width * height
    if any(len(frame) != expected for frame in (
            reference_previous, reference_current,
            candidate_previous, candidate_current)):
        raise BenchmarkError("Regional temporal frame dimensions do not match")
    categories = ("all_valid_pixels", "motion_boundary_pixels",
                  "validity_boundary_pixels", "region_interior_pixels")
    errors: dict[str, list[float]] = {key: [] for key in categories}
    candidate_activity = {key: 0.0 for key in categories}
    reference_activity = {key: 0.0 for key in categories}
    for y in range(height):
        for x in range(width):
            target = analytic_flow_pixel_target(sequence, float(x), float(y))
            if target is None:
                continue
            category = "region_interior_pixels"
            motion_boundary = False
            validity_boundary = False
            for ny in range(max(0, y - 1), min(height, y + 2)):
                for nx in range(max(0, x - 1), min(width, x + 2)):
                    if nx == x and ny == y:
                        continue
                    neighbor = analytic_flow_pixel_target(sequence, float(nx), float(ny))
                    if neighbor is None:
                        validity_boundary = True
                    elif neighbor[2] != target[2]:
                        motion_boundary = True
                if motion_boundary:
                    break
            if motion_boundary:
                category = "motion_boundary_pixels"
            elif validity_boundary:
                category = "validity_boundary_pixels"
            index = y * width + x
            reference_delta = float(reference_current[index]) - float(reference_previous[index])
            candidate_delta = float(candidate_current[index]) - float(candidate_previous[index])
            error = candidate_delta - reference_delta
            for key in ("all_valid_pixels", category):
                errors[key].append(error)
                candidate_activity[key] += abs(candidate_delta)
                reference_activity[key] += abs(reference_delta)
    output = {}
    for key in categories:
        values = errors[key]
        count = len(values)
        output[key] = {
            "pixel_count": count,
            "temporal_delta_mae": (
                sum(abs(value) for value in values) / count if count else None),
            "temporal_delta_rmse": (
                math.sqrt(sum(value * value for value in values) / count)
                if count else None),
            "candidate_temporal_activity": (
                candidate_activity[key] / count if count else None),
            "reference_temporal_activity": (
                reference_activity[key] / count if count else None),
        }
        reference_mean = output[key]["reference_temporal_activity"]
        candidate_mean = output[key]["candidate_temporal_activity"]
        output[key]["temporal_activity_ratio"] = (
            candidate_mean / reference_mean
            if reference_mean is not None and reference_mean > 0.0 else None)
    output["evaluation_scope"] = (
        "analytic previous-to-current flow validity masks, evaluation only; categories are classified at source-frame pixel coordinates")
    return output

def aggregate_temporal_metrics(items: list[dict[str, Any]]) -> dict[str, Any]:
    keys = ("temporal_delta_mae", "temporal_delta_rmse",
            "candidate_temporal_activity", "reference_temporal_activity",
            "temporal_activity_ratio")
    output: dict[str, Any] = {"transition_count": len(items)}
    for key in keys:
        values = [item[key] for item in items if item.get(key) is not None]
        output[key + "_mean"] = sum(values) / len(values) if values else None
    return output


def overlay_mask(sequence: dict[str, Any], phase: float) -> list[bool] | None:
    """Analytic output-phase overlay footprint; scoring only, never candidate input."""
    scene = sequence["scene"]
    width, height = int(sequence["width"]), int(sequence["height"])
    if scene == "hud_over_motion":
        return [_hud_pixel(x, y, width, height)
                for y in range(height) for x in range(width)]
    if scene == "transparent_particles":
        centers = _particle_centers(width, height, phase)
        return [any(_inside_circle(x, y, *particle) for particle in centers)
                for y in range(height) for x in range(width)]
    return None


def _subset_image_metrics(reference: bytes, candidate: bytes,
                          indices: list[int]) -> dict[str, Any]:
    count = len(indices)
    if not count:
        return {"pixel_count": 0, "mae": None, "rmse": None, "max_abs_error": None}
    errors = [abs(candidate[i] - reference[i]) for i in indices]
    return {"pixel_count": count, "mae": sum(errors) / count,
            "rmse": math.sqrt(sum(e * e for e in errors) / count),
            "max_abs_error": max(errors)}


def overlay_image_metrics(sequence: dict[str, Any], phase: float,
                          reference: bytes, candidate: bytes) -> dict[str, Any] | None:
    mask = overlay_mask(sequence, phase)
    if mask is None:
        return None
    if len(mask) != len(reference) or len(mask) != len(candidate):
        raise BenchmarkError("Overlay image metric dimensions do not match")
    inside = [i for i, covered in enumerate(mask) if covered]
    outside = [i for i, covered in enumerate(mask) if not covered]
    width, height = int(sequence["width"]), int(sequence["height"])
    edge = []
    for i in inside:
        y, x = divmod(i, width)
        if any(not mask[ny * width + nx]
               for ny in range(max(0, y - 1), min(height, y + 2))
               for nx in range(max(0, x - 1), min(width, x + 2))):
            edge.append(i)
    return {
        "overlay_pixels": _subset_image_metrics(reference, candidate, inside),
        "background_pixels": _subset_image_metrics(reference, candidate, outside),
        "overlay_edge_pixels": _subset_image_metrics(reference, candidate, edge),
        "evaluation_scope": "analytic composited footprint at output phase; overlay edge is a subset of overlay; scoring only",
    }


def overlay_temporal_metrics(sequence: dict[str, Any], previous_phase: float,
                             current_phase: float, reference_previous: bytes,
                             reference_current: bytes, candidate_previous: bytes,
                             candidate_current: bytes) -> dict[str, Any] | None:
    previous = overlay_mask(sequence, previous_phase)
    current = overlay_mask(sequence, current_phase)
    if previous is None or current is None:
        return None
    if any(len(frame) != len(previous) for frame in (
            current, reference_previous, reference_current,
            candidate_previous, candidate_current)):
        raise BenchmarkError("Overlay temporal metric dimensions do not match")
    groups: dict[str, list[int]] = {
        "overlay_union_pixels": [], "persistent_pixels": [],
        "entering_pixels": [], "leaving_pixels": [], "background_pixels": [],
    }
    for i, (was, now) in enumerate(zip(previous, current)):
        if was or now:
            groups["overlay_union_pixels"].append(i)
            name = "persistent_pixels" if was and now else (
                "entering_pixels" if now else "leaving_pixels")
        else:
            name = "background_pixels"
        groups[name].append(i)
    output: dict[str, Any] = {}
    for name, indices in groups.items():
        count = len(indices)
        if count:
            values = temporal_pair_metrics(
                bytes(reference_previous[i] for i in indices),
                bytes(reference_current[i] for i in indices),
                bytes(candidate_previous[i] for i in indices),
                bytes(candidate_current[i] for i in indices))
        else:
            values = {key: None for key in (
                "temporal_delta_mae", "temporal_delta_rmse",
                "candidate_temporal_activity", "reference_temporal_activity",
                "temporal_activity_ratio")}
        output[name] = {"pixel_count": count, **values}
    output["evaluation_scope"] = (
        "screen-space union of overlay footprints at both output phases; "
        "persistent/entering/leaving partition union; background is its complement; scoring only")
    return output


def evaluate_dataset(root: Path, candidate_root: Path, report_path: Path) -> dict[str, Any]:
    manifest = load_and_verify_dataset(root)
    per_scene: dict[str, list[dict[str, Any]]] = defaultdict(list)
    temporal_per_scene: dict[str, list[dict[str, Any]]] = defaultdict(list)
    rows = []
    temporal_rows = []
    skipped_sequences = []
    for sequence in manifest["sequences"]:
        if not sequence["expected"]["synthesize"]:
            skipped_sequences.append({
                "sequence_id": sequence["sequence_id"],
                "reason": sequence["expected"]["fallback_reason"],
            })
            continue
        sequence_samples = []
        for phase in sequence["phases"]:
            candidate_path = safe_path(candidate_root, phase["candidate_path"])
            if not candidate_path.is_file():
                raise BenchmarkError("Candidate output is missing: " + str(candidate_path))
            cw, ch, candidate = read_pgm(candidate_path)
            rw, rh, reference = read_pgm(safe_path(root, phase["reference"]["path"]))
            if (cw, ch) != (sequence["width"], sequence["height"]) or (rw, rh) != (cw, ch):
                raise BenchmarkError("Candidate/reference dimensions do not match")
            metrics = image_metrics(reference, candidate)
            metrics["edge_mae"] = edge_mae(reference, candidate, cw, ch)
            metrics["region_image_metrics"] = region_image_metrics(
                sequence, reference, candidate)
            metrics["overlay_image_metrics"] = overlay_image_metrics(
                sequence, float(phase["phase"]), reference, candidate)
            metrics.update({
                "sequence_id": sequence["sequence_id"], "scene": sequence["scene"],
                "pair_id": sequence["pair_id"], "phase": phase["phase"],
                "timestamp_ns": phase["timestamp_ns"],
                "candidate_sha256": sha256_file(candidate_path),
                "reference_sha256": phase["reference"]["sha256"],
            })
            rows.append(metrics)
            per_scene[sequence["scene"]].append(metrics)
            sequence_samples.append((phase, reference, candidate))

        sequence_samples.sort(key=lambda sample: int(sample[0]["timestamp_ns"]))
        for previous, current in zip(sequence_samples, sequence_samples[1:]):
            previous_phase, previous_reference, previous_candidate = previous
            current_phase, current_reference, current_candidate = current
            temporal = temporal_pair_metrics(
                previous_reference, current_reference,
                previous_candidate, current_candidate)
            temporal["region_temporal_metrics"] = temporal_region_metrics(
                sequence, previous_reference, current_reference,
                previous_candidate, current_candidate)
            temporal["overlay_temporal_metrics"] = overlay_temporal_metrics(
                sequence, float(previous_phase["phase"]), float(current_phase["phase"]),
                previous_reference, current_reference, previous_candidate, current_candidate)
            temporal.update({
                "sequence_id": sequence["sequence_id"], "scene": sequence["scene"],
                "pair_id": sequence["pair_id"],
                "phase_from": previous_phase["phase"], "phase_to": current_phase["phase"],
                "timestamp_from_ns": previous_phase["timestamp_ns"],
                "timestamp_to_ns": current_phase["timestamp_ns"],
                "interval_ns": (int(current_phase["timestamp_ns"])
                                - int(previous_phase["timestamp_ns"])),
            })
            temporal_rows.append(temporal)
            temporal_per_scene[sequence["scene"]].append(temporal)

    metadata_path = candidate_root / "candidate-metadata.json"
    candidate_metadata = None
    if metadata_path.is_file():
        try:
            candidate_metadata = json.loads(metadata_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            raise BenchmarkError("Could not parse candidate metadata") from exc

    report = {
        "schema_version": 1,
        "candidate_metadata": candidate_metadata,
        "dataset_manifest_sha256": sha256_file(root / "manifest.json"),
        "generator_version": manifest["generator_version"],
        "candidate_root": candidate_root.as_posix(),
        "metric_definitions": {
            "mae": "Mean absolute pixel error, range 0..255; lower is better",
            "rmse": "Root mean square pixel error, range 0..255; lower is better",
            "psnr_db": "Peak signal-to-noise ratio; higher is better; null for exact match",
            "ssim_global": "Global grayscale SSIM approximation; higher is better",
            "edge_mae": "Mean absolute horizontal/vertical gradient error; lower is better",
            "temporal_delta_mae": "Mean absolute error between candidate and reference frame-to-frame pixel deltas; lower is better",
            "temporal_delta_rmse": "Root mean square error between candidate and reference frame-to-frame pixel deltas; lower is better",
            "candidate_temporal_activity": "Mean absolute candidate frame-to-frame pixel change",
            "reference_temporal_activity": "Mean absolute golden-reference frame-to-frame pixel change",
            "temporal_activity_ratio": "Candidate/reference temporal activity ratio; 1.0 matches reference activity",
            "region_image_metrics": "MAE and maximum absolute error within analytically valid motion-boundary, validity/disocclusion-boundary and region-interior pixels; synthetic evaluation masks are never candidate inputs",
            "region_temporal_metrics": "Frame-to-frame derivative MAE/RMSE and candidate/reference activity by analytic motion-boundary, validity/disocclusion-boundary and region-interior pixels; masks are evaluation-only",
        },
        "aggregate": aggregate_metrics(rows),
        "per_scene": {scene: aggregate_metrics(values) for scene, values in sorted(per_scene.items())},
        "temporal_aggregate": aggregate_temporal_metrics(temporal_rows),
        "temporal_per_scene": {
            scene: aggregate_temporal_metrics(values)
            for scene, values in sorted(temporal_per_scene.items())
        },
        "temporal_results": temporal_rows,
        "skipped_sequences": skipped_sequences,
        "results": rows,
        "warning": "Synthetic analytic scenes are not device certification or a DLSS-equivalence claim.",
    }
    report_path.parent.mkdir(parents=True, exist_ok=True)
    report_path.write_text(
        json.dumps(report, indent=2, sort_keys=True, allow_nan=False) + "\n", encoding="utf-8")
    return report


def self_test() -> None:
    with tempfile.TemporaryDirectory(prefix="motionfg-benchmark-") as temporary:
        temp = Path(temporary)
        dataset, nearest, perfect = temp / "dataset", temp / "nearest", temp / "perfect"
        cpu_reference = temp / "cpu-reference"
        cpu_photometric = temp / "cpu-photometric"
        cpu_photometric_gain = temp / "cpu-photometric-gain"
        manifest = generate_dataset(dataset, 48, 32)
        checked = load_and_verify_dataset(dataset)
        if len(checked["sequences"]) != 17:
            raise BenchmarkError("Expected seventeen deterministic synthetic sequences")
        required = {"static", "translation_integer", "translation_subpixel", "diagonal",
                    "occlusion_foreground", "flash", "scene_cut", "duplicate", "long_gap",
                    "variable_interval", "rotation", "scale", "hud_over_motion",
                    "transparent_particles", "motion_blur", "flash_with_motion", "thin_foreground"}
        if not required.issubset({item["scene"] for item in checked["sequences"]}):
            raise BenchmarkError("Synthetic scene coverage is incomplete")
        sequence_by_scene = {item["scene"]: item for item in checked["sequences"]}
        integer_target = analytic_flow_pixel_target(
            sequence_by_scene["translation_integer"], 20.0, 15.0)
        if integer_target != (8.0, -4.0, 0):
            raise BenchmarkError("Integer-translation pixel ground truth is incorrect")
        thin_sequence = sequence_by_scene["thin_foreground"]
        thin_foreground_target = analytic_flow_pixel_target(thin_sequence, 18.5, 18.0)
        if thin_foreground_target != (10.0, 0.0, 1):
            raise BenchmarkError("Thin foreground motion ground truth is incorrect")
        thin_background_target = analytic_flow_pixel_target(thin_sequence, 15.0, 20.0)
        if thin_background_target != (2.0, 1.0, 0):
            raise BenchmarkError("Thin foreground background motion ground truth is incorrect")
        thin_occluded_target = analytic_flow_pixel_target(thin_sequence, 27.0, 20.0)
        if thin_occluded_target is not None:
            raise BenchmarkError("Thin foreground destination occlusion was not masked")
        foreground_target = analytic_flow_pixel_target(
            sequence_by_scene["occlusion_foreground"], 10.0, 18.0)
        if foreground_target != (14.0, 0.0, 1):
            raise BenchmarkError("Independent foreground motion ground truth is incorrect")
        background_target = analytic_flow_pixel_target(
            sequence_by_scene["occlusion_foreground"], 2.0, 18.0)
        if background_target != (3.0, 1.0, 0):
            raise BenchmarkError("Occlusion-scene background motion ground truth is incorrect")
        occlusion_sequence = sequence_by_scene["occlusion_foreground"]
        occlusion_background_x = 8.0 + max(
            5.0, float(occlusion_sequence["width"] // 5)) + 2.0
        occluded_target = analytic_flow_pixel_target(
            occlusion_sequence, occlusion_background_x, 18.0)
        if occluded_target is not None:
            raise BenchmarkError("Background pixels occluded in the destination were not masked")
        if analytic_flow_pixel_target(
                sequence_by_scene["hud_over_motion"], 5.0, 5.0) is not None:
            raise BenchmarkError("Static HUD pixels were not excluded from scene-flow ground truth")
        particle_sequence = sequence_by_scene["transparent_particles"]
        particle_x, particle_y, _ = _particle_centers(
            int(particle_sequence["width"]), int(particle_sequence["height"]), 0.0)[0]
        if analytic_flow_pixel_target(
                particle_sequence, particle_x, particle_y) is not None:
            raise BenchmarkError("Transparent-particle pixels were not excluded from scene-flow ground truth")
        if render_baseline(dataset, nearest, "nearest") != 45:
            raise BenchmarkError("Expected 45 nearest-control candidate phase images")
        baseline = evaluate_dataset(dataset, nearest, temp / "nearest-report.json")
        if baseline["aggregate"]["image_count"] != 45:
            raise BenchmarkError("Candidate evaluation count mismatch")
        boundary_rows = [item for item in baseline["results"]
                         if item["scene"] == "occlusion_foreground"]
        if not boundary_rows:
            raise BenchmarkError("Occlusion scene image-metric rows are missing")
        for item in boundary_rows:
            region_metrics = item.get("region_image_metrics") or {}
            for category in ("all_valid_pixels", "motion_boundary_pixels",
                             "validity_boundary_pixels", "region_interior_pixels"):
                if not isinstance(region_metrics.get(category, {}).get("pixel_count"), int):
                    raise BenchmarkError("Region image metric category is missing: " + category)
            if (region_metrics["motion_boundary_pixels"]["pixel_count"] < 1
                    or region_metrics["validity_boundary_pixels"]["pixel_count"] < 1
                    or region_metrics["region_interior_pixels"]["pixel_count"] < 1):
                raise BenchmarkError("Occlusion image metrics did not cover all region classes")

        occlusion_temporal_rows = [
            item for item in baseline["temporal_results"]
            if item["scene"] == "occlusion_foreground"
        ]
        if not occlusion_temporal_rows:
            raise BenchmarkError("Occlusion regional temporal-metric rows are missing")
        temporal_categories = ("all_valid_pixels", "motion_boundary_pixels",
                               "validity_boundary_pixels", "region_interior_pixels")
        for item in occlusion_temporal_rows:
            regional = item.get("region_temporal_metrics") or {}
            for category in temporal_categories:
                if not isinstance(regional.get(category, {}).get("pixel_count"), int):
                    raise BenchmarkError("Regional temporal category is missing: " + category)
                if regional[category]["pixel_count"] < 1:
                    raise BenchmarkError("Occlusion temporal metrics did not cover: " + category)

        thin_temporal_rows = [
            item for item in baseline["temporal_results"]
            if item["scene"] == "thin_foreground"
        ]
        if not thin_temporal_rows:
            raise BenchmarkError("Thin-foreground temporal rows are missing")
        for item in thin_temporal_rows:
            regional = item.get("region_temporal_metrics") or {}
            for category in temporal_categories:
                if not isinstance(regional.get(category, {}).get("pixel_count"), int):
                    raise BenchmarkError("Thin-foreground temporal category is missing: " + category)
                if regional[category]["pixel_count"] < 1:
                    raise BenchmarkError("Thin-foreground temporal metrics did not cover: " + category)

        cpu_count = render_cpu_reference(dataset, cpu_reference, 8, 3, 32)
        if cpu_count != 45:
            raise BenchmarkError("CPU reference must render all 45 eligible phases")
        cpu_report = evaluate_dataset(dataset, cpu_reference, temp / "cpu-reference-report.json")
        if cpu_report["aggregate"]["image_count"] != 45:
            raise BenchmarkError("CPU reference candidate evaluation count mismatch")
        diagnostics = cpu_report["candidate_metadata"]["flow_diagnostics"]
        moving_flash = next((item for item in diagnostics if item["sequence_id"] == "flash_with_motion"), None)
        if moving_flash is None or moving_flash["expected_dx"] != 6.0 or moving_flash["expected_dy"] != -2.0:
            raise BenchmarkError("Flow diagnostics are missing flash-with-motion ground truth")
        if moving_flash["forward_mean_epe_px"] is None or moving_flash["confident_tiles"] < 1:
            raise BenchmarkError("Flow diagnostics did not produce EPE for flash-with-motion")
        for flow_scene in ("translation_integer", "rotation", "scale",
                           "occlusion_foreground", "hud_over_motion",
                           "transparent_particles"):
            flow_item = next((item for item in diagnostics
                              if item["sequence_id"] == flow_scene), None)
            if flow_item is None:
                raise BenchmarkError("Missing pixel-flow diagnostic for " + flow_scene)
            ground_truth = flow_item.get("analytic_flow_ground_truth") or {}
            pixel_mask = flow_item.get("pixel_flow_ground_truth") or {}
            if (ground_truth.get("valid_pixel_count", 0) < 1
                    or ground_truth.get("valid_tile_count", 0) < 1
                    or ground_truth.get("mean_epe_px") is None):
                raise BenchmarkError("Pixel-mask flow EPE was not computed for " + flow_scene)
            if pixel_mask.get("scope", "").find("per-pixel") < 0:
                raise BenchmarkError("Per-pixel flow ground-truth mask metadata is missing for " + flow_scene)
            if not isinstance(flow_item.get("forward_tiles"), list) or not flow_item["forward_tiles"]:
                raise BenchmarkError("Per-tile flow vectors are missing for " + flow_scene)
            calibration = flow_item.get("confidence_calibration") or {}
            bins = calibration.get("bins")
            if not isinstance(bins, list) or len(bins) != 5:
                raise BenchmarkError("Confidence calibration bins are missing for " + flow_scene)
            if sum(int(item.get("tile_count", 0)) for item in bins) != ground_truth["valid_tile_count"]:
                raise BenchmarkError("Confidence calibration does not cover all valid tiles for " + flow_scene)

        occlusion = next(item for item in diagnostics
                         if item["sequence_id"] == "occlusion_foreground")
        if occlusion["analytic_flow_ground_truth"]["ambiguous_or_occluded_tile_count"] < 1:
            raise BenchmarkError("Occlusion/mixed-motion tiles were not excluded from flow scoring")
        interpolation = occlusion.get("pixel_flow_interpolation") or {}
        boundary_metrics = interpolation.get("motion_boundary_pixels") or {}
        validity_metrics = interpolation.get("validity_boundary_pixels") or {}
        interior_metrics = interpolation.get("region_interior_pixels") or {}
        if (boundary_metrics.get("pixel_count", 0) < 1
                or validity_metrics.get("pixel_count", 0) < 1
                or interior_metrics.get("pixel_count", 0) < 1):
            raise BenchmarkError("Occlusion scene did not separate motion, validity and interior flow-interpolation samples")

        ablation = occlusion.get("edge_aware_sampling_ablation") or {}
        methods = ablation.get("methods") or {}
        expected_methods = {"bilinear", "confidence_weighted",
                            "consistency_reject", "nearest_valid_region"}
        if not expected_methods.issubset(methods):
            raise BenchmarkError("Edge-aware sampling ablation methods are incomplete")
        for method in expected_methods:
            result = methods[method]
            if result["all_valid_pixels"]["pixel_count"] < 1:
                raise BenchmarkError("Edge-aware ablation did not score valid pixels: " + method)
            if not (0.0 <= result["genuine_frame_fallback_rate"] <= 1.0):
                raise BenchmarkError("Invalid genuine-frame fallback rate: " + method)
            coverage = result.get("category_coverage") or {}
            for category in ("all_valid_pixels", "motion_boundary_pixels",
                             "validity_boundary_pixels", "region_interior_pixels"):
                item = coverage.get(category) or {}
                eligible = item.get("eligible_pixels")
                reconstructed = item.get("reconstructed_pixels")
                fallback = item.get("genuine_frame_fallback_pixels")
                if not all(isinstance(value, int) for value in
                           (eligible, reconstructed, fallback)):
                    raise BenchmarkError("Missing category coverage counters: " + method)
                if eligible != reconstructed + fallback:
                    raise BenchmarkError("Category coverage accounting mismatch: " + method)
                if eligible and abs(
                        item["reconstruction_coverage"] +
                        item["genuine_frame_fallback_rate"] - 1.0) > 1e-9:
                    raise BenchmarkError("Category coverage rates do not sum to one: " + method)
            for category in ("motion_boundary_pixels", "validity_boundary_pixels",
                             "region_interior_pixels"):
                if not isinstance(result.get(category, {}).get("pixel_count"), int):
                    raise BenchmarkError("Edge-aware ablation category schema is invalid: " + category)
        baseline_categories = methods["bilinear"]
        for category in ("motion_boundary_pixels", "validity_boundary_pixels",
                         "region_interior_pixels"):
            if baseline_categories[category]["pixel_count"] < 1:
                raise BenchmarkError("Bilinear baseline missed category " + category)
        # A controlled two-region tile field must expose bilinear boundary leakage.
        probe = {"forward_tiles": []}
        for tile_y in range((occlusion_sequence["height"] + 7) // 8):
            for tile_x in range((occlusion_sequence["width"] + 7) // 8):
                center_x = min(occlusion_sequence["width"] - 1, tile_x * 8 + 4)
                center_y = min(occlusion_sequence["height"] - 1, tile_y * 8 + 4)
                target = analytic_flow_pixel_target(
                    occlusion_sequence, float(center_x), float(center_y))
                dx, dy = (target[0], target[1]) if target is not None else (3.0, 1.0)
                probe["forward_tiles"].append(
                    [center_x, center_y, dx, dy, 1.0, 0.0, 1.0])
        attach_analytic_flow_metrics(occlusion_sequence, probe, 8)
        probe_metrics = probe["pixel_flow_interpolation"]
        probe_boundary = probe_metrics["motion_boundary_pixels"]
        probe_interior = probe_metrics["region_interior_pixels"]
        if (probe_boundary["pixel_count"] < 1 or probe_interior["pixel_count"] < 1
                or probe_boundary["mean_epe_px"] is None
                or probe_interior["mean_epe_px"] is None
                or probe_boundary["mean_epe_px"] <= probe_interior["mean_epe_px"]):
            raise BenchmarkError("Bilinear tile-flow boundary leakage regression probe was not detected")

        normalized_count = render_cpu_reference(
            dataset, cpu_photometric, 8, 3, 32, "auto-mean-std")
        if normalized_count != 45:
            raise BenchmarkError("Photometric normalization candidate must render all 45 eligible phases")
        normalized_report = evaluate_dataset(
            dataset, cpu_photometric, temp / "cpu-photometric-report.json")
        if normalized_report["aggregate"]["image_count"] != 45:
            raise BenchmarkError("Photometric normalization candidate evaluation count mismatch")
        if not normalized_report["candidate_metadata"] or normalized_report["candidate_metadata"]["normalized_pairs"] < 2:
            raise BenchmarkError("Photometric normalization metadata was not preserved in the report")

        gain_count = render_cpu_reference(
            dataset, cpu_photometric_gain, 8, 3, 32, "auto-mean-gain")
        if gain_count != 45:
            raise BenchmarkError("Gain-only photometric candidate must render all 45 eligible phases")
        gain_report = evaluate_dataset(
            dataset, cpu_photometric_gain, temp / "cpu-photometric-gain-report.json")
        if gain_report["aggregate"]["image_count"] != 45:
            raise BenchmarkError("Gain-only photometric candidate evaluation count mismatch")
        if not gain_report["candidate_metadata"] or gain_report["candidate_metadata"]["normalized_pairs"] < 2:
            raise BenchmarkError("Gain-only photometric candidate metadata was not preserved in the report")
        edge_candidate = temp / "cpu-edge-aware"
        edge_count = render_cpu_reference(dataset, edge_candidate, 8, 3, 32, "none", "edge-aware-sdr")
        edge_report = evaluate_dataset(dataset, edge_candidate, temp / "cpu-edge-aware-report.json")
        if (edge_count != 45 or edge_report["aggregate"]["image_count"] != 45
                or edge_report["temporal_aggregate"]["transition_count"] != 30
                or edge_report["candidate_metadata"]["reconstruction_mode"] != "edge-aware-sdr"):
            raise BenchmarkError("Edge-aware reconstruction candidate coverage or metadata mismatch")
        if edge_report["candidate_metadata"]["flow_diagnostics"] != cpu_report["candidate_metadata"]["flow_diagnostics"]:
            raise BenchmarkError("Reconstruction-only ablation must use identical motion diagnostics")
        if not any(a["candidate_sha256"] != b["candidate_sha256"]
                   for a, b in zip(edge_report["results"], cpu_report["results"])):
            raise BenchmarkError("Edge-aware candidate produced no changed image")
        corr_candidate = temp / "cpu-correlation"
        corr_count = render_cpu_reference(dataset, corr_candidate, 8, 3, 32, "none", "edge-aware-sdr", "correlation")
        corr_report = evaluate_dataset(dataset, corr_candidate, temp / "cpu-correlation-report.json")
        if (corr_count != 45 or corr_report["aggregate"]["image_count"] != 45
                or corr_report["temporal_aggregate"]["transition_count"] != 30
                or corr_report["candidate_metadata"]["flow_mode"] != "correlation"):
            raise BenchmarkError("Correlation flow candidate coverage or metadata mismatch")
        if corr_report["candidate_metadata"]["flow_diagnostics"] == edge_report["candidate_metadata"]["flow_diagnostics"]:
            raise BenchmarkError("Correlation ablation did not change motion diagnostics")
        fast_candidate = temp / "cpu-correlation-shortlist"
        fast_count = render_cpu_reference(dataset, fast_candidate, 8, 3, 32, "none", "edge-aware-sdr", "correlation-shortlist")
        fast_report = evaluate_dataset(dataset, fast_candidate, temp / "cpu-correlation-shortlist-report.json")
        if (fast_count != 45 or fast_report["aggregate"]["image_count"] != 45
                or fast_report["temporal_aggregate"]["transition_count"] != 30
                or fast_report["candidate_metadata"]["flow_mode"] != "correlation-shortlist"):
            raise BenchmarkError("Correlation shortlist coverage or metadata mismatch")
        full_work = corr_report["candidate_metadata"]["flow_work"]
        fast_work = fast_report["candidate_metadata"]["flow_work"]
        if not (0 < fast_work["total_patch_samples"] < full_work["total_patch_samples"]
                and fast_work["sparse_patch_samples"] > 0):
            raise BenchmarkError("Shortlist must reduce patch sample work on the benchmark")
        for report in (cpu_report, normalized_report, gain_report, edge_report, corr_report, fast_report):
            diag = report["candidate_metadata"]["flow_diagnostics"]
            moving_flash = next((item for item in diag if item["sequence_id"] == "flash_with_motion"), None)
            if moving_flash is None or moving_flash["forward_mean_epe_px"] is None:
                raise BenchmarkError("Missing flash-with-motion flow EPE diagnostics")
            if moving_flash["confident_tiles"] < 1:
                raise BenchmarkError("Flow diagnostics reported no confident flash-with-motion tiles")

        for sequence in manifest["sequences"]:
            if not sequence["expected"]["synthesize"]:
                continue
            for phase in sequence["phases"]:
                source = safe_path(dataset, phase["reference"]["path"])
                destination = safe_path(perfect, phase["candidate_path"])
                destination.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(source, destination)
        perfect_report = evaluate_dataset(dataset, perfect, temp / "perfect-report.json")
        if perfect_report["aggregate"]["perfect_matches"] != 45:
            raise BenchmarkError("Perfect candidate sanity check failed")
        if perfect_report["temporal_aggregate"]["transition_count"] != 30:
            raise BenchmarkError("Temporal evaluation must cover every adjacent golden phase")
        if perfect_report["temporal_aggregate"]["temporal_delta_mae_mean"] != 0.0:
            raise BenchmarkError("Perfect candidate must have zero temporal-delta error")
        for item in perfect_report["results"]:
            for category, metric in item["region_image_metrics"].items():
                if category == "evaluation_scope":
                    continue
                if metric["pixel_count"] and metric["mae"] != 0.0:
                    raise BenchmarkError("Perfect candidate must have zero region MAE")
        for item in perfect_report["temporal_results"]:
            regional = item.get("region_temporal_metrics") or {}
            for category, metric in regional.items():
                if category == "evaluation_scope":
                    continue
                if metric["pixel_count"] and metric["temporal_delta_mae"] != 0.0:
                    raise BenchmarkError("Perfect candidate must have zero regional temporal error")
        # Overlay masks are evaluated at the actual output phase, not at source A.
        # Test mask partitioning, perfect-reference behavior and local corruption.
        for overlay_scene in ("hud_over_motion", "transparent_particles"):
            sequence = sequence_by_scene[overlay_scene]
            width, height = sequence["width"], sequence["height"]
            for row in (r for r in perfect_report["results"] if r["scene"] == overlay_scene):
                overlay = row["overlay_image_metrics"]
                if overlay["overlay_pixels"]["pixel_count"] < 1:
                    raise BenchmarkError("Empty overlay image mask: " + overlay_scene)
                if (overlay["overlay_pixels"]["pixel_count"]
                        + overlay["background_pixels"]["pixel_count"] != width * height
                        or overlay["overlay_edge_pixels"]["pixel_count"]
                        > overlay["overlay_pixels"]["pixel_count"]):
                    raise BenchmarkError("Overlay image partition is invalid")
                if any(m["mae"] != 0.0 for k, m in overlay.items()
                       if k != "evaluation_scope" and m["pixel_count"]):
                    raise BenchmarkError("Perfect overlay candidate must have zero MAE")
            transitions = [r for r in perfect_report["temporal_results"]
                           if r["scene"] == overlay_scene]
            if len(transitions) != 2:
                raise BenchmarkError("Missing overlay transitions")
            for row in transitions:
                overlay = row["overlay_temporal_metrics"]
                count = lambda k: overlay[k]["pixel_count"]
                if (count("overlay_union_pixels") != count("persistent_pixels")
                        + count("entering_pixels") + count("leaving_pixels")
                        or count("overlay_union_pixels") + count("background_pixels") != width * height):
                    raise BenchmarkError("Overlay temporal partition is invalid")
                if count("overlay_union_pixels") < 1 or any(
                        m["temporal_delta_mae"] != 0.0 for k, m in overlay.items()
                        if k != "evaluation_scope" and m["pixel_count"]):
                    raise BenchmarkError("Perfect overlay temporal metric is invalid")
                if overlay_scene == "hud_over_motion" and (
                        count("entering_pixels") or count("leaving_pixels")):
                    raise BenchmarkError("Static HUD footprint must not move")
                if overlay_scene == "transparent_particles" and (
                        not count("entering_pixels") or not count("leaving_pixels")):
                    raise BenchmarkError("Moving particle footprints must enter and leave pixels")
            pa, pb = sequence["phases"][:2]
            _, _, a = read_pgm(safe_path(dataset, pa["reference"]["path"]))
            _, _, b = read_pgm(safe_path(dataset, pb["reference"]["path"]))
            mask = overlay_mask(sequence, float(pb["phase"]))
            damaged = bytearray(b)
            probe = next(i for i, covered in enumerate(mask) if covered)
            damaged[probe] ^= 0xFF
            image = overlay_image_metrics(sequence, float(pb["phase"]), b, bytes(damaged))
            temporal = overlay_temporal_metrics(sequence, float(pa["phase"]), float(pb["phase"]),
                                                a, b, a, bytes(damaged))
            if (image["overlay_pixels"]["mae"] <= 0.0
                    or image["background_pixels"]["mae"] != 0.0
                    or temporal["overlay_union_pixels"]["temporal_delta_mae"] <= 0.0
                    or temporal["background_pixels"]["temporal_delta_mae"] != 0.0):
                raise BenchmarkError("Overlay-local corruption was not correctly isolated")

        moving_temporal = perfect_report["temporal_per_scene"]["translation_integer"]
        if moving_temporal["temporal_activity_ratio_mean"] != 1.0:
            raise BenchmarkError("Perfect moving candidate must preserve reference temporal activity")

        flicker = temp / "flicker"
        shutil.copytree(perfect, flicker)
        static_sequence = sequence_by_scene["static"]
        static_phase = next(item for item in static_sequence["phases"]
                            if item["phase"] == 0.50)
        flicker_path = safe_path(flicker, static_phase["candidate_path"])
        fw, fh, flicker_pixels = read_pgm(flicker_path)
        flicker_pixels = bytearray(flicker_pixels)
        flicker_pixels[fw * (fh // 2) + (fw // 2)] ^= 0xFF
        write_pgm(flicker_path, fw, fh, bytes(flicker_pixels))
        flicker_report = evaluate_dataset(
            dataset, flicker, temp / "flicker-report.json")
        if flicker_report["temporal_aggregate"]["temporal_delta_mae_mean"] <= 0.0:
            raise BenchmarkError("Temporal metric did not detect a single-frame flicker")
        flicker_regions = [
            metric for row in flicker_report["temporal_results"]
            for category, metric in (row.get("region_temporal_metrics") or {}).items()
            if category != "evaluation_scope" and metric["pixel_count"] > 0
        ]
        if not flicker_regions or not any(
                metric["temporal_delta_mae"] > 0.0 for metric in flicker_regions):
            raise BenchmarkError("Regional temporal metric did not detect a single-frame flicker")

        source = safe_path(dataset, manifest["sequences"][0]["source_a"]["path"])
        tampered = bytearray(source.read_bytes())
        tampered[-1] ^= 1
        source.write_bytes(tampered)
        try:
            load_and_verify_dataset(dataset)
        except BenchmarkError:
            pass
        else:
            raise BenchmarkError("Dataset checksum tampering was not detected")
    print("MotionFG benchmark self-test passed: 17 scenes, 45 phases, per-pixel translation/rotation/scale and layered flow masks, occlusion-aware tile EPE, five-bin empirical confidence calibration, per-tile matching costs, flash-with-motion diagnostics, photometric normalization candidates, temporal-delta/flicker metrics, phase-aware overlay metrics, edge-aware SDR reconstruction ablation, normalized-correlation flow and shortlist work ablation, motion-boundary bilinear-flow leakage diagnostics, hash validation and perfect-match metrics.")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)

    generate = commands.add_parser("generate", help="Generate deterministic PGM reference frames")
    generate.add_argument("--out", required=True, type=Path)
    generate.add_argument("--width", type=int, default=96)
    generate.add_argument("--height", type=int, default=64)

    verify = commands.add_parser("verify", help="Verify manifest paths, dimensions and hashes")
    verify.add_argument("--dataset", required=True, type=Path)

    baseline = commands.add_parser("baseline", help="Render a nearest or blend control candidate")
    baseline.add_argument("--dataset", required=True, type=Path)
    baseline.add_argument("--out", required=True, type=Path)
    baseline.add_argument("--mode", choices=("nearest", "blend"), default="nearest")

    cpu_reference = commands.add_parser("cpu-reference", help="Run the existing MotionFG CPU flow/reconstruction reference")
    cpu_reference.add_argument("--dataset", required=True, type=Path)
    cpu_reference.add_argument("--out", required=True, type=Path)
    cpu_reference.add_argument("--tile-size", type=int, default=8)
    cpu_reference.add_argument("--patch-radius", type=int, default=3)
    cpu_reference.add_argument("--max-displacement", type=int, default=32)
    cpu_reference.add_argument("--photometric-mode", choices=("none", "auto-mean-std", "auto-mean-gain"), default="none")
    cpu_reference.add_argument("--reconstruction-mode", choices=("reference", "edge-aware-sdr", "edge-inverse-sdr", "edge-cycle-sdr", "edge-local-sdr", *("edge-ablation-"+format(i,"03b") for i in range(8))), default="reference")
    cpu_reference.add_argument("--flow-mode", choices=("reference", "correlation", "correlation-shortlist", "correlation-fractional"), default="reference")

    evaluate = commands.add_parser("evaluate", help="Compare candidate frames with golden references")
    evaluate.add_argument("--dataset", required=True, type=Path)
    evaluate.add_argument("--candidate", required=True, type=Path)
    evaluate.add_argument("--out", required=True, type=Path)

    commands.add_parser("self-test", help="Run Python dataset checks and the JDK-backed CPU reference smoke test")
    args = parser.parse_args(argv)
    try:
        if args.command == "generate":
            manifest = generate_dataset(args.out, args.width, args.height)
            print("Generated", len(manifest["sequences"]), "sequences in", args.out)
            print("Manifest SHA-256:", sha256_file(args.out / "manifest.json"))
        elif args.command == "verify":
            manifest = load_and_verify_dataset(args.dataset)
            print("Verified", len(manifest["sequences"]), "sequences and all image SHA-256 hashes.")
        elif args.command == "baseline":
            print("Rendered", render_baseline(args.dataset, args.out, args.mode),
                  args.mode, "control candidate frames into", args.out)
        elif args.command == "cpu-reference":
            count = render_cpu_reference(args.dataset, args.out,
                    args.tile_size, args.patch_radius, args.max_displacement,
                    args.photometric_mode, args.reconstruction_mode, args.flow_mode)
            metadata = json.loads((args.out / "candidate-metadata.json").read_text(encoding="utf-8"))
            print("Rendered", count, "CPU reference candidate frames into", args.out,
                  "; photometric mode =", args.photometric_mode,
                  "; reconstruction mode =", args.reconstruction_mode,
                  "; flow mode =", args.flow_mode,
                  "; normalized pairs =", metadata["normalized_pairs"])
        elif args.command == "evaluate":
            report = evaluate_dataset(args.dataset, args.candidate, args.out)
            print("Evaluated", report["aggregate"]["image_count"], "candidate frames.")
            print(json.dumps(report["aggregate"], indent=2, sort_keys=True))
            print("Report:", args.out)
        elif args.command == "self-test":
            self_test()
        return 0
    except (BenchmarkError, OSError, ValueError, KeyError, subprocess.SubprocessError) as exc:
        print("BENCHMARK ERROR:", str(exc), file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())

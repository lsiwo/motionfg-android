#!/usr/bin/env python3
"""Train an isolated visibility-aware MFM1 candidate.

Fine-tunes the augmented MFM1 checkpoint with independently moving thin
foreground layers, target occlusion and unmatched-source examples. The pinned
MFM1 and augmented checkpoints are never overwritten.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
from pathlib import Path
import random
import sys

from motionfg_learned_motion import (
    FEATURES, features, patch_at, forward, probability, validate,
    binary_model, java_parity,
)
from motionfg_learned_motion_augmented import train as train_augmented, generate_rows as generate_augmented_rows
from motionfg_learned_motion_audit import (
    WIDTH, HEIGHT, MOTIONS, make_source, patch_std, clamp8,
)
from motionfg_neural_fg import RADIUS

SEED = 89175
EPOCHS = 6
SAMPLES_PER_SCENE = 32
PATTERNS = ("noise", "diagonal", "edges", "particles")
NEGATIVE_OFFSETS = (
    (-3, 0), (3, 0), (0, -3), (0, 3),
    (-2, -1), (2, 1), (-1, 2), (1, -2),
    (-1, 0), (1, 0), (0, -1), (0, 1),
)


def make_visibility_pair(pattern: str, seed: int, with_occlusion: bool):
    rng = random.Random(seed)
    background = make_source(pattern, seed)
    orientation = seed % 3
    thickness = 0 if (seed // 3) % 2 else 1
    foreground_mask = [False] * (WIDTH * HEIGHT)
    source = bytearray(background)

    for y in range(2, HEIGHT - 2):
        for x in range(2, WIDTH - 2):
            if orientation == 0:
                on_line = abs(x - (WIDTH // 3 + ((y // 8) % 2))) <= thickness
            elif orientation == 1:
                on_line = abs(y - (HEIGHT // 2 + ((x // 12) % 2))) <= thickness
            else:
                on_line = abs(y - (HEIGHT // 4 + x // 2)) <= thickness
            if on_line:
                k = y * WIDTH + x
                foreground_mask[k] = True
                stripe = 224 if ((x + y + orientation) & 1) == 0 else 34
                source[k] = clamp8(stripe + rng.randint(-12, 12))

    background_motion = rng.choice(MOTIONS)
    foreground_choices = [motion for motion in MOTIONS if motion != background_motion]
    foreground_motion = rng.choice(foreground_choices)
    bg_dx, bg_dy = background_motion
    fg_dx, fg_dy = foreground_motion

    target_foreground = [False] * (WIDTH * HEIGHT)
    for y in range(HEIGHT):
        for x in range(WIDTH):
            if not foreground_mask[y * WIDTH + x]:
                continue
            tx, ty = x + fg_dx, y + fg_dy
            if 0 <= tx < WIDTH and 0 <= ty < HEIGHT:
                target_foreground[ty * WIDTH + tx] = True

    occlusion_mask = [False] * (WIDTH * HEIGHT)
    if with_occlusion:
        ow, oh = rng.randint(4, 8), rng.randint(4, 7)
        ox = rng.randint(5, WIDTH - ow - 5)
        oy = rng.randint(4, HEIGHT - oh - 4)
        for y in range(oy, oy + oh):
            for x in range(ox, ox + ow):
                occlusion_mask[y * WIDTH + x] = True

    target = bytearray(WIDTH * HEIGHT)
    for y in range(HEIGHT):
        for x in range(WIDTH):
            k = y * WIDTH + x
            if occlusion_mask[k]:
                target[k] = rng.randrange(256)
            elif target_foreground[k]:
                sx, sy = x - fg_dx, y - fg_dy
                if 0 <= sx < WIDTH and 0 <= sy < HEIGHT and foreground_mask[sy * WIDTH + sx]:
                    target[k] = source[sy * WIDTH + sx]
                else:
                    target[k] = rng.randrange(256)
            else:
                sx, sy = x - bg_dx, y - bg_dy
                target[k] = background[sy * WIDTH + sx] if (
                    0 <= sx < WIDTH and 0 <= sy < HEIGHT
                ) else rng.randrange(256)

    return (
        bytes(source), bytes(target), foreground_mask, target_foreground,
        occlusion_mask, background_motion, foreground_motion,
    )


def generate_visibility_rows(seed: int, scenes: int):
    rng = random.Random(seed)
    rows = []
    counts = {
        "scenes": scenes,
        "occlusion_scenes": 0,
        "visible_foreground": 0,
        "visible_background": 0,
        "foreground_boundary": 0,
        "unmatched_occluded_source": 0,
        "partially_occluded_positive_patches": 0,
    }
    for scene in range(scenes):
        scene_seed = seed + scene * 41
        pattern = PATTERNS[scene % len(PATTERNS)]
        with_occlusion = scene % 2 == 0
        if with_occlusion:
            counts["occlusion_scenes"] += 1
        source, target, fg_mask, target_fg, occ_mask, bg_motion, fg_motion = (
            make_visibility_pair(pattern, scene_seed, with_occlusion)
        )

        foreground_positions = []
        background_positions = []
        boundary_positions = set()
        for y in range(2, HEIGHT - 2):
            for x in range(2, WIDTH - 2):
                k = y * WIDTH + x
                if fg_mask[k]:
                    foreground_positions.append((x, y))
                    for oy in (-1, 0, 1):
                        for ox in (-1, 0, 1):
                            nx, ny = x + ox, y + oy
                            if (1 <= nx < WIDTH - 1 and 1 <= ny < HEIGHT - 1
                                    and not fg_mask[ny * WIDTH + nx]):
                                boundary_positions.add((nx, ny))
                else:
                    background_positions.append((x, y))
        boundary_positions = sorted(boundary_positions)

        accepted = attempts = 0
        while accepted < SAMPLES_PER_SCENE and attempts < SAMPLES_PER_SCENE * 40:
            attempts += 1
            slot = accepted % 4
            if slot == 0 and foreground_positions:
                pool = foreground_positions
            elif slot == 1 and boundary_positions:
                pool = boundary_positions
            else:
                pool = background_positions
            if not pool:
                continue
            x, y = rng.choice(pool)
            if patch_std(source, x, y) < .02:
                continue

            is_foreground = fg_mask[y * WIDTH + x]
            dx, dy = fg_motion if is_foreground else bg_motion
            tx, ty = x + dx, y + dy
            if not (1 <= tx < WIDTH - 1 and 1 <= ty < HEIGHT - 1):
                continue

            src_patch = patch_at(source, WIDTH, x, y)
            target_index = ty * WIDTH + tx
            center_occluded = occ_mask[target_index] or (
                not is_foreground and target_fg[target_index]
            )
            partial_occlusion = any(
                occ_mask[(ty + oy) * WIDTH + tx + ox]
                for oy in (-1, 0, 1) for ox in (-1, 0, 1)
            )

            if center_occluded:
                counts["unmatched_occluded_source"] += 1
                offsets = list(NEGATIVE_OFFSETS)
                rng.shuffle(offsets)
                added = 0
                for ox, oy in offsets:
                    nx, ny = tx + ox, ty + oy
                    if not (1 <= nx < WIDTH - 1 and 1 <= ny < HEIGHT - 1):
                        continue
                    rows.append((features(src_patch, patch_at(target, WIDTH, nx, ny)), 0.0))
                    added += 1
                    if added == 6:
                        break
                if added < 2:
                    continue
            else:
                rows.append((features(src_patch, patch_at(target, WIDTH, tx, ty)), 1.0))
                offsets = list(NEGATIVE_OFFSETS)
                rng.shuffle(offsets)
                added = 0
                for ox, oy in offsets:
                    nx, ny = tx + ox, ty + oy
                    if not (1 <= nx < WIDTH - 1 and 1 <= ny < HEIGHT - 1):
                        continue
                    rows.append((features(src_patch, patch_at(target, WIDTH, nx, ny)), 0.0))
                    added += 1
                    if added == 3:
                        break
                if added < 2:
                    continue
                if is_foreground:
                    counts["visible_foreground"] += 1
                else:
                    counts["visible_background"] += 1
                    if (x, y) in boundary_positions:
                        counts["foreground_boundary"] += 1
                if partial_occlusion:
                    counts["partially_occluded_positive_patches"] += 1
            accepted += 1

        if accepted != SAMPLES_PER_SCENE:
            raise RuntimeError(
                f"Could not build enough visibility samples for scene {scene}: {accepted}"
            )
    return rows, counts


def train() -> tuple[dict, dict]:
    model, base_report = train_augmented()
    base_rows, base_counts = generate_augmented_rows(SEED + 3000, 24)
    visibility_rows, visibility_counts = generate_visibility_rows(SEED, 64)
    rows = base_rows + visibility_rows
    rng = random.Random(SEED + 1)

    initial_binary = binary_model(model)
    for epoch in range(EPOCHS):
        rng.shuffle(rows)
        rate = .018 / (1 + .2 * epoch)
        for x, target in rows:
            hidden, logit = forward(model, x)
            gradient = probability(logit) - target
            back = [gradient * a * (1 - value * value)
                    for a, value in zip(model["head"], hidden)]
            for j, delta in enumerate(back):
                for k, value in enumerate(x):
                    model["weights"][j][k] -= rate * delta * value
                model["bias"][j] -= rate * delta
            for j, value in enumerate(hidden):
                model["head"][j] -= rate * gradient * value
            model["offset"] -= rate * gradient

    validate(model)
    held_visibility, held_visibility_counts = generate_visibility_rows(SEED + 1000, 16)
    held_base, held_base_counts = generate_augmented_rows(SEED + 2000, 12)
    held = held_visibility + held_base
    held_loss = 0.0
    for x, target in held:
        p = probability(forward(model, x)[1])
        held_loss += -target * math.log(max(1e-12, p)) \
                     -(1 - target) * math.log(max(1e-12, 1 - p))
    held_loss /= len(held)
    final_binary = binary_model(model)
    return model, {
        "schema": 1,
        "seed": SEED,
        "epochs": EPOCHS,
        "training_rows": len(rows),
        "base_replay_rows": len(base_rows),
        "visibility_rows": len(visibility_rows),
        "held_out_rows": len(held),
        "held_out_cross_entropy": held_loss,
        "initial_augmented_binary_sha256": hashlib.sha256(initial_binary).hexdigest(),
        "final_binary_sha256": hashlib.sha256(final_binary).hexdigest(),
        "base_replay_scene_counts": base_counts,
        "visibility_scene_counts": visibility_counts,
        "held_out_visibility_scene_counts": held_visibility_counts,
        "held_out_base_scene_counts": held_base_counts,
        "augmentations": [
            "translation/photometric/affine/target-blur replay from augmented MFM1",
            "independently moving 1px/2px foreground lines over textured backgrounds",
            "foreground-boundary patches and foreground/background motion disagreement",
            "target rectangular occlusion and unmatched-source all-negative candidate sets",
            "partially occluded positive 3x3 patches",
        ],
        "limitations": [
            "Procedural grayscale SDR patch-ranking research only.",
            "No real game capture, HUD segmentation, depth, motion vectors or learned visibility map.",
            "No GLES, XNNPACK, QNN, device latency, energy or thermal qualification.",
        ],
    }


def self_test() -> None:
    a = make_visibility_pair("noise", 12345, True)
    b = make_visibility_pair("noise", 12345, True)
    assert a == b
    source, target, fg, target_fg, occ, _, _ = a
    assert len(source) == len(target) == WIDTH * HEIGHT
    assert any(fg) and any(target_fg) and any(occ)

    rows_a, counts_a = generate_visibility_rows(23456, 6)
    rows_b, counts_b = generate_visibility_rows(23456, 6)
    assert rows_a == rows_b and counts_a == counts_b
    assert len(rows_a) > 0
    assert counts_a["visible_foreground"] > 0
    assert counts_a["visible_background"] > 0
    assert all(len(vector) == FEATURES and label in (0.0, 1.0)
               for vector, label in rows_a)
    model, _ = train_augmented()
    validate(model)
    print("MFM1_VISIBILITY_TRAINER: deterministic thin-foreground/occlusion fixtures passed",
          flush=True)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path)
    parser.add_argument("--classes", type=Path)
    parser.add_argument("--fusion-model", type=Path)
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()
    if args.self_test:
        self_test()
    if args.classes is not None:
        if args.out is None or args.fusion_model is None:
            parser.error("--classes requires --out and --fusion-model")
        java_parity(args.classes, args.out / "motion.json", args.fusion_model)
        print("MFM1_VISIBILITY_JAVA_PARITY: passed", flush=True)
        return 0
    if args.out is not None:
        model, report = train()
        args.out.mkdir(parents=True, exist_ok=True)
        raw = binary_model(model)
        (args.out / "motion.json").write_text(
            json.dumps(model, indent=2, allow_nan=False) + "\n", encoding="utf-8"
        )
        (args.out / "motion.mfm").write_bytes(raw)
        report["binary_sha256"] = hashlib.sha256(raw).hexdigest()
        report["json_sha256"] = hashlib.sha256(
            (args.out / "motion.json").read_bytes()
        ).hexdigest()
        (args.out / "report.json").write_text(
            json.dumps(report, indent=2, allow_nan=False) + "\n", encoding="utf-8"
        )
        print("MFM1_VISIBILITY_TRAINING", json.dumps({
            "training_rows": report["training_rows"],
            "visibility_rows": report["visibility_rows"],
            "held_out_rows": report["held_out_rows"],
            "held_out_cross_entropy": report["held_out_cross_entropy"],
            "binary_sha256": report["binary_sha256"],
        }, sort_keys=True), flush=True)
    elif not args.self_test:
        parser.error("Provide --out or --self-test")
    return 0


if __name__ == "__main__":
    sys.exit(main())

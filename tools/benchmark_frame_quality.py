#!/usr/bin/env python3
"""Build a synthetic FG fixture and score submitted intermediate frames."""

import argparse
import json
import math
from pathlib import Path

WIDTH, HEIGHT = 96, 64
HEADER = f"P5\n{WIDTH} {HEIGHT}\n255\n".encode()
SCENES = ("occlusion", "hud", "cut", "repeat")


def frame(scene, phase):
    for y in range(HEIGHT):
        for x in range(WIDTH):
            background = 32 + ((x * 17 + y * 31 + (x // 4 ^ y // 4) * 13) % 128)
            if scene == "cut":
                yield 255 - background if phase >= 0.5 else background
                continue
            if scene == "hud" and 4 <= x < 22 and 4 <= y < 12:
                yield 235 if (x + y) % 3 else 16
                continue
            offset = 0 if scene == "repeat" else int(phase * 16)
            moving_x = x - offset
            if 24 <= moving_x < 48 and 20 <= y < 44:
                yield 192 + (moving_x + y) % 48
            else:
                yield background


def read_image(path):
    data = path.read_bytes()
    if not data.startswith(HEADER) or len(data) != len(HEADER) + WIDTH * HEIGHT:
        raise ValueError(f"{path}: expected canonical P5 {WIDTH}x{HEIGHT}, maxval 255")
    return data[len(HEADER):]


def generate(root):
    root.mkdir(parents=True, exist_ok=False)
    for scene in SCENES:
        folder = root / scene
        folder.mkdir()
        images = [bytes(frame(scene, phase)) for phase in (0, 0.5, 1)]
        for name, pixels in zip(("input-a", "target", "input-b"), images):
            (folder / f"{name}.pgm").write_bytes(HEADER + pixels)
        (folder / "original.pgm").write_bytes(HEADER + images[0])
        blend = bytes((a + b + 1) // 2 for a, b in zip(images[0], images[2]))
        (folder / "blend.pgm").write_bytes(HEADER + blend)


def error_metrics(errors):
    mae = sum(errors) / len(errors)
    mse = sum(error * error for error in errors) / len(errors)
    psnr = 10 * math.log10(255 ** 2 / mse) if mse else None
    return {"pixels": len(errors), "mae": mae, "psnr_db": psnr, "exact": mse == 0}


def score(scene, reference, candidate):
    errors = [abs(a - b) for a, b in zip(reference, candidate)]
    result = {"frame": error_metrics(errors)}
    if scene == "occlusion":
        bounds = (24, 32, 20, 44)
    elif scene == "hud":
        bounds = (4, 22, 4, 12)
    else:
        return result

    left, right, top, bottom = bounds
    roi = [errors[y * WIDTH + x] for y in range(top, bottom) for x in range(left, right)]
    result["disocclusion" if scene == "occlusion" else "hud"] = error_metrics(roi)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    create = commands.add_parser("generate")
    create.add_argument("fixture", type=Path)
    evaluate = commands.add_parser("score")
    evaluate.add_argument("fixture", type=Path)
    evaluate.add_argument("--candidate", type=Path, help="directory with <scene>.pgm")
    args = parser.parse_args()
    try:
        if args.command == "generate":
            generate(args.fixture)
            return
        report = {}
        for scene in SCENES:
            folder = args.fixture / scene
            reference = read_image(folder / "target.pgm")
            inputs = {name: folder / f"{name}.pgm" for name in ("original", "blend")}
            if args.candidate is not None:
                inputs["candidate"] = args.candidate / f"{scene}.pgm"
            report[scene] = {
                name: score(scene, reference, read_image(path))
                for name, path in inputs.items()
            }
        print(json.dumps(report, indent=2, allow_nan=False))
    except (OSError, ValueError) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()

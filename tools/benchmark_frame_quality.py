#!/usr/bin/env python3
"""Build a synthetic FG fixture and score submitted intermediate frames."""

import argparse
import json
import math
from pathlib import Path

WIDTH, HEIGHT = 96, 64
HEADER = f"P5\n{WIDTH} {HEIGHT}\n255\n".encode()
SCENES = ("occlusion", "hud", "cut", "repeat")
EXTENDED_SCENES = (
    "static", "translation", "diagonal", "rotation", "scaling", "pan",
    "thin-text", "particles", "transparency", "motion-blur", "flash",
    "dropped", "variable-cadence",
)
# Microseconds from the start of each fixture. The sample timeline for
# variable-cadence has a 24 ms gap followed by a 40 ms gap.
DEFAULT_TIMES = (0, 16_000, 32_000)
TIMES = {
    "dropped": (0, 32_000, 64_000),
    "variable-cadence": (24_000, 40_000, 64_000),
}
GLYPHS = ("1110111", "1000100", "1100101", "1000101", "1000111")


def frame(scene, phase):
    if scene in EXTENDED_SCENES:
        return bytes(extended_pixel(scene, phase, x, y)
                     for y in range(HEIGHT) for x in range(WIDTH))
    return bytes(classic_pixels(scene, phase))


def classic_pixels(scene, phase):
    for y in range(HEIGHT):
        for x in range(WIDTH):
            background = texture(x, y)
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


def texture(x, y):
    return 32 + ((x * 17 + y * 31 + (x // 4 ^ y // 4) * 13) % 128)


def layer(x, y, background, opacity=1.0):
    if -12 <= x < 12 and -10 <= y < 10:
        foreground = 185 + (int(x) * 7 + int(y) * 13) % 64
        return round(background + opacity * (foreground - background))
    return background


def extended_pixel(scene, phase, x, y):
    background = texture(x, y)
    local_x = x - 36
    local_y = y - 32
    offset = round(phase * 20)
    if scene == "static":
        return layer(local_x, local_y, background)
    if scene == "pan":
        return texture(x - offset, y)
    if scene == "diagonal":
        return layer(local_x - offset, local_y - round(phase * 12), background)
    if scene == "rotation":
        angle = math.pi * phase / 2
        cosine, sine = math.cos(angle), math.sin(angle)
        return layer(local_x * cosine + local_y * sine,
                     -local_x * sine + local_y * cosine, background)
    if scene == "scaling":
        scale = 1 + phase
        return layer(local_x / scale, local_y / scale, background)
    if scene == "thin-text":
        glyph_x = x - 24 - offset
        glyph_y = y - 26
        if 0 <= glyph_x < 7 and 0 <= glyph_y < 5 and GLYPHS[glyph_y][glyph_x] == "1":
            return 250
        return background
    if scene == "particles":
        for index in range(8):
            particle_x = 20 + index * 6 + round(phase * (6 + index))
            particle_y = 20 + (index * 7) % 24 - round(phase * (index % 4) * 3)
            if (x - particle_x) ** 2 + (y - particle_y) ** 2 <= 2:
                return round(background + (230 - background) * (1 - 0.6 * phase))
        return background
    if scene == "transparency":
        return layer(local_x - offset, local_y, background, opacity=0.45)
    if scene == "motion-blur":
        samples = [layer(local_x - offset + shift, local_y, background)
                   for shift in (-4, -2, 0, 2, 4)]
        return round(sum(samples) / len(samples))
    if scene == "flash":
        return min(255, background + round(180 * (1 - abs(2 * phase - 1))))
    return layer(local_x - offset, local_y, background)


def read_image(path):
    data = path.read_bytes()
    if not data.startswith(HEADER) or len(data) != len(HEADER) + WIDTH * HEIGHT:
        raise ValueError(f"{path}: expected canonical P5 {WIDTH}x{HEIGHT}, maxval 255")
    return data[len(HEADER):]


def generate(root, scenes, extended):
    root.mkdir(parents=True, exist_ok=False)
    timeline = {}
    for scene in scenes:
        folder = root / scene
        folder.mkdir()
        start, target, end = TIMES.get(scene, DEFAULT_TIMES)
        elapsed = target - start
        duration = end - start
        phase = elapsed / duration
        images = [frame(scene, position) for position in (0, phase, 1)]
        timeline[scene] = {
            "input_a_us": start, "target_us": target, "input_b_us": end, "phase": phase,
        }
        for name, pixels in zip(("input-a", "target", "input-b"), images):
            (folder / f"{name}.pgm").write_bytes(HEADER + pixels)
        (folder / "original.pgm").write_bytes(HEADER + images[0])
        blend = bytes((a * (duration - elapsed) + b * elapsed + duration // 2) // duration
                      for a, b in zip(images[0], images[2]))
        (folder / "blend.pgm").write_bytes(HEADER + blend)
    if extended:
        timeline["dropped"]["missing_source_us"] = [32_000]
        timeline["variable-cadence"]["previous_source_us"] = 0
        (root / "timeline.json").write_text(json.dumps(timeline, indent=2) + "\n",
                                           encoding="utf-8")


def error_metrics(errors):
    mae = sum(errors) / len(errors)
    mse = sum(error * error for error in errors) / len(errors)
    psnr = 10 * math.log10(255 ** 2 / mse) if mse else None
    return {"pixels": len(errors), "mae": mae, "psnr_db": psnr, "exact": mse == 0}


def windowed_ssim(reference, candidate):
    # Mean of non-overlapping 8×8 windows, with population moments and L=255.
    c1, c2 = (0.01 * 255) ** 2, (0.03 * 255) ** 2
    values = []
    for top in range(0, HEIGHT, 8):
        for left in range(0, WIDTH, 8):
            indices = [y * WIDTH + x for y in range(top, top + 8)
                       for x in range(left, left + 8)]
            a = [reference[index] for index in indices]
            b = [candidate[index] for index in indices]
            count = len(indices)
            mean_a, mean_b = sum(a) / count, sum(b) / count
            var_a = sum((x - mean_a) ** 2 for x in a) / count
            var_b = sum((y - mean_b) ** 2 for y in b) / count
            cov = sum((x - mean_a) * (y - mean_b) for x, y in zip(a, b)) / count
            values.append(
                ((2 * mean_a * mean_b + c1) * (2 * cov + c2))
                / ((mean_a ** 2 + mean_b ** 2 + c1) * (var_a + var_b + c2))
            )
    return sum(values) / len(values)


def score(scene, reference, candidate):
    errors = [abs(a - b) for a, b in zip(reference, candidate)]
    result = {"frame": error_metrics(errors)}
    result["frame"]["ssim_8x8"] = windowed_ssim(reference, candidate)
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
    create.add_argument("--extended", action="store_true", help="include all scenes and timestamps")
    evaluate = commands.add_parser("score")
    evaluate.add_argument("fixture", type=Path)
    evaluate.add_argument("--candidate", type=Path, help="directory with <scene>.pgm")
    args = parser.parse_args()
    try:
        extended = args.extended if args.command == "generate" else (
            args.fixture / "timeline.json").is_file()
        scenes = SCENES + EXTENDED_SCENES if extended else SCENES
        if args.command == "generate":
            generate(args.fixture, scenes, extended)
            return
        report = {}
        for scene in scenes:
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

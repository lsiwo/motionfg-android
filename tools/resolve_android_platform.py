#!/usr/bin/env python3
"""Resolve an installed Android SDK platform android.jar by its API level.

SDK Manager directory names are not a stable API contract: a platform for API
37 may be installed as android-37.0 rather than android-37. Prefer the
AndroidVersion.ApiLevel metadata in source.properties and use the directory
name only as a fallback for incomplete SDK installations.
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path


def read_properties(path: Path) -> dict[str, str]:
    properties: dict[str, str] = {}
    try:
        lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
    except OSError:
        return properties
    for raw in lines:
        line = raw.strip()
        if not line or line.startswith(("#", "!")):
            continue
        key, separator, value = line.partition("=")
        if not separator:
            key, separator, value = line.partition(":")
        if separator:
            properties[key.strip()] = value.strip()
    return properties


def revision_key(value: str) -> tuple[int, ...]:
    parts = re.findall(r"\d+", value)
    return tuple(int(part) for part in parts) if parts else (0,)


def resolve_android_jar(sdk: Path, api_level: int) -> Path:
    platforms = sdk / "platforms"
    if not platforms.is_dir():
        raise FileNotFoundError(f"Android SDK platforms directory does not exist: {platforms}")

    metadata_matches: list[tuple[bool, tuple[int, ...], str, Path]] = []
    name_fallbacks: list[Path] = []
    for platform_dir in sorted((p for p in platforms.iterdir() if p.is_dir()), key=lambda p: p.name):
        android_jar = platform_dir / "android.jar"
        if not android_jar.is_file():
            continue

        properties = read_properties(platform_dir / "source.properties")
        api_value = properties.get("AndroidVersion.ApiLevel", "")
        if api_value.isdigit():
            if int(api_value) == api_level:
                metadata_matches.append((
                    platform_dir.name == f"android-{api_level}",
                    revision_key(properties.get("Pkg.Revision", "0")),
                    platform_dir.name,
                    android_jar,
                ))
            continue

        # Fallback for SDK mirrors/platform zips that omit source.properties.
        if re.fullmatch(rf"android-{api_level}(?:\.[0-9]+)*", platform_dir.name):
            name_fallbacks.append(android_jar)

    if metadata_matches:
        # Prefer canonical folder name; otherwise use highest package revision,
        # then stable folder ordering to make resolution deterministic.
        metadata_matches.sort(key=lambda item: (item[0], item[1], item[2]), reverse=True)
        return metadata_matches[0][3].resolve()
    if name_fallbacks:
        return name_fallbacks[-1].resolve()

    installed = sorted(p.name for p in platforms.iterdir() if p.is_dir())
    raise FileNotFoundError(
        f"No installed Android SDK platform with AndroidVersion.ApiLevel={api_level} "
        f"was found under {platforms}. Installed platform directories: "
        f"{', '.join(installed) if installed else '(none)'}"
    )


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("sdk", type=Path, help="Android SDK root")
    parser.add_argument("api_level", type=int, help="Android API level (for example 37)")
    args = parser.parse_args()
    try:
        print(resolve_android_jar(args.sdk.expanduser(), args.api_level))
    except (OSError, ValueError) as exc:
        print(f"Android SDK platform resolution failed: {exc}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

#!/usr/bin/env python3
"""Regression tests for resolving SDK platform directories by API metadata."""
from pathlib import Path
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
from resolve_android_platform import resolve_android_jar  # noqa: E402


def add_platform(root: Path, folder: str, api: int | None, revision: str = "1") -> Path:
    directory = root / "platforms" / folder
    directory.mkdir(parents=True)
    (directory / "android.jar").write_bytes(b"fixture")
    if api is not None:
        (directory / "source.properties").write_text(
            f"Pkg.Revision={revision}\nAndroidVersion.ApiLevel={api}\n",
            encoding="utf-8",
        )
    return directory / "android.jar"


with tempfile.TemporaryDirectory(prefix="motionfg-sdk-platform-") as temporary:
    sdk = Path(temporary)
    add_platform(sdk, "android-36", 36)
    api37_variant = add_platform(sdk, "android-37.0", 37)
    assert resolve_android_jar(sdk, 37) == api37_variant.resolve(), (
        "API 37 resolver must accept SDK Manager's android-37.0 folder"
    )
    assert resolve_android_jar(sdk, 36).name == "android.jar"

    canonical = add_platform(sdk, "android-37", 37)
    assert resolve_android_jar(sdk, 37) == canonical.resolve(), (
        "Canonical android-37 folder must be preferred when present"
    )

with tempfile.TemporaryDirectory(prefix="motionfg-sdk-platform-fallback-") as temporary:
    sdk = Path(temporary)
    fallback = add_platform(sdk, "android-37.0", None)
    assert resolve_android_jar(sdk, 37) == fallback.resolve(), (
        "Directory-name fallback must handle a platform zip without source.properties"
    )

with tempfile.TemporaryDirectory(prefix="motionfg-sdk-platform-missing-") as temporary:
    sdk = Path(temporary)
    add_platform(sdk, "android-36", 36)
    try:
        resolve_android_jar(sdk, 37)
    except FileNotFoundError as error:
        assert "AndroidVersion.ApiLevel=37" in str(error)
    else:
        raise AssertionError("A missing requested API level must fail clearly")

print("Android SDK platform resolver smoke test passed: android-37, android-37.0, metadata selection and missing API.")

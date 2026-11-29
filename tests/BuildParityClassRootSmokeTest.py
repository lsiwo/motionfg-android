#!/usr/bin/env python3
"""Regression test for fully qualified Java class descriptors in APK parity."""
from __future__ import annotations

import importlib.util
from pathlib import Path
import tempfile

ROOT = Path(__file__).resolve().parents[1]
COMPARATOR = ROOT / "tools/compare_build_parity.py"
spec = importlib.util.spec_from_file_location("motionfg_compare_build_parity", COMPARATOR)
if spec is None or spec.loader is None:
    raise SystemExit("could not load compare_build_parity.py")
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)

with tempfile.TemporaryDirectory(prefix="motionfg-class-root-") as temp:
    root = Path(temp)
    source_root = root / "app/java/dev/lsiwo/motionfg"
    class_root = root / "javac/classes"
    package_dir = class_root / "dev/lsiwo/motionfg"
    source_root.mkdir(parents=True)
    package_dir.mkdir(parents=True)
    (source_root / "CaptureSessionState.java").write_text(
        "package dev.lsiwo.motionfg; final class CaptureSessionState {}\n",
        encoding="utf-8",
    )
    (package_dir / "CaptureSessionState.class").write_bytes(b"test-class")
    (package_dir / "CaptureSessionState$State.class").write_bytes(b"test-inner-class")

    class_files = module.source_class_files(class_root, source_root)
    expected_paths = {
        "dev/lsiwo/motionfg/CaptureSessionState.class",
        "dev/lsiwo/motionfg/CaptureSessionState$State.class",
    }
    if class_files != expected_paths:
        raise SystemExit(f"package-qualified class paths were not preserved: {sorted(class_files)}")

    descriptors = module.class_file_descriptors(class_files)
    expected_descriptors = {
        "Ldev/lsiwo/motionfg/CaptureSessionState;",
        "Ldev/lsiwo/motionfg/CaptureSessionState$State;",
    }
    if descriptors != expected_descriptors:
        raise SystemExit(f"wrong DEX descriptors: {sorted(descriptors)}")

    # A package folder passed as the class root must fail explicitly rather
    # than silently generating invalid default-package descriptors.
    try:
        module.class_file_descriptors({"CaptureSessionState.class"})
    except SystemExit as exc:
        if "lost its Java package" not in str(exc):
            raise
    else:
        raise SystemExit("package-stripped class root was not rejected")

windows_wrapper = (ROOT / "tools/verify_build_parity.ps1").read_text(encoding="utf-8")
linux_wrapper = (ROOT / "tools/verify_build_parity.sh").read_text(encoding="utf-8")
if "'out/build/classes')" not in windows_wrapper:
    raise SystemExit("Windows parity wrapper must pass the legacy javac classes root")
if "'app/build/intermediates/javac/debug/compileDebugJavaWithJavac/classes')" not in windows_wrapper:
    raise SystemExit("Windows parity wrapper must pass the Gradle javac classes root")
if '--legacy-classes "$project/out/build/classes"' not in linux_wrapper:
    raise SystemExit("Linux parity wrapper must pass the legacy javac classes root")
if '--gradle-classes "$project/app/build/intermediates/javac/debug/compileDebugJavaWithJavac/classes"' not in linux_wrapper:
    raise SystemExit("Linux parity wrapper must pass the Gradle javac classes root")

print("Build parity class-root smoke test passed: package-qualified paths and DEX descriptors are preserved on Windows and Linux.")

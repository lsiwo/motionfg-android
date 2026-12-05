#!/usr/bin/env python3
"""Integration test for the Android core-for-system-modules JDK-image builder."""
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
from build_android_jdk_image import (  # noqa: E402
    build_android_jdk_image,
    host_target_platform,
    module_descriptor,
    packages_in_jar,
)

assert host_target_platform("Linux", "x86_64") == "linux-amd64"
assert host_target_platform("Windows", "AMD64") == "windows-amd64"
assert host_target_platform("Darwin", "arm64") == "macos-aarch64"
assert "exports java.lang;" in module_descriptor(["java.lang", "java.util"])

javac = shutil.which("javac")
if not javac:
    raise SystemExit("javac is required for the Android JDK image integration test")
jdk_home = Path(javac).resolve().parent.parent
exe = ".exe" if sys.platform == "win32" else ""
jmod = jdk_home / "bin" / f"jmod{exe}"
source_jmod = jdk_home / "jmods" / "java.base.jmod"
fixture = ROOT / "tests/fixtures/CompilerNestmateFixture.java"
if not jmod.is_file() or not source_jmod.is_file():
    raise SystemExit("A full JDK (including jmod and jmods/java.base.jmod) is required")

with tempfile.TemporaryDirectory(prefix="motionfg-android-jdk-image-") as temporary:
    work = Path(temporary)
    extracted = work / "extracted"
    result = subprocess.run(
        [str(jmod), "extract", "--dir", str(extracted), str(source_jmod)],
        text=True, capture_output=True, check=False,
    )
    if result.returncode != 0:
        raise SystemExit("Cannot extract the host java.base.jmod:\n" + result.stdout + result.stderr)

    system_modules_jar = work / "core-for-system-modules.jar"
    classes_root = extracted / "classes"
    with zipfile.ZipFile(system_modules_jar, "w", compression=zipfile.ZIP_STORED) as archive:
        for item in sorted(classes_root.rglob("*")):
            if item.is_file():
                archive.write(item, item.relative_to(classes_root).as_posix())

    packages = packages_in_jar(system_modules_jar)
    assert "java.lang" in packages and "java.util" in packages
    image = build_android_jdk_image(system_modules_jar, Path(javac), work / "android-jdk-image")
    assert (image / "lib/modules").is_file()
    assert (image / "lib/jrt-fs.jar").is_file()

    classes = work / "classes"
    classes.mkdir()
    compile_result = subprocess.run(
        [
            javac, "-source", "11", "-target", "11", "--system", str(image),
            "-encoding", "UTF-8", "-d", str(classes), fixture.relative_to(ROOT).as_posix(),
        ],
        text=True, capture_output=True, check=False, encoding="utf-8", cwd=ROOT,
    )
    if compile_result.returncode != 0:
        raise SystemExit("javac could not use the generated --system image:\n" + compile_result.stdout + compile_result.stderr)

    class_file = classes / "CompilerNestmateFixture.class"
    assert class_file.is_file()
    bytecode = class_file.read_bytes()
    major = int.from_bytes(bytecode[6:8], "big")
    assert major == 55, f"Expected Java 11 class version 55, got {major}"

print("Android JDK image smoke test passed: core system jar -> JMOD -> jlink image -> javac --system (class version 55).")

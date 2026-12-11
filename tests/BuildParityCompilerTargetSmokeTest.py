#!/usr/bin/env python3
"""Regression test: legacy and Gradle Java builds must use the same JVM 11 target."""
from pathlib import Path
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
GRADLE = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
WINDOWS = (ROOT / "tools/build_legacy.ps1").read_text(encoding="utf-8")
UNIX = (ROOT / "build.sh").read_text(encoding="utf-8")
PARITY_UNIX = (ROOT / "tools/verify_build_parity.sh").read_text(encoding="utf-8")

assert "sourceCompatibility = JavaVersion.VERSION_11" in GRADLE
assert "targetCompatibility = JavaVersion.VERSION_11" in GRADLE
assert "'-source', '11', '-target', '11'" in WINDOWS
assert "'--system', (Get-ProjectRelativePath $AndroidJdkImage)" in WINDOWS
assert "'-classpath', $AndroidJar" in WINDOWS
assert "build_android_jdk_image.py" in WINDOWS
assert "javac -source 11 -target 11 --system" in UNIX
assert '"$ECJ_JAR" -11 ' in UNIX
assert '--system "$jdk_image" -classpath "$android_jar"' in UNIX
assert "build_android_jdk_image.py" in UNIX
assert "-bootclasspath" not in WINDOWS
assert "-bootclasspath" not in UNIX
assert "-source 8 -target 8" not in UNIX
assert "ANDROID_API_LEVEL:-37" in UNIX
assert "resolve_android_platform.py" in WINDOWS
assert "ANDROID_API_LEVEL=37" in PARITY_UNIX
assert "$ApplicationIdMatch" in WINDOWS and "$ApplicationIdSuffixMatch" in WINDOWS
assert "'--custom-package', $Namespace" in WINDOWS
assert "resolve_android_platform.py" in UNIX
assert "'-source', '8', '-target', '8'" not in WINDOWS

javac = shutil.which("javac")
if not javac:
    raise SystemExit("javac is required by the source verification toolchain")
fixture = ROOT / "tests/fixtures/CompilerNestmateFixture.java"
# javac receives project-relative source paths: the Windows JDK launcher decodes
# command-line arguments with the ANSI code page, so an absolute non-ASCII
# checkout path would arrive as '?' and be rejected as an invalid filename.
fixture_arg = fixture.relative_to(ROOT).as_posix()
with tempfile.TemporaryDirectory(prefix="motionfg-jvm-target-") as tmp:
    temp = Path(tmp)
    legacy_out = temp / "legacy8"
    gradle_out = temp / "gradle11"
    legacy_out.mkdir()
    gradle_out.mkdir()

    legacy = subprocess.run(
        [javac, "-source", "8", "-target", "8", "-encoding", "UTF-8", "-d", str(legacy_out), fixture_arg],
        text=True, capture_output=True, check=False, encoding="utf-8", cwd=ROOT,
    )
    if legacy.returncode != 0:
        raise SystemExit("javac JVM 8 fixture compilation failed:\n" + legacy.stdout + legacy.stderr)

    gradle = subprocess.run(
        [javac, "-source", "11", "-target", "11", "-encoding", "UTF-8", "-d", str(gradle_out), fixture_arg],
        text=True, capture_output=True, check=False, encoding="utf-8", cwd=ROOT,
    )
    if gradle.returncode != 0:
        raise SystemExit("javac JVM 11 fixture compilation failed:\n" + gradle.stdout + gradle.stderr)

    helper = "CompilerNestmateFixture$1.class"
    assert (legacy_out / helper).is_file(), "JVM 8 fixture must reproduce the legacy synthetic access helper"
    assert not (gradle_out / helper).exists(), "JVM 11 nestmate output must not need the JVM 8 helper"

    # The capture state machine used to contain an enum switch. Some javac
    # versions lower it into a compiler-generated CaptureSessionState$1.class
    # switch map while others do not. Strict Gradle/legacy parity must not
    # depend on that implementation detail, so compile the real source and
    # assert the source-level fix produces no such helper.
    capture_source = ROOT / "app/java/dev/lsiwo/motionfg/CaptureSessionState.java"
    capture_out = temp / "capture-state"
    capture_out.mkdir()
    capture = subprocess.run(
        [javac, "-source", "11", "-target", "11", "-encoding", "UTF-8", "-d", str(capture_out),
         capture_source.relative_to(ROOT).as_posix()],
        text=True, capture_output=True, check=False, encoding="utf-8", cwd=ROOT,
    )
    if capture.returncode != 0:
        raise SystemExit("CaptureSessionState JVM 11 fixture compilation failed:\n" + capture.stdout + capture.stderr)
    generated_names = {path.name for path in capture_out.rglob("*.class")}
    assert "CaptureSessionState.class" in generated_names
    assert "CaptureSessionState$State.class" in generated_names
    assert "CaptureSessionState$1.class" not in generated_names, (
        "CaptureSessionState must not create a javac enum-switch helper; use explicit enum identity branches"
    )

print("Build parity compiler-target smoke test passed: JVM 8 access helper behavior is covered and CaptureSessionState no longer relies on compiler-specific enum-switch helpers.")

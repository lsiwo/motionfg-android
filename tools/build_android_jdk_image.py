#!/usr/bin/env python3
"""Build the Android core-library JDK image used by javac --system.

This mirrors the Android Gradle Plugin JdkImageTransform: turn the SDK's
core-for-system-modules.jar into a java.base JMOD, link a minimal JDK image,
and copy the host JDK's jrt-fs.jar into that image. The resulting directory can
be passed to javac/ECJ as --system while android.jar remains on the classpath.
"""
from __future__ import annotations

import argparse
import platform
import re
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

# Keep diagnostics printable on hosts whose ANSI code page cannot encode the
# checkout path; verify.ps1 sets the same mode through the environment.
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(encoding="utf-8")


def run_checked(command: list[str], *, cwd: Path | None = None) -> None:
    result = subprocess.run(command, cwd=cwd, text=True, capture_output=True, check=False)
    if result.stdout:
        print(result.stdout, end="")
    if result.stderr:
        print(result.stderr, end="", file=sys.stderr)
    if result.returncode != 0:
        raise RuntimeError(
            f"Command failed ({result.returncode}): {' '.join(command)}"
        )


def packages_in_jar(system_modules_jar: Path) -> list[str]:
    packages: set[str] = set()
    with zipfile.ZipFile(system_modules_jar) as archive:
        for name in archive.namelist():
            if not name.endswith(".class") or name.startswith("META-INF/"):
                continue
            package_path, separator, _ = name.rpartition("/")
            if not separator:
                continue
            package = package_path.replace("/", ".")
            if package and all(part.isidentifier() for part in package.split(".")):
                packages.add(package)
    if not packages:
        raise ValueError(f"No Java packages found in {system_modules_jar}")
    return sorted(packages)


def module_descriptor(packages: list[str]) -> str:
    lines = ["module java.base {"]
    lines.extend(f"    exports {package};" for package in packages)
    lines.append("}")
    return "\n".join(lines) + "\n"


def host_target_platform(system: str | None = None, machine: str | None = None) -> str:
    host_os = (system or platform.system()).lower()
    if host_os == "darwin":
        host_os = "macos"
    host_arch = (machine or platform.machine()).lower()
    host_arch = {
        "x86_64": "amd64", "amd64": "amd64", "x64": "amd64",
        "arm64": "aarch64", "aarch64": "aarch64",
    }.get(host_arch, host_arch)
    if not host_os or not host_arch or "-" in host_os:
        raise ValueError(f"Unsupported host JDK target platform: {system or platform.system()} / {machine or platform.machine()}")
    return f"{host_os}-{host_arch}"


def resolve_jdk_home(javac: Path) -> Path:
    executable = javac.expanduser().resolve()
    if not executable.is_file():
        raise FileNotFoundError(f"javac executable does not exist: {javac}")
    home = executable.parent.parent
    required = [
        home / "bin" / ("javac.exe" if sys.platform == "win32" else "javac"),
        home / "bin" / ("jmod.exe" if sys.platform == "win32" else "jmod"),
        home / "bin" / ("jlink.exe" if sys.platform == "win32" else "jlink"),
        home / "lib" / "jrt-fs.jar",
    ]
    missing = [path for path in required if not path.is_file()]
    if missing:
        raise FileNotFoundError(
            "The JDK used by javac is incomplete; missing: " + ", ".join(map(str, missing))
        )
    return home


def jdk_version(jdk_home: Path) -> str:
    java = jdk_home / "bin" / ("java.exe" if sys.platform == "win32" else "java")
    result = subprocess.run([str(java), "-version"], text=True, capture_output=True, check=False)
    output = (result.stderr or "") + (result.stdout or "")
    if result.returncode != 0:
        raise RuntimeError(f"Cannot determine JDK version from {java}: {output}")
    match = re.search(r'(?m)(?:openjdk|java) version "([0-9]+(?:\.[0-9]+)*)', output)
    if not match:
        # Modern java --version output uses: openjdk 17.0.21 ...
        match = re.search(r"(?m)^openjdk\s+([0-9]+(?:\.[0-9]+)*)", output)
    if not match:
        raise RuntimeError(f"Cannot parse JDK version output: {output.strip()}")
    return match.group(1)


def build_android_jdk_image(system_modules_jar: Path, javac: Path, output: Path) -> Path:
    system_modules_jar = system_modules_jar.expanduser().resolve()
    if not system_modules_jar.is_file():
        raise FileNotFoundError(
            "Android SDK core-for-system-modules.jar is missing: "
            f"{system_modules_jar}. Reinstall the selected Android SDK Platform."
        )

    jdk_home = resolve_jdk_home(javac)
    bin_dir = jdk_home / "bin"
    exe = ".exe" if sys.platform == "win32" else ""
    javac_bin = bin_dir / f"javac{exe}"
    jmod_bin = bin_dir / f"jmod{exe}"
    jlink_bin = bin_dir / f"jlink{exe}"
    version = jdk_version(jdk_home)
    # The image is consumed locally by javac, so its JMOD target-platform must
    # match the host JDK (jlink requires a recognized OS-ARCH pair). Android's
    # core API surface remains supplied by core-for-system-modules.jar.
    target_platform = host_target_platform()

    output = output.expanduser().resolve()
    work = output.parent / (output.name + "-work")
    if output.exists():
        shutil.rmtree(output)
    if work.exists():
        shutil.rmtree(work)
    (work / "classes").mkdir(parents=True)
    (work / "jmods").mkdir(parents=True)
    # The Windows JDK launcher decodes command-line arguments with the ANSI code
    # page, so absolute non-ASCII paths arrive as '?'. Run every subprocess from
    # the output parent and pass only relative, ASCII path names.
    work_arg = work.name
    output_arg = output.name
    staged_modules = work / "system-modules.jar"
    shutil.copy2(system_modules_jar, staged_modules)

    packages = packages_in_jar(system_modules_jar)
    descriptor = work / "module-info.java"
    descriptor.write_text(module_descriptor(packages), encoding="utf-8", newline="\n")

    # This is the same module-descriptor compilation strategy used by AGP:
    # --system=none plus --patch-module=java.base=<core-for-system-modules.jar>.
    run_checked([
        str(javac_bin),
        "--system=none",
        f"--patch-module=java.base={work_arg}/system-modules.jar",
        "-d", f"{work_arg}/classes",
        f"{work_arg}/module-info.java",
    ], cwd=output.parent)
    module_info_class = work / "classes" / "module-info.class"
    if not module_info_class.is_file():
        raise RuntimeError("javac did not produce module-info.class for Android core libraries")

    module_jar = work / "module.jar"
    with zipfile.ZipFile(module_jar, "w", compression=zipfile.ZIP_STORED) as destination:
        destination.write(module_info_class, "module-info.class")
        with zipfile.ZipFile(system_modules_jar) as source:
            for item in source.infolist():
                if item.is_dir() or item.filename == "module-info.class":
                    continue
                destination.writestr(item, source.read(item.filename))

    jmod_file = work / "jmods" / "java.base.jmod"
    run_checked([
        str(jmod_bin), "create",
        "--module-version", version,
        "--target-platform", target_platform,
        "--class-path", f"{work_arg}/module.jar",
        f"{work_arg}/jmods/java.base.jmod",
    ], cwd=output.parent)
    run_checked([
        str(jlink_bin),
        "--module-path", f"{work_arg}/jmods",
        "--add-modules", "java.base",
        "--output", output_arg,
        "--disable-plugin", "system-modules",
    ], cwd=output.parent)

    target_lib = output / "lib"
    target_lib.mkdir(parents=True, exist_ok=True)
    shutil.copy2(jdk_home / "lib" / "jrt-fs.jar", target_lib / "jrt-fs.jar")
    if not (target_lib / "modules").is_file():
        raise RuntimeError("jlink output is missing lib/modules; Android JDK image is invalid")
    return output


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--system-modules-jar", required=True, type=Path)
    parser.add_argument("--javac", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    try:
        result = build_android_jdk_image(args.system_modules_jar, args.javac, args.output)
    except (OSError, ValueError, RuntimeError, zipfile.BadZipFile) as exc:
        print(f"Android JDK image creation failed: {exc}", file=sys.stderr)
        return 2
    print(result)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

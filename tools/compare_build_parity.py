#!/usr/bin/env python3
"""Compare RC9's legacy and Gradle packaging inputs/metadata without assuming byte-identical APKs."""
from __future__ import annotations

import argparse
import hashlib
import re
import struct
import sys
import zipfile
from pathlib import Path


def fail(message: str) -> None:
    raise SystemExit(f"Build parity failed: {message}")


def _axml_string(strings: list[str], index: int, label: str) -> str | None:
    if index == 0xFFFFFFFF:
        return None
    if index < 0 or index >= len(strings):
        fail(f"Android binary XML string index is out of range in {label}: {index}")
    return strings[index]


def _axml_value(strings: list[str], raw_index: int, data_type: int, data: int, label: str) -> str:
    raw = _axml_string(strings, raw_index, label)
    if raw is not None:
        return raw
    if data_type == 0x03:  # TYPE_STRING
        value = _axml_string(strings, data, label)
        if value is None:
            fail(f"Null string value in Android binary XML: {label}")
        return value
    if data_type == 0x10:  # TYPE_INT_DEC
        return str(data)
    if data_type == 0x11:  # TYPE_INT_HEX
        return str(data)
    if data_type == 0x12:  # TYPE_INT_BOOLEAN
        return "true" if data else "false"
    # References, attributes, colors, dimensions, fractions, and other values
    # can occur in unrelated manifest attributes. Preserve them without making
    # them part of the package/SDK metadata comparison.
    return f"typed:0x{data_type:02x}:{data}"


def parse_binary_manifest(data: bytes, label: str) -> tuple[dict[str, str], set[str]]:
    """Read package, SDK levels and permissions directly from APK binary XML.

    `aapt2 dump badging` formatting is not a stable contract across Build Tools
    versions. The binary AndroidManifest.xml inside each APK is authoritative.
    """
    if len(data) < 8:
        fail(f"Android binary manifest is truncated: {label}")
    file_type, header_size, file_size = struct.unpack_from("<HHI", data, 0)
    if file_type != 0x0003 or header_size < 8 or file_size > len(data) or file_size < header_size:
        fail(f"Invalid Android binary XML header: {label}")

    strings: list[str] = []
    elements: list[tuple[str, dict[str, str]]] = []
    offset = header_size

    def read_length8(position: int) -> tuple[int, int]:
        if position >= file_size:
            fail(f"Truncated UTF-8 string length in {label}")
        first = data[position]
        position += 1
        if first & 0x80:
            if position >= file_size:
                fail(f"Truncated UTF-8 string length in {label}")
            second = data[position]
            position += 1
            return (((first & 0x7F) << 8) | second), position
        return first, position

    def read_length16(position: int) -> tuple[int, int]:
        if position + 2 > file_size:
            fail(f"Truncated UTF-16 string length in {label}")
        first = struct.unpack_from("<H", data, position)[0]
        position += 2
        if first & 0x8000:
            if position + 2 > file_size:
                fail(f"Truncated UTF-16 string length in {label}")
            second = struct.unpack_from("<H", data, position)[0]
            position += 2
            return (((first & 0x7FFF) << 16) | second), position
        return first, position

    while offset + 8 <= file_size:
        chunk_type, chunk_header_size, chunk_size = struct.unpack_from("<HHI", data, offset)
        if chunk_header_size < 8 or chunk_size < chunk_header_size or offset + chunk_size > file_size:
            fail(f"Invalid Android binary XML chunk at offset {offset} in {label}")

        if chunk_type == 0x0001:  # RES_STRING_POOL_TYPE
            if chunk_header_size < 28:
                fail(f"Invalid Android string-pool header in {label}")
            string_count, _style_count, flags, strings_start, _styles_start = struct.unpack_from(
                "<IIIII", data, offset + 8
            )
            offsets_start = offset + chunk_header_size
            offsets_end = offsets_start + string_count * 4
            if offsets_end > offset + chunk_size or strings_start >= chunk_size:
                fail(f"Android string-pool offsets are out of range in {label}")
            string_offsets = struct.unpack_from(
                "<" + ("I" * string_count), data, offsets_start
            ) if string_count else ()
            utf8 = bool(flags & 0x00000100)
            pool_base = offset + strings_start
            for relative in string_offsets:
                position = pool_base + relative
                if position >= offset + chunk_size:
                    fail(f"Android string offset is out of range in {label}")
                if utf8:
                    _utf16_length, position = read_length8(position)
                    byte_length, position = read_length8(position)
                    end = position + byte_length
                    if end > offset + chunk_size:
                        fail(f"Truncated UTF-8 string in {label}")
                    value = data[position:end].decode("utf-8", errors="strict")
                else:
                    char_length, position = read_length16(position)
                    end = position + char_length * 2
                    if end > offset + chunk_size:
                        fail(f"Truncated UTF-16 string in {label}")
                    value = data[position:end].decode("utf-16le", errors="strict")
                strings.append(value)

        elif chunk_type == 0x0102:  # RES_XML_START_ELEMENT_TYPE
            if chunk_header_size < 16 or chunk_size < 36:
                fail(f"Invalid start-element chunk in {label}")
            name_index = struct.unpack_from("<I", data, offset + 20)[0]
            attribute_start, attribute_size, attribute_count = struct.unpack_from(
                "<HHH", data, offset + 24
            )
            element_name = _axml_string(strings, name_index, label)
            if element_name is None:
                fail(f"Null element name in {label}")
            attributes_offset = offset + 16 + attribute_start
            if attribute_size < 20 or attributes_offset + attribute_count * attribute_size > offset + chunk_size:
                fail(f"Invalid attributes in Android element {element_name}: {label}")
            attributes: dict[str, str] = {}
            for index in range(attribute_count):
                attr_offset = attributes_offset + index * attribute_size
                _namespace, attr_name_index, raw_value_index = struct.unpack_from(
                    "<III", data, attr_offset
                )
                value_size, _res0, value_type, value_data = struct.unpack_from(
                    "<HBBI", data, attr_offset + 12
                )
                if value_size < 8:
                    fail(f"Invalid typed attribute value in {label}")
                attribute_name = _axml_string(strings, attr_name_index, label)
                if attribute_name is None:
                    fail(f"Null attribute name in {label}")
                attributes[attribute_name] = _axml_value(
                    strings, raw_value_index, value_type, value_data,
                    f"{label}:{element_name}@{attribute_name}",
                )
            elements.append((element_name, attributes))

        offset += chunk_size

    if offset != file_size:
        fail(f"Android binary XML chunk table does not end at file size: {label}")

    manifest = next((attrs for name, attrs in elements if name == "manifest"), None)
    uses_sdk = next((attrs for name, attrs in elements if name == "uses-sdk"), None)
    if manifest is None:
        fail(f"manifest root element missing in {label}")
    if uses_sdk is None:
        fail(f"uses-sdk element missing in {label}")

    required_manifest_fields = ("package", "versionCode", "versionName")
    missing_manifest = [field for field in required_manifest_fields if field not in manifest]
    if missing_manifest:
        fail(f"manifest metadata missing in {label}: {', '.join(missing_manifest)}")
    required_sdk_fields = ("minSdkVersion", "targetSdkVersion")
    missing_sdk = [field for field in required_sdk_fields if field not in uses_sdk]
    if missing_sdk:
        fail(f"SDK level metadata missing in {label}: {', '.join(missing_sdk)}")

    metadata = {
        "applicationId": manifest["package"],
        "versionCode": manifest["versionCode"],
        "versionName": manifest["versionName"],
        "minSdk": uses_sdk["minSdkVersion"],
        "targetSdk": uses_sdk["targetSdkVersion"],
    }
    permissions = {
        attrs["name"]
        for name, attrs in elements
        if name.startswith("uses-permission") and "name" in attrs
    }
    return metadata, permissions


def apk_metadata(apk: Path) -> tuple[dict[str, str], set[str]]:
    try:
        with zipfile.ZipFile(apk) as archive:
            manifest = archive.read("AndroidManifest.xml")
    except KeyError:
        fail(f"AndroidManifest.xml missing in {apk}")
    return parse_binary_manifest(manifest, str(apk))


def comparable_permissions(
    metadata: dict[str, str], permissions: set[str]
) -> tuple[set[str], set[str]]:
    """Separate the one package-scoped permission generated by AndroidX Core.

    Recent AndroidX Core manifests add
    ``<applicationId>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`` for the
    internal dynamic-receiver compatibility path. The legacy RC9 packaging
    pipeline does not merge AndroidX manifests, while AGP does. It is therefore
    not an application permission regression and must not make the legacy/AGP
    parity check fail. Only this exact package-derived name is normalized; all
    other added or removed permissions remain subject to strict equality.
    """
    application_id = metadata.get("applicationId", "")
    if not application_id:
        fail("applicationId is required to normalize generated manifest permissions")
    generated_name = f"{application_id}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
    generated = permissions & {generated_name}
    application_permissions = permissions - {generated_name}
    return application_permissions, generated

def apk_entries(apk: Path, prefix: str) -> dict[str, str]:
    with zipfile.ZipFile(apk) as archive:
        return {
            name: hashlib.sha256(archive.read(name)).hexdigest()
            for name in sorted(archive.namelist())
            if name.startswith(prefix) and not name.endswith("/")
        }


def source_class_files(class_root: Path, source_root: Path) -> set[str]:
    if not class_root.is_dir():
        fail(f"compiled classes directory does not exist: {class_root}")
    if not source_root.is_dir():
        fail(f"Java source directory does not exist: {source_root}")
    source_names = {path.stem for path in source_root.glob("*.java")}
    found = set()
    top_level_found = set()
    for path in class_root.rglob("*.class"):
        # Ignore generated R classes; the resource compiler is intentionally different
        # between AGP and the legacy aapt2 pipeline.
        if path.name == "R.class" or path.name.startswith("R$"):
            continue
        class_stem = path.stem
        source_owner = next((name for name in source_names if class_stem == name or class_stem.startswith(name + "$")), None)
        if source_owner is not None:
            relative = path.relative_to(class_root).as_posix()
            found.add(relative)
            if class_stem == source_owner:
                top_level_found.add(path.name)
    expected = {f"{name}.class" for name in source_names}
    missing = expected - top_level_found
    if missing:
        fail(f"{class_root} is missing source classes: {sorted(missing)}")
    return found


def class_file_descriptors(class_files: set[str]) -> set[str]:
    """Convert class paths relative to the *classes root* to DEX descriptors.

    The class-root argument must be the javac output root (the directory that
    contains package directories such as ``dev/lsiwo/motionfg``), not the
    package directory itself. Keeping the package path is essential: dropping
    it would incorrectly expect descriptors like ``LAppLocale;`` instead of
    ``Ldev/lsiwo/motionfg/AppLocale;``.
    """
    descriptors: set[str] = set()
    for relative in class_files:
        path = Path(relative)
        if path.is_absolute() or ".." in path.parts or path.suffix != ".class":
            fail(f"invalid relative class file path for DEX comparison: {relative}")
        if len(path.parts) < 2:
            fail(
                "class-root path lost its Java package: "
                f"{relative}; pass the javac output classes root, not the package directory"
            )
        descriptor = "L" + path.with_suffix("").as_posix() + ";"
        descriptors.add(descriptor)
    return descriptors


def dex_defined_classes(data: bytes, label: str) -> set[str]:
    """Read class descriptors from a standard little-endian DEX file."""
    if len(data) < 112 or not data.startswith(b"dex\n") or data[7] != 0:
        fail(f"invalid DEX header in {label}")
    endian_tag = int.from_bytes(data[40:44], "little")
    if endian_tag != 0x12345678:
        fail(f"unsupported DEX endian tag in {label}: 0x{endian_tag:08x}")

    string_count, string_offset = struct.unpack_from("<II", data, 56)
    type_count, type_offset = struct.unpack_from("<II", data, 64)
    class_count, class_offset = struct.unpack_from("<II", data, 96)

    def check_table(offset: int, count: int, width: int, name: str) -> None:
        if count < 0 or offset < 0 or offset + count * width > len(data):
            fail(f"DEX {name} table is out of bounds in {label}")

    check_table(string_offset, string_count, 4, "string_ids")
    check_table(type_offset, type_count, 4, "type_ids")
    check_table(class_offset, class_count, 32, "class_defs")

    def read_uleb128(offset: int) -> tuple[int, int]:
        value = 0
        shift = 0
        for _ in range(5):
            if offset >= len(data):
                fail(f"truncated DEX string data in {label}")
            byte = data[offset]
            offset += 1
            value |= (byte & 0x7f) << shift
            if byte < 0x80:
                return value, offset
            shift += 7
        fail(f"invalid DEX ULEB128 in {label}")

    def read_ascii_string(index: int) -> str:
        if index < 0 or index >= string_count:
            fail(f"DEX string index out of bounds in {label}: {index}")
        string_data_offset = struct.unpack_from("<I", data, string_offset + index * 4)[0]
        _, cursor = read_uleb128(string_data_offset)
        end = data.find(b"\0", cursor)
        if end < 0:
            fail(f"unterminated DEX descriptor string in {label}")
        try:
            return data[cursor:end].decode("ascii")
        except UnicodeDecodeError:
            fail(f"non-ASCII DEX type descriptor in {label}")

    type_string_indexes = [
        struct.unpack_from("<I", data, type_offset + index * 4)[0]
        for index in range(type_count)
    ]
    classes: set[str] = set()
    for index in range(class_count):
        class_index = struct.unpack_from("<I", data, class_offset + index * 32)[0]
        if class_index >= len(type_string_indexes):
            fail(f"DEX class type index out of bounds in {label}: {class_index}")
        classes.add(read_ascii_string(type_string_indexes[class_index]))
    return classes


def apk_dex_classes(apk: Path) -> tuple[list[str], set[str]]:
    with zipfile.ZipFile(apk) as archive:
        dex_names = sorted(
            name for name in archive.namelist()
            if re.fullmatch(r"classes(?:\d+)?\.dex", name)
        )
        if not dex_names:
            fail(f"DEX payload missing in {apk}")
        classes: set[str] = set()
        for name in dex_names:
            classes.update(dex_defined_classes(archive.read(name), f"{apk}!/{name}"))
        return dex_names, classes


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--legacy-apk", type=Path, required=True)
    parser.add_argument("--gradle-apk", type=Path, required=True)
    parser.add_argument("--legacy-classes", type=Path, required=True)
    parser.add_argument("--gradle-classes", type=Path, required=True)
    parser.add_argument("--java-sources", type=Path, required=True)
    args = parser.parse_args()

    for path in (args.legacy_apk, args.gradle_apk):
        if not path.exists():
            fail(f"required build output/tool not found: {path}")

    old_meta, old_permissions = apk_metadata(args.legacy_apk)
    new_meta, new_permissions = apk_metadata(args.gradle_apk)
    if old_meta != new_meta:
        fail(f"APK manifest metadata differs: legacy={old_meta}, Gradle={new_meta}")

    old_application_permissions, old_generated_permissions = comparable_permissions(
        old_meta, old_permissions
    )
    new_application_permissions, new_generated_permissions = comparable_permissions(
        new_meta, new_permissions
    )
    if old_application_permissions != new_application_permissions:
        fail(
            "APK application permission sets differ: "
            f"legacy={sorted(old_application_permissions)}, "
            f"Gradle={sorted(new_application_permissions)}"
        )
    if "android.permission.INTERNET" in new_permissions:
        fail("INTERNET permission was introduced")

    for apk in (args.legacy_apk, args.gradle_apk):
        with zipfile.ZipFile(apk) as archive:
            malformed_assets = [
                name for name in archive.namelist()
                if (name.startswith("assets/") or name.startswith("assets\\")) and "\\" in name
            ]
        if malformed_assets:
            fail(f"asset paths contain Windows backslashes in {apk}: {malformed_assets[:8]}")

    old_assets = apk_entries(args.legacy_apk, "assets/")
    new_assets = apk_entries(args.gradle_apk, "assets/")
    if old_assets != new_assets:
        missing = sorted(set(old_assets) - set(new_assets))
        extra = sorted(set(new_assets) - set(old_assets))
        changed = sorted(k for k in set(old_assets) & set(new_assets) if old_assets[k] != new_assets[k])
        fail(f"APK assets differ; missing={missing}, extra={extra}, changed={changed}")

    old_classes = source_class_files(args.legacy_classes, args.java_sources)
    new_classes = source_class_files(args.gradle_classes, args.java_sources)
    if old_classes != new_classes:
        fail(f"compiled application class coverage differs: legacy-only={sorted(old_classes-new_classes)}, Gradle-only={sorted(new_classes-old_classes)}")

    # The renderer/capture Java core must remain bytecode-compatible across both
    # pipelines. M2.5 intentionally replaces only the three screen Activities
    # with Kotlin/Compose classes, so the complete application descriptor sets
    # are expected to differ. DEX shard names/count are also an implementation detail.
    old_dex, old_dex_classes = apk_dex_classes(args.legacy_apk)
    new_dex, new_dex_classes = apk_dex_classes(args.gradle_apk)
    common_core_descriptors = class_file_descriptors(new_classes)
    old_missing = sorted(common_core_descriptors - old_dex_classes)
    new_missing = sorted(common_core_descriptors - new_dex_classes)
    if old_missing or new_missing:
        fail(
            "shared Java renderer/capture classes are missing from DEX: "
            f"legacy-missing={old_missing}, Gradle-missing={new_missing}"
        )

    legacy_screen_classes = {
        "Ldev/lsiwo/motionfg/MainActivity;",
        "Ldev/lsiwo/motionfg/VideoActivity;",
        "Ldev/lsiwo/motionfg/DemoActivity;",
    }
    missing_legacy_screens = sorted(legacy_screen_classes - old_dex_classes)
    if missing_legacy_screens:
        fail(f"legacy APK is missing its retained Java screen classes: {missing_legacy_screens}")

    compose_screen_classes = {
        "Ldev/lsiwo/motionfg/MainActivity;",
        "Ldev/lsiwo/motionfg/VideoActivity;",
        "Ldev/lsiwo/motionfg/DemoActivity;",
        "Ldev/lsiwo/motionfg/MotionComposeUiKt;",
    }
    missing_compose_screens = sorted(compose_screen_classes - new_dex_classes)
    if missing_compose_screens:
        fail(f"Gradle APK is missing Kotlin/Compose screen classes: {missing_compose_screens}")
    kotlin_classes = {
        name for name in new_dex_classes
        if name.startswith("Lkotlin/") or name.startswith("Lkotlinx/")
    }
    if not kotlin_classes:
        fail("Gradle APK does not contain the Kotlin runtime required by the Compose screens")

    print("Build parity passed:")
    print(f"  applicationId={new_meta['applicationId']} version={new_meta['versionName']} ({new_meta['versionCode']})")
    print(f"  minSdk={new_meta['minSdk']} targetSdk={new_meta['targetSdk']}")
    print(f"  application permissions={len(new_application_permissions)} assets={len(new_assets)} source classes={len(new_classes)}")
    if new_generated_permissions or old_generated_permissions:
        print(
            "  normalized AndroidX generated permissions: "
            f"legacy={sorted(old_generated_permissions)} Gradle={sorted(new_generated_permissions)}"
        )
    print(f"  DEX shards: legacy={len(old_dex)} Gradle={len(new_dex)}")
    print(f"  Shared Java renderer/capture DEX descriptors={len(common_core_descriptors)} (present in both APKs)")
    print(f"  Legacy screens={len(legacy_screen_classes)}; Compose screens={len(compose_screen_classes)}; Kotlin runtime classes={len(kotlin_classes)}")
    print("  Shared Java source-class coverage, renderer/capture DEX descriptors, asset names/content, application permissions and manifest metadata match.")


if __name__ == "__main__":
    try:
        main()
    except (OSError, zipfile.BadZipFile, UnicodeError, struct.error) as exc:
        fail(str(exc))

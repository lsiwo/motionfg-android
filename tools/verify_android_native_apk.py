#!/usr/bin/env python3
"""Verify optional MotionFG JNI libraries inside an already built debug APK."""
import argparse
import hashlib
import json
from pathlib import Path
import struct
import tempfile
import zipfile

from verify_android_native import ABIS, NAME, elf_info, require

ALIGN = 16384
MAX_BYTES = 32 * 1024 * 1024


def verify(apk, manifest):
    require(manifest.get('schema') == 1 and manifest.get('api') == 34
            and manifest.get('status') == 'cross-built-elf-only', 'Unexpected native manifest')
    rows = manifest.get('libraries', [])
    require(isinstance(rows, list) and len(rows) == len(ABIS), 'Manifest ABI count')
    pins = {row['abi']: row for row in rows}
    require(set(pins) == set(ABIS), 'Manifest ABI set')
    expected = {f'lib/{abi}/{NAME}' for abi in ABIS}
    records = []
    with zipfile.ZipFile(apk) as z, apk.open('rb') as raw:
        names = z.namelist()
        require(len(names) == len(set(names)), 'Duplicate ZIP entries')
        require({name for name in names if name.rsplit('/', 1)[-1] == NAME} == expected,
                'APK native ABI/path mismatch')
        for abi in ABIS:
            entry = z.getinfo(f'lib/{abi}/{NAME}')
            pin = pins[abi]
            require(entry.compress_type == zipfile.ZIP_STORED and not entry.flag_bits & 1,
                    f'{abi}: library must be stored and unencrypted')
            require(0 < entry.file_size <= MAX_BYTES and entry.file_size == entry.compress_size
                    and entry.file_size == pin['bytes'], f'{abi}: library size mismatch')
            raw.seek(entry.header_offset)
            head = raw.read(30)
            require(len(head) == 30 and head[:4] == b'PK\x03\x04', f'{abi}: local ZIP header')
            flags, method = struct.unpack_from('<HH', head, 6)
            name_len, extra_len = struct.unpack_from('<HH', head, 26)
            require(flags == entry.flag_bits and method == entry.compress_type
                    and raw.read(name_len) == entry.filename.encode('ascii'), f'{abi}: local ZIP metadata')
            offset = entry.header_offset + 30 + name_len + extra_len
            require(offset % ALIGN == 0, f'{abi}: library ZIP data not 16 KiB aligned')
            data = z.read(entry)
            digest = hashlib.sha256(data).hexdigest()
            require(digest == pin['sha256'], f'{abi}: library SHA-256 mismatch')
            info = elf_info(data, abi)
            require(all(info[k] == pin.get(k) for k in info), f'{abi}: ELF manifest mismatch')
            records.append({'abi': abi, 'bytes': len(data), 'sha256': digest, 'zip_offset': offset, **info})
    return records


def self_test():
    # Synthetic ELF headers only; these bytes are not loadable Android libraries.
    data = {}
    for abi, (cls, machine) in ABIS.items():
        p = bytearray(256)
        p[:7] = b'\x7fELF' + bytes((cls, 1, 1))
        struct.pack_into('<HHI', p, 16, 3, machine, 1)
        if cls == 2:
            struct.pack_into('<Q', p, 32, 64)
            struct.pack_into('<HH', p, 54, 56, 2)
            struct.pack_into('<IIQQQQQQ', p, 64, 1, 5, 0, 0, 0, 256, 256, ALIGN)
            struct.pack_into('<IIQQQQQQ', p, 120, 2, 6, 0, 0, 0, 0, 0, 8)
        else:
            struct.pack_into('<I', p, 28, 64)
            struct.pack_into('<HH', p, 42, 32, 2)
            struct.pack_into('<IIIIIIII', p, 64, 1, 0, 0, 0, 256, 256, 5, 4096)
            struct.pack_into('<IIIIIIII', p, 96, 2, 0, 0, 0, 0, 0, 6, 4)
        data[abi] = bytes(p)
    manifest = {'schema': 1, 'api': 34, 'status': 'cross-built-elf-only', 'libraries': [
        {'abi': abi, 'bytes': len(p), 'sha256': hashlib.sha256(p).hexdigest(), **elf_info(p, abi)}
        for abi, p in data.items()]}

    def write(path, mode):
        with zipfile.ZipFile(path, 'w') as z:
            for i, (abi, p) in enumerate(data.items()):
                if mode == 'missing' and i == 0:
                    continue
                info = zipfile.ZipInfo(f'lib/{abi}/{NAME}')
                if mode == 'compressed' and i == 0:
                    info.compress_type = zipfile.ZIP_DEFLATED
                if not (mode == 'unaligned' and i == 0):
                    pad = (-(z.fp.tell() + 30 + len(info.filename) + 4)) % ALIGN
                    info.extra = struct.pack('<HH', 0xD935, pad) + bytes(pad)
                if mode == 'modified' and i == 0:
                    p = p[:-1] + bytes([p[-1] ^ 1])
                z.writestr(info, p)
            if mode == 'extra':
                z.writestr(f'lib/unknown/{NAME}', b'x')

    def rejected(path, pins):
        try:
            verify(path, pins)
        except ValueError:
            return
        raise AssertionError('Invalid APK accepted')

    with tempfile.TemporaryDirectory() as tmp:
        apk = Path(tmp) / 'fixture.apk'
        write(apk, 'valid')
        assert len(verify(apk, manifest)) == 4
        rejected(apk, {**manifest, 'api': 35})
        rejected(apk, {**manifest, 'libraries': manifest['libraries'][:-1]})
        rejected(apk, {**manifest, 'libraries': [manifest['libraries'][0]] * 4})
        for mode in ('missing', 'compressed', 'unaligned', 'modified', 'extra'):
            write(apk, mode)
            rejected(apk, manifest)
    print('ANDROID_NATIVE_APK: 9 synthetic ZIP/manifest checks passed')


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--self-test', action='store_true')
    p.add_argument('--apk', type=Path)
    p.add_argument('--manifest', type=Path)
    a = p.parse_args()
    if a.self_test:
        self_test()
    if a.apk and a.manifest:
        pins = json.loads(a.manifest.read_text(encoding='utf-8'))
        print('ANDROID_NATIVE_APK', json.dumps(verify(a.apk, pins), sort_keys=True))
    elif a.apk or a.manifest or not a.self_test:
        p.error('Use --self-test or --apk and --manifest')


if __name__ == '__main__':
    main()

"""Run the opt-in GPU probe on a clean, authorized Android test device."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess

APKS = ('MotionFG-2.0-native-reference-debug.apk', 'MotionFG-GPU-probe-test.apk')
PACKAGES = ('dev.lsiwo.motionfg', 'dev.lsiwo.motionfg.test')
RUNNER = PACKAGES[1] + '/dev.lsiwo.motionfg.EngineGpuProbeInstrumentation'


def verify(folder):
    hashes = {}
    for line in (folder / 'APK-SHA256.txt').read_text(encoding='ascii').splitlines():
        match = re.fullmatch(r'([0-9a-f]{64}) [ *](.+)', line)
        if not match or match[2] not in APKS or match[2] in hashes:
            raise ValueError('Unexpected checksum entry')
        hashes[match[2]] = match[1]
    if set(hashes) != set(APKS):
        raise ValueError('Incomplete APK manifest')
    for name in APKS:
        if hashlib.sha256((folder / name).read_bytes()).hexdigest() != hashes[name]:
            raise ValueError('APK checksum mismatch: ' + name)
    return hashes


def passed(output):
    lines = output.splitlines()
    return (sum(x.strip() == 'MOTIONFG_GPU_PROBE: PASS (offscreen fixture, three native SDR phases)' for x in lines) == 1
            and [x.strip() for x in lines if x.startswith('INSTRUMENTATION_CODE:')] == ['INSTRUMENTATION_CODE: -1']
            and not any(x in output for x in ('MOTIONFG_GPU_PROBE: FAIL', 'INSTRUMENTATION_FAILED', 'INSTRUMENTATION_ABORTED', 'shortMsg=')))


def run(folder, out, adb, serial, runner=subprocess.run):
    hashes = verify(folder)
    prefix = [adb] + (['-s', serial] if serial else [])
    def call(*args, timeout=30):
        return runner(prefix + list(args), capture_output=True, text=True, encoding='utf-8', errors='replace', timeout=timeout)
    def checked(*args, timeout=30):
        result = call(*args, timeout=timeout)
        if result.returncode:
            raise RuntimeError('ADB command failed: ' + args[0])
        return result.stdout.strip()
    if checked('get-state') != 'device':
        raise RuntimeError('Device not authorized or ready')
    api = int(checked('shell', 'getprop', 'ro.build.version.sdk'))
    if api < 34:
        raise ValueError('Android 14+ required')
    installed = set(checked('shell', 'pm', 'list', 'packages', '-u').splitlines())
    if any('package:' + name in installed for name in PACKAGES):
        raise RuntimeError('MotionFG already present; use a clean test device. No overwrite or uninstall performed.')
    out.mkdir(parents=True, exist_ok=False)
    report = dict(schema=1, api=api, apk_sha256=hashes, status='INCOMPLETE', scope='offscreen-diagnostic-only')
    def save():
        (out / 'report.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    save()
    try:
        for name in APKS:
            if checked('install', '-R', '-t', str(folder / name), timeout=180).splitlines()[-1:] != ['Success']:
                raise RuntimeError('APK installation not confirmed')
        result = call('shell', 'am', 'instrument', '-w', RUNNER, timeout=120)
        output = result.stdout + '\n' + result.stderr
        (out / 'instrumentation.txt').write_text(output, encoding='utf-8')
        report['status'] = 'PASS_PROBE_ONLY' if result.returncode == 0 and passed(output) else 'FAIL'
    finally:
        save()
    return report


def self_test():
    import tempfile
    from types import SimpleNamespace
    good = 'INSTRUMENTATION_RESULT: stream=\nMOTIONFG_GPU_PROBE: PASS (offscreen fixture, three native SDR phases)\n\nINSTRUMENTATION_CODE: -1\n'
    assert passed(good)
    assert not passed(good.replace('-1', '0'))
    assert not passed(good + 'INSTRUMENTATION_FAILED')
    assert not passed(good + good)
    assert not passed('INSTRUMENTATION_CODE: -1')
    with tempfile.TemporaryDirectory() as tmp:
        folder = Path(tmp)
        for name in APKS:
            (folder / name).write_bytes(name.encode())
        manifest = folder / 'APK-SHA256.txt'
        manifest.write_text(''.join(hashlib.sha256(name.encode()).hexdigest() + '  ' + name + '\n' for name in APKS))
        calls = []
        def mock(args, **kw):
            calls.append(args)
            result = ('device' if args[-1] == 'get-state' else '34' if args[-1] == 'ro.build.version.sdk' else
                      '' if args[-1] == '-u' else 'Performing Streamed Install\nSuccess' if 'install' in args else good)
            return SimpleNamespace(returncode=0, stdout=result, stderr='')
        assert run(folder, folder / 'run', 'adb', 'fixture', mock)['status'] == 'PASS_PROBE_ONLY'
        assert all(x[:3] == ['adb', '-s', 'fixture'] for x in calls)
        assert sum('install' in x and '-R' in x and '-t' in x for x in calls) == 2
        assert not any('-r' in x or 'uninstall' in x for x in calls)
        def occupied(args, **kw):
            if args[-1] == '-u':
                return SimpleNamespace(returncode=0, stdout='package:' + PACKAGES[0], stderr='')
            return mock(args, **kw)
        try: run(folder, folder / 'occupied', 'adb', None, occupied)
        except RuntimeError: pass
        else: raise AssertionError('Existing app not protected')
        assert not (folder / 'occupied').exists()
        (folder / APKS[0]).write_bytes(b'tampered')
        try: verify(folder)
        except ValueError: pass
        else: raise AssertionError('Tampered APK accepted')
    print('GPU_PROBE_RUNNER: checksum, ADB mock and fail-closed verdict fixtures passed')


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--bundle', type=Path, default=Path(__file__).resolve().parent)
    p.add_argument('--out', type=Path)
    p.add_argument('--adb', default='adb')
    p.add_argument('--serial')
    p.add_argument('--install-on-clean-device', action='store_true')
    p.add_argument('--self-test', action='store_true')
    a = p.parse_args()
    if a.self_test:
        self_test()
    if a.install_on_clean_device and a.out:
        result = run(a.bundle, a.out, a.adb, a.serial)
        print(json.dumps(result, indent=2))
        raise SystemExit(0 if result['status'] == 'PASS_PROBE_ONLY' else 1)
    elif not a.self_test:
        p.error('Explicit --install-on-clean-device and --out required')

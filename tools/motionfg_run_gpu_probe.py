"""Run the isolated GPU probe on an authorized Android test device."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import time

APKS = ('MotionFG-GPU-probe-target.apk', 'MotionFG-GPU-probe-test.apk')
PACKAGES = ('dev.lsiwo.motionfg.gpuprobe', 'dev.lsiwo.motionfg.gpuprobe.test')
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


PREPARED_MARKER = 'MOTIONFG_PREPARED_COMPARE: phases=9 solves=3 scope=offscreen-only'


def passed(output, prepared=False):
    lines = output.splitlines()
    comparison = [x.strip() for x in lines if x.strip().startswith('MOTIONFG_PREPARED_COMPARE:')]
    return (comparison == ([PREPARED_MARKER] if prepared else [])
            and [x.strip() for x in lines if x.strip().startswith('MOTIONFG_GPU_TRANSPORT:')] == ['MOTIONFG_GPU_TRANSPORT: PBO_TEXTURE_2D']
            and sum(x.strip() == 'MOTIONFG_GPU_PROBE: PASS (offscreen sequence, nine native SDR phases)' for x in lines) == 1
            and sum(x.strip() == 'MOTIONFG_GPU_SEQUENCE: captures=7 batches=3 phases=9 duplicates=1 gaps=1 resets=1' for x in lines) == 1
            and [x.strip() for x in lines if x.startswith('INSTRUMENTATION_CODE:')] == ['INSTRUMENTATION_CODE: -1']
            and not any(x in output for x in ('MOTIONFG_GPU_PROBE: FAIL', 'INSTRUMENTATION_FAILED', 'INSTRUMENTATION_ABORTED', 'shortMsg=')))


def run(folder, out, adb, serial, runner=subprocess.run, prepared=False, install_only=False):
    if prepared and install_only:
        raise ValueError("Cannot select prepared sequence with install-only")
    hashes = verify(folder)
    prefix = [adb] + (['-s', serial] if serial else [])
    def call(*args, timeout=30):
        return runner(prefix + list(args), capture_output=True, text=True, encoding='utf-8', errors='replace', timeout=timeout)
    def checked(*args, timeout=30):
        result = call(*args, timeout=timeout)
        if result.returncode:
            raise RuntimeError('ADB command failed: ' + args[0] + ' (exit ' + str(result.returncode) + ')')
        return result.stdout.strip()
    if not serial:
        selected = checked('get-serialno')
        if not selected or selected == 'unknown' or any(c.isspace() for c in selected):
            raise RuntimeError('Select a single authorized ADB device')
        prefix.extend(['-s', selected])
    if checked('get-state') != 'device':
        raise RuntimeError('Device not authorized or ready')
    api = int(checked('shell', 'getprop', 'ro.build.version.sdk'))
    if api < 34:
        raise ValueError('Android 14+ required')
    installed = set(checked('shell', 'pm', 'list', 'packages', '-u').splitlines())
    if any('package:' + name in installed for name in PACKAGES):
        raise RuntimeError('GPU probe already present; no overwrite or uninstall performed.')
    out.mkdir(parents=True, exist_ok=False)
    report = dict(schema=2, api=api, apk_sha256=hashes, packages=list(PACKAGES), status='INCOMPLETE', scope='offscreen-diagnostic-only', prepared_sequence=prepared, install_only=install_only, release_qualified=False)
    def save():
        (out / 'report.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    save()
    try:
        report['confirmed_install_commands'] = []
        for name in APKS:
            if checked('install', '-R', '-t', str(folder / name), timeout=180).splitlines()[-1:] != ['Success']:
                raise RuntimeError('APK installation not confirmed')
            report['confirmed_install_commands'].append(name)
            save()
        # Installation is never retried. Only recheck the read-only package
        # inventory, with an explicit bound; a failed check must never permit
        # instrumentation. The same selected device and collision rules apply.
        report['post_install_package_checks'] = []
        confirmed = False
        for attempt in range(3):
            try:
                result = call('shell', 'pm', 'list', 'packages', '-u', timeout=10)
                installed = set(result.stdout.strip().splitlines()) if result.returncode == 0 else set()
                confirmed = result.returncode == 0 and all('package:' + name in installed for name in PACKAGES)
                report['post_install_package_checks'].append({
                    'attempt': attempt + 1, 'returncode': result.returncode,
                    'confirmed': confirmed,
                    # Do not record the complete installed-app inventory.
                    'stderr': result.stderr.strip()[:1024] if result.returncode else ''})
            except subprocess.TimeoutExpired:
                report['post_install_package_checks'].append({
                    'attempt': attempt + 1, 'timeout': True, 'confirmed': False})
            save()
            if confirmed:
                break
            if attempt < 2:
                # A disconnected/unauthorized device is not a retryable
                # package-manager delay. Fail closed without reconnecting.
                if checked('get-state', timeout=5) != 'device':
                    raise RuntimeError('Selected device no longer authorized or ready')
                time.sleep(1)
        if not confirmed:
            raise RuntimeError('Isolated package installation not confirmed after bounded read-only checks')
        if install_only:
            report['status'] = 'INSTALLED_PROBE_ONLY'
            return report
        mode = ['-e', 'preparedSequence', 'true'] if prepared else []
        result = call('shell', 'am', 'instrument', '-w', '-r', *mode, RUNNER, timeout=120)
        report['adb_returncode'] = result.returncode
        output = result.stdout + '\n' + result.stderr
        (out / 'instrumentation.txt').write_text(output, encoding='utf-8')
        report['status'] = 'PASS_PROBE_ONLY' if result.returncode == 0 and passed(output, prepared) else 'FAIL'
    finally:
        save()
    return report


def self_test():
    import tempfile
    from types import SimpleNamespace
    good = 'INSTRUMENTATION_RESULT: stream=\nMOTIONFG_GPU_SEQUENCE: captures=7 batches=3 phases=9 duplicates=1 gaps=1 resets=1\nMOTIONFG_GPU_TRANSPORT: PBO_TEXTURE_2D\nMOTIONFG_GPU_PROBE: PASS (offscreen sequence, nine native SDR phases)\n\nINSTRUMENTATION_CODE: -1\n'
    assert passed(good)
    assert not passed(good.replace('MOTIONFG_GPU_TRANSPORT: PBO_TEXTURE_2D\n',''))
    assert not passed(good.replace('PBO_TEXTURE_2D','PBO_TEXTURE_ARRAY'))
    assert not passed(good.replace('-1', '0'))
    assert not passed(good + 'INSTRUMENTATION_FAILED')
    assert not passed(good + good)
    assert not passed(good.replace('phases=9', 'phases=8'))
    assert not passed('INSTRUMENTATION_CODE: -1')
    prepared_good = good.replace('MOTIONFG_GPU_PROBE: PASS', PREPARED_MARKER+'\nMOTIONFG_GPU_PROBE: PASS')
    assert passed(prepared_good, True)
    assert not passed(good, True)
    assert not passed(prepared_good)
    assert not passed(prepared_good.replace('solves=3', 'solves=2'), True)
    assert not passed(prepared_good+PREPARED_MARKER, True)
    with tempfile.TemporaryDirectory() as tmp:
        folder = Path(tmp)
        for name in APKS:
            (folder / name).write_bytes(name.encode())
        manifest = folder / 'APK-SHA256.txt'
        manifest.write_text(''.join(hashlib.sha256(name.encode()).hexdigest() + '  ' + name + '\n' for name in APKS))
        calls = []
        def mock(args, **kw):
            calls.append(args)
            if args[-1] == '-u':
                result = 'package:dev.lsiwo.motionfg\n'
                if sum('install' in c for c in calls) == 2:
                    result += '\n'.join('package:' + p for p in PACKAGES)
            else:
                result = ('fixture' if args[-1] == 'get-serialno' else 'device' if args[-1] == 'get-state' else
                          '34' if args[-1] == 'ro.build.version.sdk' else 'Performing Streamed Install\nSuccess' if 'install' in args else good)
            return SimpleNamespace(returncode=0, stdout=result, stderr='')
        assert run(folder, folder / 'run', 'adb', None, mock)['status'] == 'PASS_PROBE_ONLY'
        assert calls[0] == ['adb', 'get-serialno']
        assert all(x[:3] == ['adb', '-s', 'fixture'] for x in calls[1:])
        assert sum('install' in x and '-R' in x and '-t' in x for x in calls) == 2
        assert not any(('install' in x and '-r' in x) or 'uninstall' in x for x in calls)
        calls.clear()
        def prepared_mock(args, **kw):
            if 'instrument' in args:
                assert args[-4:] == ['-e', 'preparedSequence', 'true', RUNNER]
                calls.append(args)
                return SimpleNamespace(returncode=0, stdout=prepared_good, stderr='')
            return mock(args, **kw)
        prepared_result = run(folder, folder / 'prepared', 'adb', 'fixture', prepared_mock, prepared=True)
        assert prepared_result['status'] == 'PASS_PROBE_ONLY' and prepared_result['prepared_sequence']
        assert not prepared_result['release_qualified']
        assert any('instrument' in c and '-r' in c for c in calls)
        calls.clear()
        assert run(folder, folder / 'missing-prepared', 'adb', 'fixture', mock, prepared=True)['status'] == 'FAIL'
        calls.clear()
        installed = run(folder, folder / 'install-only', 'adb', 'fixture', mock, install_only=True)
        assert installed['status'] == 'INSTALLED_PROBE_ONLY' and not installed['release_qualified']
        assert not any('instrument' in c for c in calls)
        assert sum('install' in c for c in calls) == 2
        try: run(folder, folder / 'bad-mode', 'adb', 'fixture', mock, prepared=True, install_only=True)
        except ValueError: pass
        else: raise AssertionError('Conflicting modes accepted')
        def occupied(args, **kw):
            if args[-1] == '-u':
                return SimpleNamespace(returncode=0, stdout='package:' + PACKAGES[0], stderr='')
            return mock(args, **kw)
        try: run(folder, folder / 'occupied', 'adb', 'fixture', occupied)
        except RuntimeError: pass
        else: raise AssertionError('Existing probe not protected')
        assert not (folder / 'occupied').exists()
        # A transient post-install query failure must not reinstall or run
        # instrumentation without a successful confirmation.
        calls.clear()
        post_checks = [0]
        def post_install_mock(args, **kw):
            if args[-1] == '-u' and sum('install' in c for c in calls) == 2:
                post_checks[0] += 1
                if post_checks[0] == 1:
                    calls.append(args)
                    return SimpleNamespace(returncode=1, stdout='', stderr='fixture package manager unavailable')
            return mock(args, **kw)
        result = run(folder, folder / 'post-install-recovery', 'adb', 'fixture', post_install_mock)
        assert result['status'] == 'PASS_PROBE_ONLY'
        assert [x['confirmed'] for x in result['post_install_package_checks']] == [False, True]
        assert sum('install' in x for x in calls) == 2
        calls.clear()
        def missing_after_install(args, **kw):
            if args[-1] == '-u' and sum('install' in c for c in calls) == 2:
                calls.append(args)
                return SimpleNamespace(returncode=1, stdout='', stderr='fixture persistent error')
            return mock(args, **kw)
        try:
            run(folder, folder / 'post-install-failure', 'adb', 'fixture', missing_after_install)
        except RuntimeError:
            pass
        else:
            raise AssertionError('Unconfirmed install accepted')
        failure_report = json.loads((folder / 'post-install-failure' / 'report.json').read_text())
        assert failure_report['status'] == 'INCOMPLETE'
        assert len(failure_report['post_install_package_checks']) == 3
        assert sum('install' in x for x in calls) == 2
        assert not any('instrument' in c or 'uninstall' in c for c in calls)
        original = manifest.read_text()
        manifest.write_text(original.replace(APKS[0], 'MotionFG-2.0-native-reference-debug.apk'))
        try: verify(folder)
        except ValueError: pass
        else: raise AssertionError('Legacy bundle accepted')
        manifest.write_text(original)
        (folder / APKS[0]).write_bytes(b'tampered')
        try: verify(folder)
        except ValueError: pass
        else: raise AssertionError('Tampered APK accepted')
    print('GPU_PROBE_RUNNER: coexistence, isolated identities, checksum and ADB mock fixtures passed')


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--bundle', type=Path, default=Path(__file__).resolve().parent)
    p.add_argument('--out', type=Path)
    p.add_argument('--adb', default='adb')
    p.add_argument('--serial')
    p.add_argument('--install-probe', action='store_true')
    mode = p.add_mutually_exclusive_group()
    mode.add_argument('--prepared-sequence', action='store_true')
    mode.add_argument('--install-only', action='store_true')
    p.add_argument('--self-test', action='store_true')
    a = p.parse_args()
    if a.self_test:
        self_test()
    if a.install_probe and a.out:
        result = run(a.bundle, a.out, a.adb, a.serial, prepared=a.prepared_sequence, install_only=a.install_only)
        print(json.dumps(result, indent=2))
        raise SystemExit(0 if result['status'] in ('PASS_PROBE_ONLY', 'INSTALLED_PROBE_ONLY') else 1)
    elif not a.self_test:
        p.error('Explicit --install-probe and --out required')

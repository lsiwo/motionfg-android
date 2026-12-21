"""Run full-resolution offscreen tests on an already installed isolated probe pair."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess

from motionfg_run_gpu_probe import APKS, PACKAGES, RUNNER, verify
from motionfg_full_gpu_report import BUDGETS, PREFIX, SIZES, evaluate, spatial_cost_fixture, TEMPORAL_FIXTURE, ESTIMATED_TEMPORAL_FIXTURE, GPU_FLOW_TEMPORAL_FIXTURE, INTEGRATED_SR_FIXTURE, ROLLING_SR_FIXTURE, exact_spatial_cost_fixture, sr_evidence_fixture, local_history_mask_fixture, cut_fixture, SSIM_FIXTURE, layered_fixture, scripted_fixture
from motionfg_prepared_gpu_report import evaluate as evaluate_prepared, fixture as prepared_fixture


def run(bundle, out, adb, serial, profile, runner=subprocess.run, probe="full"):
    if probe not in ("full", "prepared"):
        raise ValueError("Unknown probe mode")
    if profile not in ('performance', 'native'):
        raise ValueError('Unknown profile')
    hashes = verify(bundle)
    prefix = [adb] + (['-s', serial] if serial else [])

    def call(*args, timeout=30):
        return runner(prefix + list(args), capture_output=True, text=True,
                      encoding='utf-8', errors='replace', timeout=timeout)

    def checked(*args):
        result = call(*args)
        if result.returncode:
            raise RuntimeError('ADB verification failed: ' + args[0])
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

    def verify_installed():
        for name, package in zip(APKS, PACKAGES):
            # Accept exactly one monolithic installed base APK, not a split set.
            path = checked('shell', 'pm', 'path', package)
            if not re.fullmatch(r'package:/data/app/[A-Za-z0-9._~+\-=/]+/base\.apk', path):
                raise RuntimeError('Missing or unsupported installed APK: ' + package)
            remote = path.removeprefix('package:')
            digest = checked('shell', 'sha256sum', remote).split()
            if digest != [hashes[name], remote]:
                raise RuntimeError('Installed APK does not match bundle: ' + package)

    def record_checkpoints(raw):
        # Only complete raw status lines from the selected diagnostic.
        checkpoints = re.findall(
            rf'^INSTRUMENTATION_STATUS: motionfg_gpu_stage=({probe} (?:640x360|1280x720|1920x1080) [a-z_]+)\r?\n',
            raw, re.MULTILINE)
        report['last_observed_checkpoint'] = checkpoints[-1] if checkpoints else None
        report['observed_checkpoint_count'] = len(checkpoints)

    out.mkdir(parents=True, exist_ok=False)
    report = dict(schema=2, api=api, profile=profile, probe=probe, apk_sha256=hashes,
                  installed_before_verified=False, installed_after_verified=False,
                  scope='offscreen-only', status='INCOMPLETE', release_qualified=False)
    try:
        verify_installed()
        report['installed_before_verified'] = True
        result = call('shell', 'am', 'instrument', '-w', '-r', '-e', 'preparedGpu' if probe == 'prepared' else 'fullGpu', 'true',
                      '-e', 'nativeQuality', 'true' if profile == 'native' else 'false', RUNNER, timeout=240)
        output = result.stdout + '\n' + result.stderr
        (out / 'instrumentation.txt').write_text(output, encoding='utf-8')
        report['adb_returncode'] = result.returncode
        record_checkpoints(result.stdout)
        verify_installed()
        report['installed_after_verified'] = True
        if result.returncode:
            raise RuntimeError('Instrumentation command returned failure')
        report['evidence'] = (evaluate_prepared if probe == 'prepared' else evaluate)(output, profile)
        report['status'] = report['evidence']['status']
    except (OSError, ValueError, RuntimeError, subprocess.SubprocessError) as failure:
        report['status'] = 'FAIL'
        report['error_type'] = type(failure).__name__
        if isinstance(failure, subprocess.TimeoutExpired):
            def decode_partial(raw):
                return raw.decode('utf-8', errors='replace') if isinstance(raw, bytes) else (raw or '')

            raw = decode_partial(failure.stdout)
            if 'instrument' in failure.cmd:
                report['error'] = 'ADB timed out; device instrumentation may still be running'
                record_checkpoints(raw)
                log_name = 'instrumentation'
            else:
                report['error'] = 'ADB timed out while verifying installed APKs'
                log_name = 'apk-verification'
            (out / f'{log_name}.partial.txt').write_text(raw, encoding='utf-8')
            (out / f'{log_name}.partial.stderr.txt').write_text(decode_partial(failure.stderr), encoding='utf-8')
        elif isinstance(failure, (RuntimeError, ValueError)):
            report['error'] = str(failure)
    finally:
        (out / 'report.json').write_text(json.dumps(report, indent=2, allow_nan=False) + '\n', encoding='utf-8')
    return report


def self_test(probe="full"):
    import tempfile
    from types import SimpleNamespace

    def fixture(profile):
        if probe == "prepared":
            return prepared_fixture(profile)
        samples = ''.join(f' budget_ns={b},admitted=true,reason=READY,estimate_ns=1000000,submit_to_observed_fence_ns=2000000,within_budget=true' for b in BUDGETS)
        rows = [f'{PREFIX} size={s} profile={profile} estimated_texture_bytes={22*int(s.split("x")[0])*int(s.split("x")[1])} tile=32 levels=3 warmups=8 status=OUTPUT_VERIFIED midpoint_mae=2.0 nearest_mae=10.0 '+samples for s in SIZES]
        rows[0] += ' prepared_budget=UNSUPPORTED,estimate_ns=0,observed_fence_ns=0'
        return '\n'.join(rows+['MOTIONFG_SPATIAL_GPU: cases=9 rgb_channels=4437 max_code_error=1 split_max_code_error=1 split_vs_original=1 block_max_code_error=1 block_vs_original=1 block_vs_split=1 compact_max_code_error=1 compact_vs_block=1 scope=offscreen-only',PREFIX+' groups=3 verified_outputs=3 scope=offscreen-only','INSTRUMENTATION_CODE: -1']+spatial_cost_fixture()+exact_spatial_cost_fixture()+[TEMPORAL_FIXTURE,ESTIMATED_TEMPORAL_FIXTURE,GPU_FLOW_TEMPORAL_FIXTURE,INTEGRATED_SR_FIXTURE,ROLLING_SR_FIXTURE]+sr_evidence_fixture()+local_history_mask_fixture()+cut_fixture()+SSIM_FIXTURE+layered_fixture()+scripted_fixture())

    with tempfile.TemporaryDirectory() as tmp:
        folder = Path(tmp)
        for name in APKS:
            (folder / name).write_bytes(name.encode())
        (folder / 'APK-SHA256.txt').write_text(''.join(hashlib.sha256(n.encode()).hexdigest()+'  '+n+'\n' for n in APKS), encoding='ascii')
        for mode in ('performance', 'native', 'before_mismatch', 'after_mismatch', 'split', 'nonzero', 'wrong_profile', 'timeout', 'unreadable', 'before_timeout', 'after_timeout'):
            calls = []
            profile = 'native' if mode == 'native' else 'performance'

            def mock(args, **kw):
                calls.append(args)
                rc = 0
                if args[-1] == 'get-serialno':
                    stdout = 'fixture'
                elif args[-1] == 'get-state':
                    stdout = 'device'
                elif args[-1] == 'ro.build.version.sdk':
                    stdout = '34'
                elif 'path' in args:
                    assert args[-1] in PACKAGES
                    stdout = 'package:/data/app/~~abc/'+args[-1]+'-abc/base.apk'
                    if mode == 'split':
                        stdout += '\npackage:/data/app/~~abc/extra/split.apk'
                elif 'sha256sum' in args:
                    if mode == 'before_timeout' or (mode == 'after_timeout' and any('instrument' in c for c in calls)):
                        raise subprocess.TimeoutExpired(args, 30, output=b'incomplete digest')
                    index = next(i for i,p in enumerate(PACKAGES) if '/'+p+'-abc/' in args[-1])
                    digest = hashlib.sha256(APKS[index].encode()).hexdigest()
                    if mode == 'before_mismatch' or (mode == 'after_mismatch' and any('instrument' in c for c in calls)):
                        digest = '0'*64
                    if mode == 'unreadable':
                        rc = 1
                    stdout = digest+'  '+args[-1]
                elif 'instrument' in args:
                    assert args[-1] == RUNNER and args[-2] == ('true' if profile == 'native' else 'false')
                    assert '-r' in args and ('preparedGpu' if probe == 'prepared' else 'fullGpu') in args
                    if mode == 'timeout':
                        raise subprocess.TimeoutExpired(args, 240, output=(
                            f'INSTRUMENTATION_STATUS: motionfg_gpu_stage={probe} 640x360 geometry_complete\n'
                            f'INSTRUMENTATION_STATUS: motionfg_gpu_stage={probe} 1280x720 shader_compile_begin\r\n'
                            f'INSTRUMENTATION_STATUS: motionfg_gpu_stage={probe} 1920x1080 truncated'
                        ).encode(), stderr=b'partial stderr')
                    stdout = (f'INSTRUMENTATION_STATUS: motionfg_gpu_stage={probe} 640x360 geometry_complete\n'
                              'INSTRUMENTATION_STATUS_CODE: 2\n' +
                              fixture('native' if mode == 'wrong_profile' else profile))
                    rc = 1 if mode == 'nonzero' else 0
                else:
                    raise AssertionError('Unexpected command')
                return SimpleNamespace(returncode=rc, stdout=stdout, stderr='')

            out = folder / mode
            report = run(folder, out, 'adb', None, profile, mock, probe)
            assert all(c[:3] == ['adb', '-s', 'fixture'] for c in calls[1:])
            assert not any('install' in c or 'uninstall' in c or 'force-stop' in c for c in calls)
            assert not report['release_qualified'] and json.loads((out/'report.json').read_text()) == report
            if mode in ('performance', 'native'):
                assert report['status'] == ('RETAINED_COMPARISON_ONLY' if probe == 'prepared' else 'OUTPUT_COVERAGE_ONLY') and report['installed_after_verified']
                if probe == 'full':
                    assert report['evidence']['local_history_mask_gpu']['rows'][0]['accepted_tiles'] > 0
                    assert report['evidence']['local_history_mask_gpu']['rows'][2]['accepted_tiles'] == 0
                if probe == 'prepared':
                    assert report['evidence']['hash_matched_rgba8_phases'] == 8
                else:
                    assert report['evidence']['quality_improves_nearest_all']
                    assert report['evidence']['prepared_budget']['status'] == 'UNSUPPORTED'
                    assert not report['evidence']['prepared_budget']['rgba8_parity_verified']
                    assert report['evidence']['spatial_gpu']['rgb_channels'] == 4437
                    assert report['evidence']['spatial_gpu']['split_vs_original'] == 1
                    assert report['evidence']['spatial_gpu']['block_vs_split'] == 1
                    assert report['evidence']['spatial_gpu']['compact_vs_block'] == 1
                    assert len(report['evidence']['spatial_cost']['rows']) == 12
                    assert report['evidence']['temporal_gpu']['rgb_channels'] == 15225
                    assert report['evidence']['estimated_temporal_gpu']['rgb_channels'] == 50112
                    assert report['evidence']['gpu_flow_temporal']['rgb_channels'] == 200448
                    assert report['evidence']['integrated_sr_gpu']['rgb_channels'] == 200448
                    assert report['evidence']['rolling_sr_gpu']['retained_builds'] == 12
                    assert report['evidence']['rolling_sr_gpu']['motion_path'] == 'fused'
                    assert report['evidence']['rolling_sr_gpu']['spatial_path'] == 'compact'
                    assert len(report['evidence']['exact_spatial_cost']['rows']) == 6
            else:
                assert report['status'] == 'FAIL' and 'evidence' not in report
            if mode in ('before_mismatch', 'split', 'unreadable'):
                assert not any('instrument' in c for c in calls)
            if mode in ('nonzero', 'after_mismatch', 'after_timeout'):
                assert report['observed_checkpoint_count'] == 1
                assert report['last_observed_checkpoint'] == f'{probe} 640x360 geometry_complete'
            if mode in ('before_timeout', 'after_timeout'):
                assert (out/'apk-verification.partial.txt').read_text() == 'incomplete digest'
                assert not (out/'instrumentation.partial.txt').exists()
            if mode == 'timeout':
                assert (out/'instrumentation.partial.txt').read_text().endswith('1920x1080 truncated')
                assert (out/'instrumentation.partial.stderr.txt').read_text() == 'partial stderr'
                assert report['last_observed_checkpoint'] == f'{probe} 1280x720 shader_compile_begin'
                assert report['observed_checkpoint_count'] == 2
        try:
            run(folder, folder/'performance', 'adb', None, 'performance', mock, probe)
        except FileExistsError:
            pass
        else:
            raise AssertionError('Existing output was not protected')
    print(('PREPARED' if probe == 'prepared' else 'FULL') + '_GPU_RUNNER: 12 mock scenarios passed; no device execution')


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--bundle', type=Path, default=Path(__file__).resolve().parent)
    p.add_argument('--out', type=Path)
    p.add_argument('--adb', default='adb')
    p.add_argument('--serial')
    p.add_argument('--profile', choices=('performance', 'native'), default='performance')
    p.add_argument('--mode', choices=('full','prepared'), default='full')
    p.add_argument('--run-installed-probe', action='store_true')
    p.add_argument('--self-test', action='store_true')
    a = p.parse_args()
    if a.self_test:
        self_test();self_test("prepared")
    if a.run_installed_probe and a.out:
        result = run(a.bundle, a.out, a.adb, a.serial, a.profile, probe=a.mode)
        print(json.dumps(result, indent=2))
        raise SystemExit(0 if result['status'] in ('OUTPUT_COVERAGE_ONLY', 'RETAINED_COMPARISON_ONLY') else 1)
    elif not a.self_test:
        p.error('Explicit --run-installed-probe and --out required')

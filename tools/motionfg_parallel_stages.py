"""Run independent fractional research stages without weakening any quality gate."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import argparse
import os
import subprocess
import sys
import tempfile

STAGES = ('pairs', 'known', 'affine', 'sequence')


def run_stages(script, binary, out, workers):
    if workers not in (2, 3, 4):
        raise ValueError('Parallel workers must be 2, 3 or 4')
    script, binary, out = (Path(p).resolve() for p in (script, binary, out))
    if not script.is_file() or not binary.is_file():
        raise ValueError('Missing stage script or native binary')
    out.mkdir(parents=True, exist_ok=True)
    if any(out.iterdir()):
        raise ValueError('Parallel output directory must be empty')
    with tempfile.TemporaryDirectory(prefix='fractional-stages-', dir=out.parent) as tmp:
        root = Path(tmp)
        def execute(stage):
            target = root / stage
            target.mkdir()
            result = subprocess.run([sys.executable, str(script), '--binary', str(binary),
                                     '--out', str(target), '--stage', stage],
                                    stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                    env={**os.environ, 'PYTHONIOENCODING': 'utf-8'}, timeout=900)
            return stage, result

        with ThreadPoolExecutor(max_workers=workers) as pool:
            results = list(pool.map(execute, STAGES))
        failed = []
        for stage, result in results:
            print('RGB_FRACTIONAL_STAGE', stage, 'exit='+str(result.returncode), flush=True)
            print(result.stdout.decode('utf-8', 'replace'), end='', flush=True)
            if result.returncode:
                failed.append(stage)
        if failed:
            raise RuntimeError('Fractional stages failed: '+', '.join(failed))
        # Validate all relative names before moving any output. Case-insensitive
        # collision protection keeps Windows and Linux report layouts identical.
        files = {}
        for stage in STAGES:
            folder = root / stage
            entries = sorted(p for p in folder.rglob('*') if p.is_file())
            if not entries:
                raise RuntimeError('Stage produced no evidence: '+stage)
            for source in entries:
                relative = source.relative_to(folder)
                key = relative.as_posix().casefold()
                if key in files:
                    raise RuntimeError('Stage output collision: '+str(relative))
                files[key] = (source, relative)
        for source, relative in files.values():
            destination = out / relative
            destination.parent.mkdir(parents=True, exist_ok=True)
            source.replace(destination)
    print('RGB_FRACTIONAL_PARALLEL: all four stages completed', flush=True)


def self_test():
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        script = root / 'fixture.py'
        binary = root / 'binary'
        binary.write_bytes(b'fixture')
        script.write_text('import argparse\nfrom pathlib import Path\n'
                          'p=argparse.ArgumentParser();p.add_argument("--binary");p.add_argument("--out");p.add_argument("--stage");a=p.parse_args()\n'
                          'mode=Path(a.binary).read_text()\n'
                          'if mode=="fail" and a.stage=="known": raise SystemExit(7)\n'
                          'if mode=="empty" and a.stage=="affine": raise SystemExit(0)\n'
                          'name="SAME.json" if mode=="collision" and a.stage=="known" else "same.json" if mode=="collision" and a.stage=="pairs" else a.stage+".json"\n'
                          '(Path(a.out)/name).write_text(a.stage)\n', encoding='utf-8')
        out = root / 'ok'
        run_stages(script, binary, out, 4)
        assert sorted(p.stem for p in out.iterdir()) == sorted(STAGES)
        assert all((out/(stage+'.json')).read_text() == stage for stage in STAGES)
        checks = 2
        for mode, error in (('fail', 'failed'), ('empty', 'no evidence'), ('collision', 'collision')):
            binary.write_text(mode)
            dest = root / mode
            try:
                run_stages(script, binary, dest, 2)
            except RuntimeError as exc:
                assert error in str(exc) and not any(dest.iterdir())
                checks += 1
            else:
                raise AssertionError('Invalid stage result accepted')
        for script_arg, binary_arg, dest, workers in ((script, binary, out, 4), (script, binary, root/'invalid', 1), (script, root/'missing', root/'missing-out', 4)):
            try:
                run_stages(script_arg, binary_arg, dest, workers)
            except ValueError:
                checks += 1
            else:
                raise AssertionError('Invalid stage arguments accepted')
        assert checks == 8
    print('FRACTIONAL_STAGE_RUNNER: 8 offline checks passed')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--self-test', action='store_true', required=True)
    parser.parse_args()
    self_test()

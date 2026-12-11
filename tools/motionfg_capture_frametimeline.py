"""Opt-in ADB FrameTimeline capture. Raw traces stay local; no root or settings changes."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import uuid


def config(seconds):
    if type(seconds) is not int or not 15<=seconds<=120:
        raise ValueError('Capture duration must be 15..120 seconds')
    return (f'duration_ms: {seconds*1000}\n'
            'buffers { size_kb: 65536 fill_policy: DISCARD }\n'
            'data_sources { config { name: "android.surfaceflinger.frametimeline" } }\n')


def run_capture(adb,serial,seconds,out,runner=subprocess.run):
    cfg=config(seconds)
    prefix=[adb]+(['-s',serial] if serial else [])
    def run(*args,timeout=30,data=None):
        return runner(prefix+list(args),input=data,capture_output=True,check=True,timeout=timeout)
    if run('get-state').stdout.strip()!=b'device':raise ValueError('ADB device not ready')
    sdk=int(run('shell','getprop','ro.build.version.sdk').stdout.strip())
    if sdk<34:raise ValueError('Android API 34+ required')
    out.mkdir(parents=True,exist_ok=False)
    remote='/data/misc/perfetto-traces/motionfg-'+uuid.uuid4().hex+'.perfetto-trace'
    trace=out/'capture.perfetto-trace'
    (out/'config.pbtxt').write_text(cfg,encoding='utf-8')
    try:
        run('shell','-T','perfetto','--txt','-c','-','-o',remote,timeout=seconds+60,data=cfg.encode())
        run('pull',remote,str(trace),timeout=120)
        if not trace.is_file() or trace.stat().st_size==0:raise ValueError('Empty trace')
    except (OSError,ValueError,subprocess.SubprocessError) as exc:
        raise RuntimeError('Capture incomplete; possible remote trace: '+remote) from exc
    run('shell','rm','-f',remote)
    manifest=dict(schema=1,scope='frametimeline-diagnostic-only',api=sdk,requested_seconds=seconds,
        trace_bytes=trace.stat().st_size,trace_sha256=hashlib.sha256(trace.read_bytes()).hexdigest(),
        config_sha256=hashlib.sha256(cfg.encode()).hexdigest(),
        provenance_verified=False,trace_complete_verified=False)
    (out/'manifest.json').write_text(json.dumps(manifest,indent=2)+'\n',encoding='utf-8')
    return manifest


def self_test():
    import tempfile
    from types import SimpleNamespace
    calls=[]
    def mock(args,**kwargs):
        calls.append((args,kwargs))
        if args[-1]=='get-state':return SimpleNamespace(stdout=b'device\n')
        if args[-1]=='ro.build.version.sdk':return SimpleNamespace(stdout=b'34\n')
        if 'pull' in args:Path(args[-1]).write_bytes(b'fixture')
        return SimpleNamespace(stdout=b'')
    with tempfile.TemporaryDirectory() as folder:
        out=Path(folder)/'capture';m=run_capture('adb','test-device',15,out,mock)
        assert m['trace_sha256']==hashlib.sha256(b'fixture').hexdigest()
        assert not m['provenance_verified'] and not m['trace_complete_verified']
        assert all(args[:3]==['adb','-s','test-device'] for args,_ in calls)
        assert calls[2][1]['input']==config(15).encode()
        assert calls[3][0][-2]==calls[2][0][-1]==calls[4][0][-1]
        assert calls[4][0][-3:-1]==['rm','-f']
        assert json.loads((out/'manifest.json').read_text())==m
        try:run_capture('adb',None,15,out,mock)
        except FileExistsError:pass
        else:raise AssertionError('Overwrite accepted')
    for seconds in (0,121,True):
        try:config(seconds)
        except ValueError:pass
        else:raise AssertionError('Invalid duration accepted')
    print('FRAMETIMELINE_CAPTURE: mocked ADB and config fixtures passed',flush=True)


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--adb',default='adb');p.add_argument('--serial')
    p.add_argument('--seconds',type=int,default=60);p.add_argument('--out',type=Path);p.add_argument('--self-test',action='store_true');p.add_argument('--print-config',action='store_true')
    args=p.parse_args()
    if args.self_test:self_test()
    if args.print_config:print(config(args.seconds),end='')
    if args.out:print(json.dumps(run_capture(args.adb,args.serial,args.seconds,args.out),indent=2))
    elif not (args.self_test or args.print_config):p.error('Provide --out, --self-test or --print-config')

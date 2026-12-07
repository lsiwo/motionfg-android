"""Validate retained GPU A/B diagnostic output, not presentation or release readiness."""
import argparse
import json
from pathlib import Path
import re
from statistics import median

SIZES = ('640x360', '1280x720', '1920x1080')
PREFIX = 'MOTIONFG_PREPARED_GPU:'
LIMIT = 64 * 1024 * 1024
FORMATS = {32856: 'RGBA8', 34842: 'RGBA16F'}
ROW = re.compile(PREFIX + r' size=(\d+x\d+) profile=(native|performance) texture_bytes=(\d+) output_format=(\d+) multiplier=(\d+) retained_hash_matched_phases=(\d+) baseline_ns=\[(\d+), (\d+), (\d+)\] prepared_ns=\[(\d+), (\d+), (\d+)\]')
SUMMARY = re.compile(PREFIX + r' groups=3 retained_hash_matched_phases=(\d+) scope=offscreen-only')


def evaluate(output, profile):
    if profile not in ('performance', 'native'):
        raise ValueError('Unknown profile')
    lines = [line.strip() for line in output.splitlines()]
    if [line for line in lines if line.startswith('INSTRUMENTATION_CODE:')] != ['INSTRUMENTATION_CODE: -1']:
        raise ValueError('Instrumentation success not confirmed')
    if any(token in output for token in ('INSTRUMENTATION_FAILED', 'INSTRUMENTATION_ABORTED', 'shortMsg=', PREFIX+' FAIL')):
        raise ValueError('Instrumentation failure marker')
    rows = {}
    totals = []
    for line in lines:
        if not line.startswith(PREFIX):
            continue
        summary = SUMMARY.fullmatch(line)
        if summary:
            totals.append(int(summary[1]))
            continue
        match = ROW.fullmatch(line)
        if not match:
            raise ValueError('Malformed or legacy prepared GPU row')
        size, actual_profile = match[1], match[2]
        if size not in SIZES or size in rows or actual_profile != profile:
            raise ValueError('Unexpected or duplicate resolution/profile')
        memory, fmt, multiplier, count = map(int, match.groups()[2:6])
        w, h = map(int, size.split('x'))
        if not (1 <= count <= 3 and multiplier == count+1 and fmt in FORMATS):
            raise ValueError('Invalid phase count or format')
        if not (w*h*(22+8*(count-1)) <= memory <= LIMIT):
            raise ValueError('Invalid conservative texture estimate')
        baseline = list(map(int, match.groups()[6:9]))
        prepared = list(map(int, match.groups()[9:12]))
        if not all(0 < sample <= 2**63-1 for sample in baseline+prepared):
            raise ValueError('Invalid completion timing')
        b, p = median(baseline), median(prepared)
        rows[size] = dict(size=size, multiplier=multiplier, texture_bytes=memory,
                          output_format=FORMATS[fmt], hash_matched_rgba8_phases=count,
                          baseline_ns=baseline, prepared_ns=prepared,
                          baseline_median_ns=b, prepared_median_ns=p,
                          observed_speedup=b/p, prepared_faster=p<b)
    if set(rows) != set(SIZES) or totals != [sum(row['hash_matched_rgba8_phases'] for row in rows.values())]:
        raise ValueError('Incomplete or inconsistent retained output coverage')
    return dict(schema=1, scope='offscreen-only-three-samples-per-variant', profile=profile,
                status='RETAINED_COMPARISON_ONLY', hash_matched_rgba8_phases=totals[0],
                rows=[rows[size] for size in SIZES], release_qualified=False)


def fixture(profile):
    rows = []
    for size, count in zip(SIZES, (3, 3, 2)):
        w, h = map(int, size.split('x'))
        rows.append(f'{PREFIX} size={size} profile={profile} texture_bytes={w*h*(23+8*(count-1))} output_format=34842 multiplier={count+1} retained_hash_matched_phases={count} baseline_ns=[3000000, 4000000, 5000000] prepared_ns=[2000000, 3000000, 1000000]')
    return '\n'.join(rows+[PREFIX+' groups=3 retained_hash_matched_phases=8 scope=offscreen-only','INSTRUMENTATION_CODE: -1'])


def self_test():
    good = fixture('performance')
    result = evaluate(good, 'performance')
    assert result['hash_matched_rgba8_phases'] == 8 and all(r['observed_speedup']==2 for r in result['rows']) and not result['release_qualified']
    assert evaluate(fixture('native'), 'native')['profile']=='native'
    slower = evaluate(good.replace('prepared_ns=[2000000, 3000000, 1000000]', 'prepared_ns=[6000000, 7000000, 8000000]',1),'performance')
    assert not slower['rows'][0]['prepared_faster'] and slower['status']=='RETAINED_COMPARISON_ONLY'
    lines = good.splitlines()
    bad = [good.replace('groups=3','groups=2'), good.replace('retained_hash_matched_phases=8','retained_hash_matched_phases=9'),
           good.replace('multiplier=4','multiplier=2',1), good.replace('output_format=34842','output_format=123',1),
           good.replace('texture_bytes=8985600','texture_bytes=1',1), good.replace('prepared_ns=[2000000','prepared_ns=[0',1),
           good.replace('prepared_ns=[2000000','prepared_ns=[9223372036854775808',1),
           good.replace('prepared_ns=[2000000, 3000000, 1000000]','prepared_ns=[2000000]',1),
           good.replace('profile=performance','profile=native',1), good.replace('INSTRUMENTATION_CODE: -1','INSTRUMENTATION_CODE: 0'),
           good+'\nINSTRUMENTATION_FAILED', good+'\n'+lines[0], '\n'.join(lines[1:]), good+'\n'+lines[-2],
           good.replace('retained_hash_matched_phases=3','hash_matched_phases=3',1)]
    for invalid in bad:
        assert invalid != good
        try:
            evaluate(invalid,'performance')
        except ValueError:
            pass
        else:
            raise AssertionError('Invalid evidence accepted')
    print('PREPARED_GPU_REPORT: 18 evidence fixtures passed')


if __name__ == '__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--self-test',action='store_true');p.add_argument('--log',type=Path);p.add_argument('--out',type=Path)
    p.add_argument('--profile',choices=('performance','native'),default='performance')
    a=p.parse_args()
    if a.self_test:self_test()
    if a.log and a.out:
        result=evaluate(a.log.read_text(encoding='utf-8'),a.profile)
        with a.out.open('x',encoding='utf-8') as f:json.dump(result,f,indent=2,allow_nan=False);f.write('\n')
    elif not a.self_test:p.error('Provide --log and --out or --self-test')

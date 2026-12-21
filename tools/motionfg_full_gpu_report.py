"""Validate complete full-resolution offscreen GPU probe evidence, not release readiness."""
import argparse
import json
import math
from pathlib import Path
import re
from statistics import median

SIZES = ('640x360', '1280x720', '1920x1080')
BUDGETS = (8333333, 16666667, 33333333)
LIMIT = 64 * 1024 * 1024
PREFIX = 'MOTIONFG_FULL_GPU:'
SAMPLE = re.compile(r' budget_ns=(\d+),admitted=(true|false),reason=([A-Z_]+),estimate_ns=(\d+),submit_to_observed_fence_ns=(\d+),within_budget=(true|false)')
ROW = re.compile(r'MOTIONFG_FULL_GPU: size=(\d+x\d+) profile=(native|performance) estimated_texture_bytes=(\d+) tile=(\d+) levels=(\d+) warmups=(\d+) status=OUTPUT_VERIFIED midpoint_mae=([0-9.eE+-]+) nearest_mae=([0-9.eE+-]+) (.*)')
PREPARED_BUDGET = re.compile(r' prepared_budget=(UNSUPPORTED|TIMING_NOT_READY|PARITY_VERIFIED),estimate_ns=(\d+),observed_fence_ns=(\d+)')
RELAXED_DEADLINE_NS = 2_000_000_000


def prepared_budget_evidence(tail, size):
    if size != '640x360':
        if tail:
            raise ValueError('Unexpected trailing timing evidence')
        return None
    m = PREPARED_BUDGET.fullmatch(tail)
    if not m:
        raise ValueError('Missing or malformed prepared budget verdict')
    status, estimated, elapsed = m.groups()
    estimated, elapsed = int(estimated), int(elapsed)
    verified = status == 'PARITY_VERIFIED'
    if verified:
        if not (0 < estimated <= RELAXED_DEADLINE_NS - 2_000_000 and 0 < elapsed <= RELAXED_DEADLINE_NS):
            raise ValueError('Invalid prepared budget timing evidence')
    elif estimated != 0 or elapsed != 0:
        raise ValueError('Rejected prepared budget cannot claim execution timing')
    return dict(status=status, resolution=size, estimated_work_ns=estimated if verified else None,
                observed_fence_ns=elapsed if verified else None, rgba8_parity_verified=verified,
                relaxed_deadline_ns=RELAXED_DEADLINE_NS, realtime_qualified=False)


REASONS = {'READY', 'COST_MODEL_WARMING_UP', 'DEADLINE_EXPIRED', 'INVALID_SOURCE_TIMESTAMP', 'SOURCE_TOO_OLD', 'MANDATORY_WORK_EXCEEDS_BUDGET'}


SPATIAL_MODES = ('direct', 'split', 'block', 'compact')
SPATIAL_COST = re.compile(r'MOTIONFG_SPATIAL_COST: scale=([234]) mode=(direct|split|block|compact) source=32x24 samples=3 max_code_error=([01]) submit_ns=(\d+:\d+:\d+) observed_ns=(\d+:\d+:\d+) scope=offscreen-only')


def spatial_cost_evidence(lines):
    rows = {}
    for line in lines:
        if not line.startswith('MOTIONFG_SPATIAL_COST:'):
            continue
        m = SPATIAL_COST.fullmatch(line)
        if not m:
            raise ValueError('Malformed spatial cost evidence')
        scale, mode, error, submit, observed = m.groups()
        key = (int(scale), mode)
        if key in rows:
            raise ValueError('Duplicate spatial cost evidence')
        submit = list(map(int, submit.split(':')))
        observed = list(map(int, observed.split(':')))
        if any(s <= 0 or o < s for s, o in zip(submit, observed)):
            raise ValueError('Invalid spatial cost interval')
        rows[key] = dict(scale=key[0], mode=mode, max_code_error=int(error),
                         submit_ns=submit, observed_ns=observed,
                         median_submit_ns=median(submit), median_observed_ns=median(observed))
    expected = [(s, m) for s in (2, 3, 4) for m in SPATIAL_MODES]
    if set(rows) != set(expected):
        raise ValueError('Missing spatial cost evidence')
    return dict(source=[32,24], samples_per_mode=3, rows=[rows[k] for k in expected],
                scope='offscreen-only', realtime_qualified=False)


def spatial_cost_fixture():
    return [f'MOTIONFG_SPATIAL_COST: scale={s} mode={m} source=32x24 samples=3 max_code_error=0 submit_ns=100:200:300 observed_ns=200:400:600 scope=offscreen-only'
            for s in (2,3,4) for m in SPATIAL_MODES]


def temporal_gpu_evidence(lines):
    rows = [line for line in lines if line.startswith('MOTIONFG_TEMPORAL_GPU:')]
    if len(rows) != 1:
        raise ValueError('Missing or duplicate temporal GPU evidence')
    m = re.fullmatch(r'MOTIONFG_TEMPORAL_GPU: cases=15 rgb_channels=15225 max_code_error=([01]) cpu_rejected_cases=9 cpu_mixed_cases=3 scope=offscreen-only', rows[0])
    if not m:
        raise ValueError('Invalid temporal GPU evidence')
    return dict(cases=15,rgb_channels=15225,max_code_error=int(m.group(1)),
                cpu_rejected_cases=9,cpu_mixed_cases=3,scope='offscreen-only',realtime_qualified=False)


TEMPORAL_FIXTURE = 'MOTIONFG_TEMPORAL_GPU: cases=15 rgb_channels=15225 max_code_error=1 cpu_rejected_cases=9 cpu_mixed_cases=3 scope=offscreen-only'


ESTIMATED_TEMPORAL_FIXTURE = 'MOTIONFG_ESTIMATED_TEMPORAL_GPU: cases=9 rgb_channels=50112 max_code_error=1 cpu_trusted_samples=100 cpu_moving_samples=30 cpu_accepted_blocks=5 cpu_flat_fallbacks=3 scope=offscreen-only'

def estimated_temporal_evidence(lines):
    rows = [line for line in lines if line.startswith('MOTIONFG_ESTIMATED_TEMPORAL_GPU:')]
    if len(rows) != 1:
        raise ValueError('Missing or duplicate estimated temporal GPU evidence')
    m = re.fullmatch(r'MOTIONFG_ESTIMATED_TEMPORAL_GPU: cases=9 rgb_channels=50112 max_code_error=([01]) cpu_trusted_samples=(\d+) cpu_moving_samples=(\d+) cpu_accepted_blocks=(\d+) cpu_flat_fallbacks=3 scope=offscreen-only', rows[0])
    if not m:
        raise ValueError('Invalid estimated temporal GPU evidence')
    error, trusted, moving, blocks = map(int,m.groups())
    if not (0 < moving <= trusted <= 11136 and 0 < blocks <= 1152):
        raise ValueError('Contradictory estimated temporal CPU evidence')
    return dict(cases=9,rgb_channels=50112,max_code_error=error,cpu_trusted_samples=trusted,
                cpu_moving_samples=moving,cpu_accepted_blocks=blocks,cpu_flat_fallbacks=3,
                scope='offscreen-only',realtime_qualified=False)

GPU_FLOW_TEMPORAL_FIXTURE = 'MOTIONFG_GPU_FLOW_TEMPORAL: cases=9 rgb_channels=200448 max_code_error=1 static_trusted=10 moving_trusted=0 flat_fallbacks=3 encoded_cases=0 float_cases=9 scope=offscreen-only'

def gpu_flow_temporal_evidence(lines):
    rows = [line for line in lines if line.startswith('MOTIONFG_GPU_FLOW_TEMPORAL:')]
    if len(rows) != 1:
        raise ValueError('Missing or duplicate GPU flow temporal evidence')
    m = re.fullmatch(r'MOTIONFG_GPU_FLOW_TEMPORAL: cases=9 rgb_channels=200448 max_code_error=([01]) static_trusted=(\d+) moving_trusted=(\d+) flat_fallbacks=3 encoded_cases=(\d+) float_cases=(\d+) scope=offscreen-only', rows[0])
    if not m:
        raise ValueError('Malformed GPU flow temporal evidence')
    error, static, moving, encoded, signed = map(int,m.groups())
    if not (0 < static <= 22272 and 0 <= moving <= 22272 and encoded + signed == 9):
        raise ValueError('Contradictory GPU flow temporal evidence')
    return dict(cases=9,rgb_channels=200448,max_code_error=error,static_trusted=static,moving_trusted=moving,
                flat_fallbacks=3,encoded_cases=encoded,float_cases=signed,scope='offscreen-only',realtime_qualified=False)

INTEGRATED_SR_FIXTURE = 'MOTIONFG_INTEGRATED_SR_GPU: cases=9 rgb_channels=200448 max_code_error=1 vs_hybrid=1 scope=offscreen-only'

def integrated_sr_evidence(lines):
    rows = [line for line in lines if line.startswith('MOTIONFG_INTEGRATED_SR_GPU:')]
    if len(rows) != 1:
        raise ValueError('Missing or duplicate integrated SR evidence')
    m = re.fullmatch(r'MOTIONFG_INTEGRATED_SR_GPU: cases=9 rgb_channels=200448 max_code_error=([01]) vs_hybrid=([01]) scope=offscreen-only', rows[0])
    if not m:
        raise ValueError('Invalid integrated SR evidence')
    return dict(cases=9,rgb_channels=200448,max_code_error=int(m.group(1)),vs_hybrid=int(m.group(2)),
                scope='offscreen-only',realtime_qualified=False)

ROLLING_SR_FIXTURE = 'MOTIONFG_ROLLING_SR_GPU: pairs=9 rgb_channels=200448 retained_builds=12 rebuilt_builds=18 max_code_error=0 motion_path=fused spatial_path=compact scope=offscreen-only'

def rolling_sr_evidence(lines):
    rows = [line for line in lines if line.startswith('MOTIONFG_ROLLING_SR_GPU:')]
    if len(rows) != 1:
        raise ValueError('Missing or duplicate rolling SR parity evidence')
    m = re.fullmatch(ROLLING_SR_FIXTURE.replace('max_code_error=0','max_code_error=([01])'), rows[0])
    if not m:
        raise ValueError('Invalid rolling SR parity evidence')
    return dict(pairs=9,rgb_channels=200448,retained_builds=12,rebuilt_builds=18,max_code_error=int(m.group(1)),
                motion_path='fused',spatial_path='compact',scope='offscreen-only',realtime_qualified=False)

def exact_spatial_cost_fixture():
    return [f'MOTIONFG_EXACT_SPATIAL_COST: scale={s} mode={m} samples=3 max_code_error=0 submit_ns=100:200:300 observed_ns=200:400:600 scope=offscreen-only'
            for s in (2,3,4) for m in ('cached','compact')]

def exact_spatial_cost_evidence(lines):
    rows = {}
    pattern = re.compile(r'MOTIONFG_EXACT_SPATIAL_COST: scale=([234]) mode=(cached|compact) samples=3 max_code_error=([01]) submit_ns=(\d+:\d+:\d+) observed_ns=(\d+:\d+:\d+) scope=offscreen-only')
    for line in lines:
        if not line.startswith('MOTIONFG_EXACT_SPATIAL_COST:'):
            continue
        m = pattern.fullmatch(line)
        if not m:
            raise ValueError('Invalid exact spatial cost evidence')
        scale,mode,error,submit,observed = m.groups()
        key = (int(scale),mode)
        submit,observed = [list(map(int,x.split(':'))) for x in (submit,observed)]
        if key in rows or any(a<=0 or b<a for a,b in zip(submit,observed)):
            raise ValueError('Duplicate or contradictory exact spatial timing')
        rows[key] = dict(scale=key[0],mode=mode,max_code_error=int(error),submit_ns=submit,observed_ns=observed,
                         median_submit_ns=median(submit),median_observed_ns=median(observed))
    keys = [(s,m) for s in (2,3,4) for m in ('cached','compact')]
    if set(rows)!=set(keys):
        raise ValueError('Incomplete exact spatial cost evidence')
    return dict(source=[32,24],samples_per_mode=3,rows=[rows[k] for k in keys],
                scope='offscreen-only',realtime_qualified=False)

SR_IDENTITY_PREFIX = 'MOTIONFG_SR_MOTION_IDENTITY:'
SR_FLOW_PREFIX = 'MOTIONFG_PRODUCTION_FLOW_SR:'
LOCAL_HISTORY_MASK_PREFIX = 'MOTIONFG_LOCAL_HISTORY_MASK_GPU:'
SR_IDENTITY = re.compile(r'MOTIONFG_SR_MOTION_IDENTITY: size=(\d+x\d+) identity=PASS reset=(PASS|NOT_RUN_GEOMETRY) scope=offscreen-only')
SR_FLOW = re.compile(r'MOTIONFG_PRODUCTION_FLOW_SR: mode=([0123]) rgb_channels=9216 accepted_blocks=(\d+) expected_changed=(\d+) actual_changed=(\d+) scene_cut=(true|false) max_code_error=([01])(?: trusted_moving=(\d+))? scope=offscreen-only')


def sr_identity_evidence(lines):
    rows = {}
    for line in lines:
        if not line.startswith(SR_IDENTITY_PREFIX):
            continue
        m = SR_IDENTITY.fullmatch(line)
        if not m:
            raise ValueError('Malformed SR identity evidence')
        size, reset = m.groups()
        if size not in SIZES or size in rows or reset != ('PASS' if size == '640x360' else 'NOT_RUN_GEOMETRY'):
            raise ValueError('Wrong, duplicate or incomplete SR identity/reset evidence')
        rows[size] = dict(size=size, identity_verified=True, reset_verified=reset == 'PASS')
    if set(rows) != set(SIZES):
        raise ValueError('Missing SR identity evidence')
    return dict(rows=[rows[s] for s in SIZES], scope='offscreen-only', realtime_qualified=False)


def production_flow_sr_evidence(lines):
    rows = {}
    for line in lines:
        if not line.startswith(SR_FLOW_PREFIX):
            continue
        m = SR_FLOW.fullmatch(line)
        if not m:
            raise ValueError('Malformed production flow SR evidence')
        mode, blocks, expected, actual, cut, error, trusted = m.groups()
        mode, blocks, expected, actual, error = map(int, (mode, blocks, expected, actual, error))
        cut = cut == 'true'
        if mode == 3:
            if cut or trusted is None or not 0 <= int(trusted) <= 3072:
                raise ValueError('Invalid moderate-contrast translation evidence')
        elif trusted is not None:
            raise ValueError('Unexpected translation control count')
        if mode in rows or not (0 <= blocks <= 768 and 0 <= expected <= 12*blocks and 0 <= actual <= 12*blocks):
            raise ValueError('Duplicate or contradictory production flow SR counts')
        if (mode == 2 or cut) and blocks != 0:
            raise ValueError('Flat/scene-cut history must be rejected')
        if blocks == 0 and (expected or actual or error):
            raise ValueError('Rejected history must preserve exact spatial output')
        rows[mode] = dict(mode=mode, rgb_channels=9216, accepted_blocks=blocks,
                          expected_changed=expected, actual_changed=actual, scene_cut=cut,
                          max_code_error=error)
        if mode == 3:
            rows[mode]['trusted_moving'] = int(trusted)
    if set(rows) != {0, 1, 2, 3}:
        raise ValueError('Missing production flow SR evidence')
    # Zero trusted moving blocks is an honest negative result, not a quality pass.
    return dict(rows=[rows[m] for m in range(4)], scope='offscreen-only',
                moving_output_changed=rows[1]['actual_changed'] > 0,
                moderate_translation_output_changed=rows[3]['actual_changed'] > 0, realtime_qualified=False)



LOCAL_HISTORY_MASK = re.compile(r'MOTIONFG_LOCAL_HISTORY_MASK_GPU: mode=([0-3]) tiles=(\d+) accepted_tiles=(\d+) accepted_pixels=(\d+) flow_rejected_tiles=(\d+) residual_rejected_tiles=(\d+) trusted_pixels=(\d+) max_accepted_residual=([0-9]+(?:\.[0-9]+)?) mismatches=(\d+) scope=offscreen-only')


def local_history_mask_evidence(lines):
    rows = {}
    for line in lines:
        if not line.startswith(LOCAL_HISTORY_MASK_PREFIX):
            continue
        m = LOCAL_HISTORY_MASK.fullmatch(line)
        if not m:
            raise ValueError('Malformed local history-mask GPU evidence')
        mode, tiles, accepted, pixels, flow_rejected, residual_rejected, trusted, residual, mismatches = m.groups()
        mode, tiles, accepted, pixels, flow_rejected, residual_rejected, trusted, mismatches = map(
            int, (mode, tiles, accepted, pixels, flow_rejected, residual_rejected, trusted, mismatches))
        residual = float(residual)
        if mode in rows or tiles != 48 or not (0 <= accepted <= 48):
            raise ValueError('Duplicate or out-of-range local history-mask evidence')
        if pixels != accepted * 64 or flow_rejected + residual_rejected + accepted != tiles:
            raise ValueError('Contradictory local history-mask tile accounting')
        if not (pixels <= trusted <= 3072 and math.isfinite(residual) and 0.0 <= residual <= 0.02):
            raise ValueError('Invalid local history-mask trust/residual evidence')
        if mismatches != 0 or (accepted == 0 and residual != 0.0):
            raise ValueError('Local history-mask GLES/CPU parity failed')
        if mode == 0 and accepted == 0:
            raise ValueError('Static local history-mask positive control is vacuous')
        if mode == 2 and (accepted != 0 or trusted != 0):
            raise ValueError('Flat local history-mask fallback must reject all history')
        rows[mode] = dict(mode=mode, tiles=tiles, accepted_tiles=accepted, accepted_pixels=pixels,
                          flow_rejected_tiles=flow_rejected, residual_rejected_tiles=residual_rejected,
                          trusted_pixels=trusted, max_accepted_residual=residual,
                          mismatches=mismatches, scope='offscreen-only', realtime_qualified=False)
    if set(rows) != {0, 1, 2, 3}:
        raise ValueError('Missing local history-mask GPU evidence')
    return dict(rows=[rows[m] for m in range(4)], threshold_linear_srgb=0.02,
                scale=2, flow_tile=8, local_subtile=4, output_pixels=3072,
                scope='offscreen-only', realtime_qualified=False)


def local_history_mask_fixture():
    return [
        'MOTIONFG_LOCAL_HISTORY_MASK_GPU: mode=0 tiles=48 accepted_tiles=20 accepted_pixels=1280 flow_rejected_tiles=12 residual_rejected_tiles=16 trusted_pixels=1900 max_accepted_residual=0.010000 mismatches=0 scope=offscreen-only',
        'MOTIONFG_LOCAL_HISTORY_MASK_GPU: mode=1 tiles=48 accepted_tiles=2 accepted_pixels=128 flow_rejected_tiles=30 residual_rejected_tiles=16 trusted_pixels=250 max_accepted_residual=0.015000 mismatches=0 scope=offscreen-only',
        'MOTIONFG_LOCAL_HISTORY_MASK_GPU: mode=2 tiles=48 accepted_tiles=0 accepted_pixels=0 flow_rejected_tiles=48 residual_rejected_tiles=0 trusted_pixels=0 max_accepted_residual=0.000000 mismatches=0 scope=offscreen-only',
        'MOTIONFG_LOCAL_HISTORY_MASK_GPU: mode=3 tiles=48 accepted_tiles=0 accepted_pixels=0 flow_rejected_tiles=48 residual_rejected_tiles=0 trusted_pixels=0 max_accepted_residual=0.000000 mismatches=0 scope=offscreen-only',
    ]

def sr_evidence_fixture():
    return [f'{SR_IDENTITY_PREFIX} size={s} identity=PASS reset={"PASS" if s == "640x360" else "NOT_RUN_GEOMETRY"} scope=offscreen-only' for s in SIZES] + [
        f'{SR_FLOW_PREFIX} mode=0 rgb_channels=9216 accepted_blocks=8 expected_changed=5 actual_changed=5 scene_cut=false max_code_error=1 scope=offscreen-only',
        f'{SR_FLOW_PREFIX} mode=1 rgb_channels=9216 accepted_blocks=2 expected_changed=1 actual_changed=1 scene_cut=false max_code_error=0 scope=offscreen-only',
        f'{SR_FLOW_PREFIX} mode=2 rgb_channels=9216 accepted_blocks=0 expected_changed=0 actual_changed=0 scene_cut=false max_code_error=0 scope=offscreen-only',
        f'{SR_FLOW_PREFIX} mode=3 rgb_channels=9216 accepted_blocks=0 expected_changed=0 actual_changed=0 scene_cut=false max_code_error=0 trusted_moving=0 scope=offscreen-only']


def sr_evidence_self_test():
    good = sr_evidence_fixture()
    assert sr_identity_evidence(good)['rows'][0]['reset_verified']
    assert production_flow_sr_evidence(good)['moving_output_changed']
    no_motion = good.copy()
    no_motion[4] = no_motion[4].replace('accepted_blocks=2 expected_changed=1 actual_changed=1', 'accepted_blocks=0 expected_changed=0 actual_changed=0')
    assert not production_flow_sr_evidence(no_motion)['moving_output_changed']
    cut = no_motion.copy()
    cut[4] = cut[4].replace('scene_cut=false', 'scene_cut=true')
    assert production_flow_sr_evidence(cut)['rows'][1]['scene_cut']
    bad = [good[:i]+good[i+1:] for i in range(len(good))]
    bad += [good+[r] for r in good]
    for i, old, new in [(0,'reset=PASS','reset=NOT_RUN_GEOMETRY'), (1,'reset=NOT_RUN_GEOMETRY','reset=PASS'),
                        (2,'1920x1080','1920x1081'), (3,'accepted_blocks=8','accepted_blocks=769'),
                        (3,'expected_changed=5','expected_changed=97'), (3,'actual_changed=5','actual_changed=97'),
                        (4,'scene_cut=false','scene_cut=true'), (4,'rgb_channels=9216','rgb_channels=9215'),
                        (4,'max_code_error=0','max_code_error=2'), (5,'accepted_blocks=0','accepted_blocks=1'),
                        (5,'actual_changed=0','actual_changed=1'), (5,'expected_changed=0','expected_changed=1'),
                        (5,'max_code_error=0','max_code_error=1'), (4,'mode=1','mode=3'),
                        (6,'trusted_moving=0','trusted_moving=3073'), (6,' trusted_moving=0',''),
                        (6,'scene_cut=false','scene_cut=true'), (3,' scope=offscreen-only',' trusted_moving=1 scope=offscreen-only')]:
        fixture = good.copy()
        assert old in fixture[i]
        fixture[i] = fixture[i].replace(old,new)
        bad.append(fixture)
    for fixture in bad:
        try:
            sr_identity_evidence(fixture)
            production_flow_sr_evidence(fixture)
        except ValueError:
            pass
        else:
            raise AssertionError('Invalid SR evidence accepted')
    return 3, len(bad)


CUT_ROI = (640-32)*(360-32)
CUT_PREFIX = 'MOTIONFG_LOW_CONTRAST_CUT:'
CUT_ROW = re.compile(CUT_PREFIX +
    r' fixture=(IDENTICAL_CONTROL|HARD_CUT) roi_pixels=(\d+) older=(\d+) newer=(\d+) neither=(\d+) scope=offscreen-only')


def cut_fixture():
    return [f'{CUT_PREFIX} fixture=IDENTICAL_CONTROL roi_pixels={CUT_ROI} older={CUT_ROI} newer=0 neither=0 scope=offscreen-only',
            f'{CUT_PREFIX} fixture=HARD_CUT roi_pixels={CUT_ROI} older=0 newer={CUT_ROI-125} neither=125 scope=offscreen-only']


def cut_evidence(lines):
    rows = {}
    for line in lines:
        if not line.startswith(CUT_PREFIX):
            continue
        match = CUT_ROW.fullmatch(line)
        if not match:
            raise ValueError('Malformed low-contrast cut observation')
        kind, *counts = match.groups()
        total, older, newer, neither = map(int, counts)
        if kind in rows or total != CUT_ROI or older+newer+neither != total:
            raise ValueError('Contradictory low-contrast cut observation')
        if kind == 'IDENTICAL_CONTROL' and older != total:
            raise ValueError('Identical frame control was changed')
        rows[kind] = dict(roi_pixels=total, older=older, newer=newer, neither=neither)
    if set(rows) != {'IDENTICAL_CONTROL','HARD_CUT'}:
        raise ValueError('Missing low-contrast cut observation')
    return dict(rows=rows, scope='offscreen-only', release_qualified=False)


SSIM_PREFIX = 'MOTIONFG_TRANSLATION_SSIM:'
SSIM_FIXTURE = [SSIM_PREFIX + f' shift={shift} windows=3000 reference=1.0 render=0.95 endpoint=0.55 scope=offscreen-only'
                for shift in (2,4,6)]


def translation_ssim(lines):
    rows = {}
    token = r'(-?[0-9.eE+\-]+)'
    pattern = re.compile(SSIM_PREFIX + r' shift=([246]) windows=(3000) reference='+token+
                         r' render='+token+r' endpoint='+token+r' scope=offscreen-only')
    for line in lines:
        if not line.startswith(SSIM_PREFIX):
            continue
        match = pattern.fullmatch(line)
        if not match:
            raise ValueError('Malformed translation SSIM observation')
        shift, windows = int(match[1]), int(match[2])
        reference, render, endpoint = map(float, match.groups()[2:])
        if shift in rows or not (abs(reference-1) < 1e-8 and -1 <= endpoint < .95 and -1 <= render <= 1):
            raise ValueError('Contradictory translation SSIM evidence')
        rows[shift] = dict(shift=shift, phase=shift/8, windows=windows, reference=reference,
                           render=render, endpoint=endpoint, improves_endpoint=render>endpoint)
    if set(rows) != {2,4,6}:
        raise ValueError('Missing translation phase')
    return dict(rows=[rows[k] for k in sorted(rows)], scope='offscreen-only',
                release_qualified=False)


LAYERED_PREFIX = 'MOTIONFG_LAYERED_EDGE:'
LAYERED_BANDS = ('TRAIL_REVEALED', 'TRAIL_FOREGROUND', 'LEAD_COVERED', 'LEAD_BACKGROUND')
LAYERED_ROW = re.compile(LAYERED_PREFIX + r' shift=(4|8|12) band=([A-Z_]+) pixels=(\d+)'
                         r' wrong_layer=(\d+) outside_gamuts=(\d+) rgb_sad=(\d+) scope=offscreen-only')


def layered_edges(lines):
    rows = {}
    for line in lines:
        if not line.startswith(LAYERED_PREFIX):
            continue
        match = LAYERED_ROW.fullmatch(line)
        if not match or match[2] not in LAYERED_BANDS:
            raise ValueError('Malformed layered edge observation')
        shift, band = int(match[1]), match[2]
        changed = band in ('TRAIL_REVEALED', 'LEAD_COVERED')
        pixels, wrong, outside, sad = map(int, match.groups()[2:])
        expected = 160 * (shift if changed else 16 - shift)
        # Opposite layer implies an error of >=81 codes in each channel;
        # out-of-gamut samples differ by >=1 code. These are geometry and
        # input-code invariants, not an adjustable renderer quality threshold.
        if ((shift, band) in rows or pixels != expected or wrong + outside > pixels
                or not 3*81*wrong + outside <= sad <= 3*255*pixels):
            raise ValueError('Contradictory layered edge observation')
        rows[shift, band] = dict(phase=shift/16, band=band, pixels=pixels, wrong_layer=wrong,
                                 outside_gamuts=outside, rgb_sad=sad, rgb_mae=sad/(3*pixels),
                                 held_a_wrong_layer=pixels if changed else 0,
                                 held_b_wrong_layer=0 if changed else pixels)
    keys = [(s, b) for s in (4, 8, 12) for b in LAYERED_BANDS]
    if set(rows) != set(keys):
        raise ValueError('Incomplete layered edge coverage')
    return dict(rows=[rows[k] for k in keys], geometry='640x360/dx16/opaque-textured-sprite',
                scope='offscreen-only', release_qualified=False)


def layered_fixture():
    return [f'{LAYERED_PREFIX} shift={shift} band={band} pixels={160*(shift if i%2==0 else 16-shift)}'
            ' wrong_layer=0 outside_gamuts=0 rgb_sad=0 scope=offscreen-only'
            for shift in (4,8,12) for i,band in enumerate(LAYERED_BANDS)]


SCRIPTED_PREFIX = 'MOTIONFG_SCRIPTED_CUT:'
SCRIPTED_TICKS = (3,4,6,8,9)
SCRIPTED_ROW = re.compile(SCRIPTED_PREFIX + r' tick=([34689]) expected_source=([AB]) changed=(\d+)'
                          r' shared=(\d+) expected=(\d+) opposite=(\d+) other=(\d+) shared_wrong=(\d+) scope=offscreen-only')


def scripted_fixture():
    return [f'{SCRIPTED_PREFIX} tick={tick} expected_source={"A" if tick<6 else "B"} changed=115154'
            ' shared=115246 expected=115154 opposite=0 other=0 shared_wrong=0 scope=offscreen-only'
            for tick in SCRIPTED_TICKS]


def scripted_cut_evidence(lines):
    rows = {}
    for line in lines:
        if not line.startswith(SCRIPTED_PREFIX):
            continue
        m = SCRIPTED_ROW.fullmatch(line)
        if not m:
            raise ValueError('Malformed scripted cut evidence')
        tick, source = int(m[1]), m[2]
        changed, shared, expected, opposite, other, shared_wrong = map(int,m.groups()[2:])
        if (tick in rows or source != ('A' if tick<6 else 'B') or (changed,shared)!=(115154,115246)
                or expected+opposite+other!=changed or shared_wrong>shared):
            raise ValueError('Contradictory scripted cut observation')
        rows[tick] = dict(phase=tick/12, expected_source=source, changed=changed, shared=shared,
                          expected=expected, opposite=opposite, other=other, shared_wrong=shared_wrong)
    if set(rows)!=set(SCRIPTED_TICKS):
        raise ValueError('Incomplete scripted cut coverage')
    # This is an exact, predeclared discrete edit with known A/B truth, not an
    # SSIM acceptance cutoff or a claim about arbitrary cuts in real footage.
    bad=[(t,rows[t]['opposite'],rows[t]['other'],rows[t]['shared_wrong']) for t in SCRIPTED_TICKS
         if rows[t]['opposite'] or rows[t]['other'] or rows[t]['shared_wrong']]
    if bad:
        raise ValueError(f'Scripted contrast cut was not preserved (tick, opposite, other, shared_wrong): {bad}')
    return dict(rows=[rows[t] for t in SCRIPTED_TICKS], script='switch-at-midpoint/orthogonal-stripes',
                scope='offscreen-only', release_qualified=False)


def evaluate(output, profile):
    if profile not in ('native', 'performance'):
        raise ValueError('Unknown profile')
    lines = [line.strip() for line in output.splitlines()]
    if [line for line in lines if line.startswith('INSTRUMENTATION_CODE:')] != ['INSTRUMENTATION_CODE: -1']:
        raise ValueError('Instrumentation success not confirmed')
    if any(token in output for token in ('INSTRUMENTATION_FAILED', 'INSTRUMENTATION_ABORTED', 'shortMsg=', PREFIX+' FAIL')):
        raise ValueError('Instrumentation failure marker')
    summary = PREFIX+' groups=3 verified_outputs=3 scope=offscreen-only'
    if lines.count(summary) != 1:
        raise ValueError('Incomplete output coverage')
    spatial = [line for line in lines if line.startswith('MOTIONFG_SPATIAL_GPU:')]
    if len(spatial) != 1:
        raise ValueError('Missing or duplicate spatial GPU evidence')
    sm = re.fullmatch(r'MOTIONFG_SPATIAL_GPU: cases=9 rgb_channels=4437 max_code_error=([01]) split_max_code_error=([01]) split_vs_original=([01]) block_max_code_error=([01]) block_vs_original=([01]) block_vs_split=([01]) compact_max_code_error=([01]) compact_vs_block=([01]) scope=offscreen-only', spatial[0])
    if not sm:
        raise ValueError('Invalid spatial GPU parity evidence')
    rows = {}
    for line in lines:
        if not line.startswith(PREFIX) or line == summary:
            continue
        m = ROW.fullmatch(line)
        if not m:
            raise ValueError('Malformed or incomplete GPU row')
        size, actual_profile, memory, tile, levels, warm, error, nearest, timing = m.groups()
        memory, tile, levels, warm = map(int, (memory, tile, levels, warm))
        error, nearest = float(error), float(nearest)
        if size not in SIZES or size in rows or actual_profile != profile:
            raise ValueError('Unexpected or duplicate resolution/profile')
        w, h = map(int, size.split('x'))
        if not (22*w*h <= memory <= LIMIT and tile in (8,16,32,64) and 1 <= levels <= 6 and 1 <= warm <= 16):
            raise ValueError('Invalid memory or warmup evidence')
        if not (math.isfinite(error) and math.isfinite(nearest) and 0 <= error <= 255 and 0 < nearest <= 255):
            raise ValueError('Invalid MAE')
        samples = []
        # Java inserts one space before the first sample; row separator consumes one.
        timing = ' ' + timing.strip()
        pos = 0
        for budget in BUDGETS:
            m = SAMPLE.match(timing, pos)
            if not m:
                raise ValueError('Missing timing sample')
            b, admitted, reason, estimate, elapsed, within = m.groups()
            b, estimate, elapsed = map(int, (b, estimate, elapsed))
            admitted, within = admitted == 'true', within == 'true'
            if b != budget or elapsed <= 0 or reason not in REASONS or admitted != (reason == 'READY') or (admitted and estimate <= 0):
                raise ValueError('Invalid timing evidence')
            if within != (admitted and elapsed <= budget):
                raise ValueError('Contradictory deadline verdict')
            samples.append(dict(budget_ns=b, admitted=admitted, reason=reason, estimated_work_ns=estimate,
                                observed_fence_ns=elapsed, within_budget=within))
            pos = m.end()
        prepared = prepared_budget_evidence(timing[pos:], size)
        rows[size] = dict(size=size, estimated_texture_bytes=memory, tile=tile, levels=levels, warmups=warm,
                          midpoint_mae=error, nearest_mae=nearest, improves_nearest=error<nearest, samples=samples,
                          prepared_budget=prepared)
    if set(rows) != set(SIZES):
        raise ValueError('Missing resolution')
    ordered = [rows[size] for size in SIZES]
    return dict(schema=20, scripted_cut=scripted_cut_evidence(lines), layered_edges=layered_edges(lines), translation_ssim=translation_ssim(lines), low_contrast_cut=cut_evidence(lines), sr_motion_identity=sr_identity_evidence(lines), production_flow_sr=production_flow_sr_evidence(lines), local_history_mask_gpu=local_history_mask_evidence(lines), exact_spatial_cost=exact_spatial_cost_evidence(lines), rolling_sr_gpu=rolling_sr_evidence(lines), integrated_sr_gpu=integrated_sr_evidence(lines), gpu_flow_temporal=gpu_flow_temporal_evidence(lines), estimated_temporal_gpu=estimated_temporal_evidence(lines), temporal_gpu=temporal_gpu_evidence(lines), spatial_cost=spatial_cost_evidence(lines), spatial_gpu=dict(cases=9,rgb_channels=4437,max_code_error=int(sm.group(1)),split_max_code_error=int(sm.group(2)),split_vs_original=int(sm.group(3)),block_max_code_error=int(sm.group(4)),block_vs_original=int(sm.group(5)),block_vs_split=int(sm.group(6)),compact_max_code_error=int(sm.group(7)),compact_vs_block=int(sm.group(8)),scope='offscreen-only',realtime_qualified=False), prepared_budget=rows['640x360']['prepared_budget'], scope='offscreen-only-single-sample-per-budget', profile=profile,
                status='OUTPUT_COVERAGE_ONLY', quality_improves_nearest_all=all(r['improves_nearest'] for r in ordered),
                observed_budget_fit_counts={str(b):sum(r['samples'][i]['within_budget'] for r in ordered) for i,b in enumerate(BUDGETS)},
                rows=ordered, release_qualified=False)


def self_test():
    samples = ''.join(f' budget_ns={b},admitted=true,reason=READY,estimate_ns=1000000,submit_to_observed_fence_ns=2000000,within_budget=true' for b in BUDGETS)
    rows = [f'{PREFIX} size={s} profile=performance estimated_texture_bytes={22*int(s.split("x")[0])*int(s.split("x")[1])} tile=32 levels=3 warmups=8 status=OUTPUT_VERIFIED midpoint_mae=2.0 nearest_mae=10.0 '+samples for s in SIZES]
    rows[0] += ' prepared_budget=PARITY_VERIFIED,estimate_ns=1000000,observed_fence_ns=2000000'
    good = '\n'.join(rows+['MOTIONFG_SPATIAL_GPU: cases=9 rgb_channels=4437 max_code_error=1 split_max_code_error=1 split_vs_original=1 block_max_code_error=1 block_vs_original=1 block_vs_split=1 compact_max_code_error=1 compact_vs_block=1 scope=offscreen-only',PREFIX+' groups=3 verified_outputs=3 scope=offscreen-only','INSTRUMENTATION_CODE: -1']+spatial_cost_fixture()+exact_spatial_cost_fixture()+[TEMPORAL_FIXTURE,ESTIMATED_TEMPORAL_FIXTURE,GPU_FLOW_TEMPORAL_FIXTURE,INTEGRATED_SR_FIXTURE,ROLLING_SR_FIXTURE]+sr_evidence_fixture()+local_history_mask_fixture()+cut_fixture()+SSIM_FIXTURE+layered_fixture()+scripted_fixture())
    sr_evidence_self_test()
    result=evaluate(good,'performance')
    assert result['low_contrast_cut']['rows']['HARD_CUT']['neither'] == 125
    assert all(row['improves_endpoint'] for row in result['translation_ssim']['rows'])
    edges=layered_fixture()
    assert len(result['layered_edges']['rows']) == 12
    edits=scripted_fixture()
    assert len(result['scripted_cut']['rows']) == 5
    for broke in (edits[1:], edits+[edits[0]], [edits[0].replace('expected_source=A','expected_source=B')]+edits[1:],
                  [edits[0].replace('expected=115154 opposite=0','expected=115153 opposite=1')]+edits[1:],
                  [edits[0].replace('expected=115154','expected=115153').replace('other=0','other=1')]+edits[1:],
                  [edits[0].replace('shared_wrong=0','shared_wrong=1')]+edits[1:]):
        try: scripted_cut_evidence(broke)
        except ValueError: pass
        else: raise AssertionError('Missing, contradictory or contaminated scripted cut accepted')

    # An honest bad result remains valid. Missing, duplicate, impossible and
    # falsely perfect samples must fail even when the rest of the report passes.
    bad=edges[0].replace('wrong_layer=0','wrong_layer=640').replace('rgb_sad=0','rgb_sad=155520')
    assert layered_edges([bad]+edges[1:])['rows'][0]['wrong_layer']==640
    for corrupted in (edges[1:], edges+[edges[0]],
                      [bad.replace('pixels=640','pixels=641')]+edges[1:],
                      [bad.replace('wrong_layer=640','wrong_layer=641')]+edges[1:],
                      [bad.replace('rgb_sad=155520','rgb_sad=0')]+edges[1:],
                      [edges[0].replace('outside_gamuts=0','outside_gamuts=1')]+edges[1:],
                      [edges[0].replace('band=TRAIL_REVEALED','band=UNMASKED')]+edges[1:]):
        try:
            layered_edges(corrupted)
        except ValueError:
            pass
        else:
            raise AssertionError('Corrupt layered observation was accepted')

    first=SSIM_FIXTURE[0]
    for invalid in ([], SSIM_FIXTURE+[first],
                    SSIM_FIXTURE[1:]+[first.replace('reference=1.0','reference=0.99')],
                    SSIM_FIXTURE[1:]+[first.replace('render=0.95','render=1.1')]):
        try:
            translation_ssim(invalid)
        except ValueError:
            pass
        else:
            raise AssertionError('Invalid SSIM evidence accepted')
    c0,c1=cut_fixture()
    for invalid in ([c0],[c0,c1,c0],[c0,c1.replace('neither=125','neither=126')],
                    [c0.replace(f'older={CUT_ROI} newer=0', f'older={CUT_ROI-1} newer=1'),c1]):
        try:
            cut_evidence(invalid)
        except ValueError:
            pass
        else:
            raise AssertionError('Invalid cut evidence accepted')
    assert result['local_history_mask_gpu']['rows'][0]['accepted_tiles'] > 0
    assert result['local_history_mask_gpu']['rows'][2]['accepted_tiles'] == 0
    local_rows=local_history_mask_fixture()
    for bad in (good.replace(local_rows[0],''), good+'\n'+local_rows[0],
                good.replace('accepted_tiles=20 accepted_pixels=1280','accepted_tiles=20 accepted_pixels=1279',1),
                good.replace('flow_rejected_tiles=12 residual_rejected_tiles=16','flow_rejected_tiles=11 residual_rejected_tiles=16',1),
                good.replace('max_accepted_residual=0.010000','max_accepted_residual=0.020100',1),
                good.replace('mismatches=0','mismatches=1',1),
                good.replace(local_rows[2],local_rows[2].replace('accepted_tiles=0 accepted_pixels=0','accepted_tiles=1 accepted_pixels=64')),
                good.replace('trusted_pixels=1900','trusted_pixels=1279',1),
                good.replace('tiles=48','tiles=47',1)):
        try: evaluate(bad,'performance')
        except ValueError: pass
        else: raise AssertionError('Invalid local history-mask evidence accepted')
    assert result['sr_motion_identity']['rows'][0]['reset_verified']
    assert result['production_flow_sr']['moving_output_changed']
    assert result['quality_improves_nearest_all'] and result['observed_budget_fit_counts']=={str(b):3 for b in BUDGETS} and not result['release_qualified']
    assert not evaluate(good.replace('midpoint_mae=2.0','midpoint_mae=12.0',1),'performance')['quality_improves_nearest_all']
    rejected=good.replace('admitted=true,reason=READY,estimate_ns=1000000,submit_to_observed_fence_ns=2000000,within_budget=true','admitted=false,reason=MANDATORY_WORK_EXCEEDS_BUDGET,estimate_ns=10000000,submit_to_observed_fence_ns=2000000,within_budget=false',1)
    assert evaluate(rejected,'performance')['observed_budget_fit_counts'][str(BUDGETS[0])]==2
    for bad in (good.replace('within_budget=true','within_budget=false',1),good.replace('reason=READY','reason=DEADLINE_EXPIRED',1),good.replace('midpoint_mae=2.0','midpoint_mae=nan',1),good.replace('groups=3','groups=2'),good.replace('INSTRUMENTATION_CODE: -1','INSTRUMENTATION_CODE: 0'),good.replace(rows[0],rows[1],1),good.replace('estimated_texture_bytes=','estimated_texture_bytes=999',1),good+'\nINSTRUMENTATION_FAILED',good.replace('budget_ns=8333333','budget_ns=1',1),good.replace('profile=performance','profile=native',1),good.replace(rows[2],''),good+'\n'+rows[0]):
        try: evaluate(bad,'performance')
        except ValueError: pass
        else: raise AssertionError('Invalid evidence accepted')
    assert result['prepared_budget']['rgba8_parity_verified'] and not result['prepared_budget']['realtime_qualified']
    suffix = ' prepared_budget=PARITY_VERIFIED,estimate_ns=1000000,observed_fence_ns=2000000'
    for status in ('UNSUPPORTED', 'TIMING_NOT_READY'):
        rejected = evaluate(good.replace(suffix, ' prepared_budget='+status+',estimate_ns=0,observed_fence_ns=0'),'performance')['prepared_budget']
        assert rejected['status']==status and rejected['estimated_work_ns'] is None and not rejected['rgba8_parity_verified']
    for replacement in ('', suffix+suffix, suffix.replace('PARITY_VERIFIED','UNKNOWN'),
                        suffix.replace('1000000','0'), suffix.replace('2000000','2000000001'),
                        suffix.replace('1000000','1999000000'), suffix.replace('PARITY_VERIFIED','UNSUPPORTED')):
        try: evaluate(good.replace(suffix,replacement),'performance')
        except ValueError: pass
        else: raise AssertionError('Invalid prepared evidence accepted')
    try: evaluate(good.replace(rows[1],rows[1]+suffix),'performance')
    except ValueError: pass
    else: raise AssertionError('Wrong-resolution prepared evidence accepted')
    assert result['spatial_gpu']['rgb_channels']==4437 and not result['spatial_gpu']['realtime_qualified']
    spatial_line = 'MOTIONFG_SPATIAL_GPU: cases=9 rgb_channels=4437 max_code_error=1 split_max_code_error=1 split_vs_original=1 block_max_code_error=1 block_vs_original=1 block_vs_split=1 compact_max_code_error=1 compact_vs_block=1 scope=offscreen-only'
    for bad in (good.replace(spatial_line,''),good.replace(spatial_line,spatial_line+'\n'+spatial_line),
                good.replace(' max_code_error=1',' max_code_error=2'),good.replace('rgb_channels=4437','rgb_channels=0'),
                good.replace('split_max_code_error=1','split_max_code_error=2'),good.replace('split_vs_original=1','split_vs_original=2'),
                good.replace(' split_max_code_error=1',''),good.replace('block_max_code_error=1','block_max_code_error=2'),
                good.replace('block_vs_original=1','block_vs_original=2'),good.replace('block_vs_split=1','block_vs_split=2'),
                good.replace(' block_vs_split=1',''),good.replace('compact_max_code_error=1','compact_max_code_error=2'),
                good.replace('compact_vs_block=1','compact_vs_block=2'),good.replace(' compact_vs_block=1','')):
        try: evaluate(bad,'performance')
        except ValueError: pass
        else: raise AssertionError('Invalid spatial GPU evidence accepted')
    cost = spatial_cost_fixture()
    assert len(result['spatial_cost']['rows'])==12
    assert result['spatial_cost']['rows'][0]['median_observed_ns']==400
    for bad in (good.replace(cost[0],''),good+'\n'+cost[0],
                good.replace('submit_ns=100:200:300','submit_ns=0:200:300',1),
                good.replace('observed_ns=200:400:600','observed_ns=99:400:600',1),
                good.replace('source=32x24','source=640x360',1),
                good.replace('samples=3 max_code_error=0','samples=3 max_code_error=2',1)):
        try: evaluate(bad,'performance')
        except ValueError: pass
        else: raise AssertionError('Invalid spatial cost evidence accepted')
    assert result['temporal_gpu']['rgb_channels']==15225 and not result['temporal_gpu']['realtime_qualified']
    for bad in (good.replace(TEMPORAL_FIXTURE,''),good+'\n'+TEMPORAL_FIXTURE,
                good.replace(TEMPORAL_FIXTURE,TEMPORAL_FIXTURE.replace('max_code_error=1','max_code_error=2')),
                good.replace('cpu_rejected_cases=9','cpu_rejected_cases=0'),
                good.replace('cpu_mixed_cases=3','cpu_mixed_cases=0')):
        try: evaluate(bad,'performance')
        except ValueError: pass
        else: raise AssertionError('Invalid temporal GPU evidence accepted')
    assert result['estimated_temporal_gpu']['rgb_channels']==50112
    for bad in (good.replace(ESTIMATED_TEMPORAL_FIXTURE,''),good+'\n'+ESTIMATED_TEMPORAL_FIXTURE,
                good.replace('cpu_moving_samples=30','cpu_moving_samples=0'),
                good.replace('cpu_moving_samples=30','cpu_moving_samples=101'),
                good.replace('cpu_flat_fallbacks=3','cpu_flat_fallbacks=2'),
                good.replace('cpu_accepted_blocks=5','cpu_accepted_blocks=0')):
        try: evaluate(bad,'performance')
        except ValueError: pass
        else: raise AssertionError('Invalid estimated temporal GPU evidence accepted')
    assert result['gpu_flow_temporal']['rgb_channels']==200448
    for bad in (good.replace(GPU_FLOW_TEMPORAL_FIXTURE,''),good+'\n'+GPU_FLOW_TEMPORAL_FIXTURE,
                good.replace('static_trusted=10','static_trusted=0'),
                good.replace('moving_trusted=0','moving_trusted=22273'),
                good.replace('encoded_cases=0 float_cases=9','encoded_cases=1 float_cases=9'),
                good.replace(GPU_FLOW_TEMPORAL_FIXTURE,GPU_FLOW_TEMPORAL_FIXTURE.replace('max_code_error=1','max_code_error=2'))):
        try: evaluate(bad,'performance')
        except ValueError: pass
        else: raise AssertionError('Invalid GPU flow temporal evidence accepted')
    assert result['integrated_sr_gpu']['rgb_channels']==200448
    for bad in (good.replace(INTEGRATED_SR_FIXTURE,''),good+'\n'+INTEGRATED_SR_FIXTURE,
                good.replace(INTEGRATED_SR_FIXTURE,INTEGRATED_SR_FIXTURE.replace('max_code_error=1','max_code_error=2')),
                good.replace('vs_hybrid=1','vs_hybrid=2'),
                good.replace(INTEGRATED_SR_FIXTURE,INTEGRATED_SR_FIXTURE.replace('rgb_channels=200448','rgb_channels=0'))):
        try: evaluate(bad,'performance')
        except ValueError: pass
        else: raise AssertionError('Invalid integrated GPU SR evidence accepted')
    assert result['rolling_sr_gpu']['retained_builds']==12
    for bad in (good.replace(ROLLING_SR_FIXTURE,''),good+'\n'+ROLLING_SR_FIXTURE,
                good.replace('retained_builds=12','retained_builds=18'),
                good.replace('rebuilt_builds=18','rebuilt_builds=12'),
                good.replace('motion_path=fused','motion_path=materialized'),
                good.replace(ROLLING_SR_FIXTURE,ROLLING_SR_FIXTURE.replace('max_code_error=0','max_code_error=2'))):
        try: evaluate(bad,'performance')
        except ValueError: pass
        else: raise AssertionError('Invalid rolling GPU SR evidence accepted')
    assert result['rolling_sr_gpu']['spatial_path']=='compact'
    assert len(result['exact_spatial_cost']['rows'])==6
    assert evaluate(good.replace(ROLLING_SR_FIXTURE,ROLLING_SR_FIXTURE.replace('max_code_error=0','max_code_error=1')),'performance')['rolling_sr_gpu']['max_code_error']==1
    exact = exact_spatial_cost_fixture()[0]
    for bad in (good.replace(exact,''),good+'\n'+exact,good.replace(exact,exact.replace('observed_ns=200:400:600','observed_ns=1:400:600')),
                good.replace(exact,exact.replace('samples=3','samples=2')),
                good.replace('spatial_path=compact','spatial_path=cached')):
        try: evaluate(bad,'performance')
        except ValueError: pass
        else: raise AssertionError('Invalid exact spatial cost or compact path evidence accepted')
    print('FULL_GPU_REPORT: compact rolling parity, exact spatial costs and local history-mask parity passed')


if __name__ == '__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--self-test',action='store_true');p.add_argument('--log',type=Path);p.add_argument('--profile',choices=('native','performance'),default='performance');p.add_argument('--out',type=Path)
    a=p.parse_args()
    if a.self_test:self_test()
    if a.log and a.out:
        result=evaluate(a.log.read_text(encoding='utf-8'),a.profile)
        with a.out.open('x',encoding='utf-8') as f:json.dump(result,f,indent=2,allow_nan=False);f.write('\n')
    elif not a.self_test:p.error('Provide --log and --out or --self-test')

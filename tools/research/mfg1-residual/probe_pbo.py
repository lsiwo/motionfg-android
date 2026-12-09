#!/usr/bin/env python3
"""Execute new variable-sized fixtures through the unchanged MFG1 shader and PBO ring."""
from pathlib import Path
import time
from pbo_ring import ReadbackRing

# Reuse only the existing EGL/shader setup, never the previous fixture loop.
root = Path(__file__).resolve().parent
setup = (root / 'probe.py').read_text()
anchor = "report={'scope':"
assert setup.count(anchor) == 1
exec(compile(setup[:setup.index(anchor)], str(root / 'probe.py'), 'exec'))
ring = ReadbackRing(g, 4096)
references = {}
results = []


def submit(ticket, count, kind, seed):
    rng = np.random.default_rng(seed)
    w = rng.uniform(-1, 1, 225)
    x = rng.random((count, 12))
    priors = rng.uniform(.00001, .99999, count)
    raw = b'MFG1' + bytes([kind]) + w.astype('>f8').tobytes()
    fixture = struct.pack('>BI', kind, count) + raw + np.column_stack((x, priors)).astype('>f8').tobytes()
    (root / 'fixture.bin').write_bytes(fixture)
    subprocess.run(['java', '-cp', str(root / 'classes'), 'dev.lsiwo.motionfg.Mfg1ResidualFixture', str(root / 'fixture.bin'), str(root / 'reference.bin')], check=True)
    ref = np.fromfile(root / 'reference.bin', dtype='>f8').reshape(count, 2).copy()
    packed = np.zeros(228, np.float32)
    packed[:225] = w
    upload(loc(p, b'weights[0]'), 57, packed.ctypes.data_as(C.POINTER(F)))
    t = tex(0, np.ascontiguousarray(x.astype(np.float32).reshape(count, 3, 4)))
    g('glViewport', None, I, I, I, I)(0, 0, 1, count)
    draw(4, 0, 3)
    assert ring.submit(ticket, count)
    delete(1, C.byref(t))
    references[ticket] = (priors, float(packed[224]), ref, seed)


def drain(expected):
    deadline = time.monotonic() + 5
    seen = set()
    while seen != expected:
        assert time.monotonic() < deadline, 'diagnostic timeout'
        for ticket, arr in ring.poll():
            assert ticket in expected and ticket not in seen
            seen.add(ticket)
            if ticket == 2:
                assert arr is None
                results.append(dict(ticket=ticket, cancelled=True))
                continue
            priors, offset, ref, seed = references[ticket]
            assert arr.shape == (len(priors), 4) and np.isfinite(arr).all()
            assert np.all(arr[:, 1:] == [0, 0, 1])
            z = np.clip(np.log(priors / (1-priors)) + arr[:, 0].astype(np.float64) + offset, -30, 30)
            delta = np.abs((1 / (1+np.exp(-z)))[:, None] - ref)
            assert delta[:, 0].max() < 1e-5
            results.append(dict(ticket=ticket, seed=seed, rows=len(priors), max_vs_fp32=float(delta[:,0].max()), max_vs_fp64=float(delta[:,1].max())))
        if seen != expected:
            time.sleep(.001)

submit(1, 127, 1, 205531)
submit(2, 65, 2, 205532)
assert ring.cancel(2)
assert not ring.submit(3, 1)  # no eviction, even cancelled slot is held
try:
    ring.close()
    raise AssertionError('closed live ring')
except RuntimeError:
    pass
drain({1, 2})
assert not ring.cancel(2)
submit(3, 4096, 2, 205533)
submit(4, 1, 1, 205534)
drain({3, 4})
try:
    ring.submit(4, 1)
    raise AssertionError('stale ticket accepted')
except ValueError:
    pass
ring.close()
ring.close()
assert not err()
report = dict(renderer=renderer, version=version, scope='software GLES PBO/fence diagnostic', slots=2, rows_verified=4224, cases=results, full_pool_rejected=True, cancelled_slot_retained=True, live_close_rejected=True, stale_ticket_rejected=True)
(root/'pbo-report.json').write_text(json.dumps(report, indent=2)+'\n')
print(json.dumps(report), flush=True)

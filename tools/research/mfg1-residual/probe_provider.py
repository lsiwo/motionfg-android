#!/usr/bin/env python3
"""New synthetic fixtures through the dedicated provider and actual GLES ring."""
from pathlib import Path
import time
from provider import Provider
from pbo_ring import ReadbackRing

root = Path(__file__).resolve().parent
setup = (root / 'probe.py').read_text()
anchor = "report={'scope':"
assert setup.count(anchor) == 1
exec(compile(setup[:setup.index(anchor)], str(root / 'probe.py'), 'exec'))
rng = np.random.default_rng(215531)
w = rng.uniform(-1, 1, 225)
raw = b'MFG1' + bytes([1]) + w.astype('>f8').tobytes()
digest = hashlib.sha256(raw).hexdigest()
clock_ns = 100
calls = 0


def dispatch(x, weights):
    global calls
    calls += 1
    upload(loc(p, b'weights[0]'), 57, weights.ctypes.data_as(C.POINTER(F)))
    t = tex(0, np.ascontiguousarray(x))
    g('glViewport', None, I, I, I, I)(0, 0, 1, len(x))
    draw(4, 0, 3)
    delete(1, C.byref(t))
    assert not err()


ring = ReadbackRing(g, 4096)
try:
    Provider(ring, dispatch, lambda: clock_ns, raw, '0'*64, 1)
    raise AssertionError('invalid pin accepted')
except ValueError:
    pass
provider = Provider(ring, dispatch, lambda: clock_ns, raw, digest, 1)
provider.advance(1, 1)
refs = {}


def submit(count, seq, deadline=200):
    x = rng.random((count, 12))
    priors = rng.uniform(.00001, .99999, count)
    fixture = struct.pack('>BI', 1, count) + raw + np.column_stack((x, priors)).astype('>f8').tobytes()
    (root / 'fixture.bin').write_bytes(fixture)
    subprocess.run(['java', '-cp', str(root / 'classes'), 'dev.lsiwo.motionfg.Mfg1ResidualFixture', str(root / 'fixture.bin'), str(root / 'reference.bin')], check=True)
    ref = np.fromfile(root / 'reference.bin', dtype='>f8').reshape(count, 2).copy()
    ticket = provider.submit((1, seq), x, priors, 90, deadline, 100)
    assert ticket is not None
    refs[ticket] = ref
    x[:] = np.nan
    priors[:] = np.nan
    return ticket


def drain():
    end = time.monotonic() + 5
    out = []
    while provider.pending:
        assert time.monotonic() < end
        out.extend(provider.poll())
        if provider.pending:
            time.sleep(.001)
    return out


a = submit(37, 1)
b = submit(65, 1)
assert calls == 2
assert provider.submit((1, 1), [[0]*12], [.5], 90, 200, 100) is None
assert calls == 2  # no draw on full ring
provider.advance(1, 2)
assert provider.submit((1, 2), [[0]*12], [.5], 90, 200, 100) is None
assert calls == 2
assert drain() == []
assert not provider.pending
try:
    provider.submit((1, 2), [[float('nan')]*12], [.5], 90, 200, 100)
    raise AssertionError('invalid input accepted')
except ValueError:
    pass
assert calls == 2
c = submit(513, 2)
d = submit(4096, 2)
results = drain()
assert {row[0] for row in results} == {c, d}
errors = []
for ticket, identity, values in results:
    assert identity == (1, 2)
    delta = np.abs(values[:, None] - refs[ticket])
    assert delta[:, 0].max() < 1e-5
    errors.append(dict(ticket=ticket, rows=len(values), max_vs_fp32=float(delta[:,0].max()), max_vs_fp64=float(delta[:,1].max())))
e = submit(19, 2, 120)
clock_ns = 120
assert drain() == []
assert provider.submit((1, 2), [[0]*12], [.5], 90, 120, 100) is None
assert calls == 5
provider.close()
assert not err()
report = dict(renderer=renderer, version=version, scope='software GLES provider diagnostic', rows_verified=4609, cases=errors, draw_calls=calls, cancelled_rows=102, expired_rows=19, full_pool_pre_draw_rejected=True, invalid_pin_rejected=True, invalid_features_rejected=True, stale_generation_cancelled=True)
(root/'provider-report.json').write_text(json.dumps(report, indent=2)+'\n')
print(json.dumps(report), flush=True)

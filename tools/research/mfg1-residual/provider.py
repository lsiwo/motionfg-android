"""Dedicated-context MFG1 research provider, not an Android runtime adapter."""
import hashlib
import threading
import numpy as np


def _bounded_inputs(features, priors, limit):
    """Check container geometry before materializing float64 copies."""
    def vector(v, n):
        if isinstance(v, np.ndarray):
            return v.shape == (n,) and v.dtype.kind in 'biuf'
        return (type(v) in (list, tuple) and len(v) == n
                and all(isinstance(s, (bool, int, float, np.bool_, np.integer, np.floating))
                        for s in v))

    if not isinstance(priors, np.ndarray) and type(priors) not in (list, tuple):
        raise ValueError('invalid priors container')
    if isinstance(priors, np.ndarray) and priors.ndim != 1:
        raise ValueError('invalid priors geometry')
    n = len(priors)
    if not 1 <= n <= min(limit, 4096) or not vector(priors, n):
        raise ValueError('invalid priors geometry')
    if isinstance(features, np.ndarray):
        valid = features.shape == (n, 12) and features.dtype.kind in 'biuf'
    else:
        valid = (type(features) in (list, tuple) and len(features) == n
                 and all(vector(row, 12) for row in features))
    if not valid:
        raise ValueError('invalid feature geometry')
    return (np.array(features, dtype=np.float64, copy=True),
            np.array(priors, dtype=np.float64, copy=True))


class Provider:
    def __init__(self, ring, draw, clock, payload, expected_sha256, kind):
        raw = bytes(payload)
        if (kind not in (1, 2) or len(raw) != 1805 or raw[:5] != b'MFG1' + bytes([kind])
                or hashlib.sha256(raw).hexdigest() != expected_sha256):
            raise ValueError('invalid research model pin or contract')
        w = np.frombuffer(raw[5:], dtype='>f8')
        if not np.isfinite(w).all() or np.any(np.abs(w) > 100):
            raise ValueError('invalid coefficients')
        self.weights = np.zeros(228, np.float32)
        self.weights[:225] = w
        self.ring, self.draw, self.clock = ring, draw, clock
        self.owner = threading.get_ident()
        self.identity = (-1, -1)
        self.ticket = 0
        self.pending = {}
        self.failed = self.closed = False

    def _check(self):
        if threading.get_ident() != self.owner or self.failed or self.closed:
            raise RuntimeError('provider unavailable or wrong owner')

    def advance(self, generation, sequence):
        self._check()
        identity = (generation, sequence)
        if min(identity) < 0 or identity < self.identity:
            raise ValueError('invalid frame identity')
        if identity != self.identity:
            for ticket in self.pending:
                self.ring.cancel(ticket)
            self.identity = identity

    def submit(self, identity, features, priors, source_ns, deadline_ns, max_age_ns):
        self._check()
        now = self.clock()
        if (identity != self.identity or min(identity) < 0 or source_ns < 0
                or not source_ns <= now < deadline_ns or max_age_ns <= 0
                or now - source_ns > max_age_ns):
            return None
        # Exclusive ring ownership: no external submissions. Capacity is
        # checked before feature upload/draw, including cancelled transfers.
        if len(self.pending) >= 2:
            return None
        x, p = _bounded_inputs(features, priors, self.ring.max_rows)
        if (p.ndim != 1 or not 1 <= len(p) <= self.ring.max_rows
                or x.shape != (len(p), 12) or not np.isfinite(x).all()
                or np.any(x < 0) or np.any(x > 1 + 1e-12)
                or not np.isfinite(p).all() or np.any(p <= 0) or np.any(p >= 1)):
            raise ValueError('invalid features or priors')
        now = self.clock()
        if not source_ns <= now < deadline_ns or now - source_ns > max_age_ns:
            return None
        if self.ticket == 2**64 - 1:
            raise RuntimeError('ticket exhausted')
        self.ticket += 1
        ticket = self.ticket
        self.pending[ticket] = (identity, p, source_ns, deadline_ns, max_age_ns)
        try:
            self.draw(x.astype(np.float32).reshape(len(p), 3, 4), self.weights.copy())
            if not self.ring.submit(ticket, len(p)):
                raise RuntimeError('exclusive ring capacity mismatch')
        except Exception:
            self.failed = True  # uncertain work: context must be discarded
            raise
        return ticket

    def poll(self):
        self._check()
        out = []
        try:
            for ticket, arr in self.ring.poll():
                identity, p, source, deadline, age = self.pending.pop(ticket)
                now = self.clock()
                if (arr is None or identity != self.identity or not source <= now < deadline
                        or now - source > age):
                    continue
                if (arr.shape != (len(p), 4) or not np.isfinite(arr).all()
                        or not np.all(arr[:, 1:] == [0, 0, 1])):
                    raise RuntimeError('invalid residual output')
                z = np.clip(np.log(p / (1 - p)) + arr[:, 0].astype(np.float64)
                            + float(self.weights[224]), -30, 30)
                out.append((ticket, identity, 1 / (1 + np.exp(-z))))
        except Exception:
            self.failed = True
            raise
        return out

    def close(self):
        self._check()
        if self.pending:
            raise RuntimeError('live transfers')
        self.ring.close()
        self.closed = True

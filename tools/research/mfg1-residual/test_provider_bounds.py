#!/usr/bin/env python3
"""Host fixture: invalid geometry must not allocate float64 batch copies or draw."""
import hashlib
from unittest.mock import patch
import numpy as np
from provider import Provider


class Ring:
    max_rows = 4096

    def submit(self, ticket, rows):
        return True


def main():
    raw = b'MFG1\x01' + bytes(1800)
    draws = []
    p = Provider(Ring(), lambda x, w: draws.append(x), lambda: 100,
                 raw, hashlib.sha256(raw).hexdigest(), 1)
    p.advance(1, 1)
    def submit(x, y):
        return p.submit((1, 1), x, y, 90, 200, 100)
    # Broadcast views represent a large logical batch without materializing it.
    oversized = np.broadcast_to(0., (1_000_000, 12))
    invalid = [
        (oversized, np.broadcast_to(.5, (1_000_000,))),
        (oversized, [.5]),
        ([[0]*12], []),
        ([[0]*11], [.5]),
        ([[[0]]*12], [.5]),
        (np.zeros((1, 12), dtype=object), [.5]),
        ([[0]*12], np.zeros((1, 1))),
        ([[0]*12], ['.5']),
        (iter([[0]*12]), [.5]),
        ([[0]*12], [complex(.5, 0)]),
    ]
    for x, y in invalid:
        with patch('provider.np.array', side_effect=AssertionError('copy before validation')):
            try:
                submit(x, y)
            except ValueError:
                pass
            else:
                raise AssertionError('invalid geometry admitted')
        assert not draws and not p.pending and p.ticket == 0
    x = np.zeros((4096, 12), dtype=np.float32)
    y = np.full(4096, .5)
    assert submit(x, y) == 1
    x[:] = 1
    y[:] = .1
    assert draws[0].shape == (4096, 3, 4) and not draws[0].any()
    assert np.all(p.pending[1][1] == .5)
    assert submit((tuple([0]*12),), (.5,)) == 2
    assert len(draws) == 2
    assert submit(oversized, [.5]) is None  # full ring does not inspect/copy inputs
    assert len(draws) == 2
    print('MFG1_PROVIDER_BOUNDS: 10 pre-copy rejections, max-size snapshot, tuple and full-ring checks passed')


if __name__ == '__main__':
    main()

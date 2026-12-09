#!/usr/bin/env python3
"""Pure-Python pre-materialization geometry tests; no NumPy/GPU dependency."""
from pathlib import Path
from types import SimpleNamespace

from input_contract import validate_input_geometry


class ndarray:
    __module__ = "numpy"

    def __init__(self, shape, kind="f"):
        self.shape = shape
        self.dtype = SimpleNamespace(kind=kind)


def rejects(features, priors, limit=4096):
    try:
        validate_input_geometry(features, priors, limit)
    except ValueError:
        return
    raise AssertionError("invalid geometry admitted")


def main():
    huge = ndarray((1_000_000, 12))
    huge_priors = ndarray((1_000_000,))
    invalid = [
        (huge, huge_priors),
        (huge, [.5]),
        ([[0] * 12], []),
        ([[0] * 11], [.5]),
        ([[[0]] * 12], [.5]),
        (ndarray((1, 12), "O"), [.5]),
        ([[0] * 12], ndarray((1, 1))),
        ([[0] * 12], [".5"]),
        (iter([[0] * 12]), [.5]),
        ([[0] * 12], [complex(.5, 0)]),
    ]
    for features, priors in invalid:
        rejects(features, priors)

    assert validate_input_geometry(ndarray((4096, 12)), ndarray((4096,)), 4096) == 4096
    assert validate_input_geometry((tuple([0] * 12),), (.5,), 4096) == 1
    assert validate_input_geometry([[False] * 12], [True], 4096) == 1
    rejects([[0] * 12], [.5], 0)

    # Source-order guard: the provider must call the pure check before either NumPy copy.
    source = (Path(__file__).with_name("provider.py")).read_text(encoding="utf-8")
    start = source.index("def _bounded_inputs")
    check = source.index("validate_input_geometry(features, priors, limit)", start)
    copy = source.index("np.array(features", start)
    assert check < copy
    print("MFG1_PROVIDER_BOUNDS: 10 pre-copy rejections, max-size shape, tuple, bool and source-order checks passed")


if __name__ == "__main__":
    main()

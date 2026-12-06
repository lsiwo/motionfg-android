"""Numerical checks for the offline temporal reconstruction oracle."""
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from temporal_reconstruction_reference import TemporalReference

reference = TemporalReference()
current = [0.0, 0.5, 1.0]
previous = [0.6, 0.1, 0.9]
vectors = [(-1, 0), (-1, 0), (0, 0)]


def run(image, time, *, epoch=1, cut=False):
    return reference.reconstruct(
        3, 1, image, vectors, [1, 1, 0], epoch=epoch, timestamp_ns=time, cut=cut
    )


assert run(previous, 1) == previous
output = run(current, 2)
assert output[0] == 0.0 and output[2] == 1.0
assert abs(output[1] - 0.5072) < 1e-8
assert run(current, 3, cut=True) == current
assert run(previous, 4, epoch=2) == previous
assert run(current, 130_000_000, epoch=2) == current
assert run(previous, 130_000_000, epoch=2) == previous
assert run([0.3] * 3, 130_000_001, epoch=2) == [0.3] * 3
reference.reset()
assert run(previous, 1) == previous
print("Temporal reference passed: backprojection, disocclusion, clipping and history reset.")

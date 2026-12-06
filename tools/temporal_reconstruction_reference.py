"""Offline luma oracle for independently testing temporal reprojection.

Inputs are linear luma in [0, 1] on the output grid. Backward vectors are
current-to-previous displacements in output pixels. The caller supplies
confidence (zero for disocclusion), an epoch and a scene-cut indication.
"""
from math import floor, isfinite


class TemporalReference:
    MAX_GAP_NS = 120_000_000
    MAX_WEIGHT = 0.12

    def __init__(self):
        self.reset()

    def reset(self):
        self.history = None

    def reconstruct(self, width, height, current, backward, confidence,
                    *, epoch, timestamp_ns, cut=False):
        count = width * height
        if width < 1 or height < 1 or timestamp_ns <= 0:
            raise ValueError("Invalid image geometry or timestamp")
        if any(len(values) != count for values in (current, backward, confidence)):
            raise ValueError("Inputs must share the output grid")
        if any(not 0 <= sample <= 1 for sample in current):
            raise ValueError("Current image must contain finite normalized luma")

        key = (epoch, width, height)
        result = list(current)
        if self.history is not None and not cut:
            old_key, old_time, previous = self.history
            if key == old_key and 0 < timestamp_ns - old_time <= self.MAX_GAP_NS:
                for index, (dx, dy) in enumerate(backward):
                    trust = confidence[index]
                    if not (0 < trust <= 1 and isfinite(dx) and isfinite(dy)):
                        continue
                    x, y = index % width, index // width
                    hx, hy = x + dx, y + dy
                    if not (0 <= hx <= width - 1 and 0 <= hy <= height - 1):
                        continue
                    historic = bilinear(previous, width, height, hx, hy)
                    current_neighborhood = [
                        current[row * width + col]
                        for row in range(max(0, y - 1), min(height, y + 2))
                        for col in range(max(0, x - 1), min(width, x + 2))
                    ]
                    historic = min(max(historic, min(current_neighborhood)),
                                   max(current_neighborhood))
                    disagreement = abs(historic - current[index])
                    weight = self.MAX_WEIGHT * trust * max(0.0, 1 - 4 * disagreement)
                    result[index] += weight * (historic - current[index])
        self.history = (key, timestamp_ns, tuple(result))
        return result


def bilinear(image, width, height, x, y):
    x0, y0 = floor(x), floor(y)
    x1, y1 = min(x0 + 1, width - 1), min(y0 + 1, height - 1)
    fx, fy = x - x0, y - y0
    upper = image[y0 * width + x0] * (1 - fx) + image[y0 * width + x1] * fx
    lower = image[y1 * width + x0] * (1 - fx) + image[y1 * width + x1] * fx
    return upper * (1 - fy) + lower * fy

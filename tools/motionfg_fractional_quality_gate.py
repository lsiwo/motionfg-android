"""Research-only paired quality gate; no runtime activation or threshold fitting."""
import math
from statistics import mean

TRANSFERS = ("sRGB", "PQ")
SPLITS = ("development", "heldout")
METRICS = ("linear_rgb_mae", "temporal_linear_delta_mae")
MIN_HELDOUT_GAIN = .01
RELATIVE_SLACK = .005
ABSOLUTE_SLACK = 1e-6


def assess(rows):
    pairs = {}
    for row in rows:
        if row["mode"] not in ("integer", "guarded"):
            continue
        key = tuple(row[k] for k in ("split", "transfer", "scene", "seed", "phase"))
        if key[0] not in SPLITS or key[1] not in TRANSFERS:
            raise ValueError("Invalid evaluation group")
        pair = pairs.setdefault(key, {})
        if row["mode"] in pair:
            raise ValueError("Duplicate evaluation result")
        pair[row["mode"]] = row
    groups = {(s, t): [] for s in SPLITS for t in TRANSFERS}
    regressions = []
    for key, pair in sorted(pairs.items()):
        if set(pair) != {"integer", "guarded"}:
            raise ValueError("Unpaired quality result")
        a, b = pair["integer"], pair["guarded"]
        if a.get("linear_rgb_mae") is None or b.get("linear_rgb_mae") is None:
            raise ValueError("Missing image error")
        for metric in METRICS:
            x, y = a.get(metric), b.get(metric)
            if x is None and y is None:
                if key[-1] != .25:
                    raise ValueError("Missing temporal error")
                continue
            if x is None or y is None or not all(math.isfinite(v) and v >= 0 for v in (x, y)):
                raise ValueError("Invalid paired metric")
            if y-x > max(ABSOLUTE_SLACK, RELATIVE_SLACK*x):
                regressions.append({"split":key[0], "transfer":key[1], "scene":key[2],
                                    "seed":key[3], "phase":key[4], "metric":metric,
                                    "baseline":x, "candidate":y, "delta":y-x})
        groups[key[:2]].append((a, b))
    summaries = []
    for (split, tr), part in groups.items():
        if not part:
            raise ValueError("Missing evaluation group")
        x = mean(a["linear_rgb_mae"] for a, _ in part)
        y = mean(b["linear_rgb_mae"] for _, b in part)
        gain = (x-y)/x if x else None
        # Development must not worsen; independent heldout must improve >=1%.
        aggregate_pass = y <= x if split == "development" else gain is not None and gain >= MIN_HELDOUT_GAIN
        n = sum(r["split"]==split and r["transfer"]==tr for r in regressions)
        summaries.append({"split":split, "transfer":tr, "frames":len(part),
                          "baseline_mae":x, "candidate_mae":y, "relative_gain":gain,
                          "regressions":n, "aggregate_pass":aggregate_pass})
    passed = not regressions and all(g["aggregate_pass"] for g in summaries)
    return {"decision":"PASS_RESEARCH_ONLY" if passed else "KEEP_INTEGER",
            "policy":{"heldout_min_gain":MIN_HELDOUT_GAIN,"relative_slack":RELATIVE_SLACK,
                      "absolute_slack":ABSOLUTE_SLACK},
            "groups":summaries,"regressions":regressions}


def self_test():
    rows = []
    for split in SPLITS:
        for tr in TRANSFERS:
            for phase in (.25,.5,.75):
                for mode,error in (("integer",.1),("guarded",.098)):
                    rows.append(dict(split=split,transfer=tr,scene="test",seed=1,phase=phase,
                                     mode=mode,linear_rgb_mae=error,
                                     temporal_linear_delta_mae=None if phase==.25 else error))
    assert assess(rows)["decision"] == "PASS_RESEARCH_ONLY"
    bad = [dict(r) for r in rows]
    bad[-1]["temporal_linear_delta_mae"] = .11
    assert assess(bad)["decision"] == "KEEP_INTEGER"
    assert len(assess(bad)["regressions"]) == 1
    noop = [dict(r,linear_rgb_mae=.1) for r in rows]
    assert assess(noop)["decision"] == "KEEP_INTEGER"
    for invalid in (rows[:-1], rows+[rows[0]], [dict(r,linear_rgb_mae=float("nan")) for r in rows]):
        try:
            assess(invalid)
        except ValueError:
            pass
        else:
            raise AssertionError("Invalid result accepted")
    print("FRACTIONAL_QUALITY_GATE: 7 policy checks passed",flush=True)


if __name__ == "__main__":
    self_test()

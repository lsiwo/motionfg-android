#!/usr/bin/env python3
"""Fail-closed automated research barrier; not physical-device qualification."""
import argparse
import json
import os

REQUIRED = frozenset(("research-quality-complete", "gpu-emulator-sequence",
                      "launcher-emulator-smoke"))


def require_success(needs):
    if not isinstance(needs, dict) or set(needs) != REQUIRED:
        raise ValueError("Missing or unexpected research dependencies")
    failed = {}
    for name in sorted(REQUIRED):
        entry = needs[name]
        if not isinstance(entry, dict) or entry.get("result") != "success":
            failed[name] = entry.get("result") if isinstance(entry, dict) else None
    if failed:
        raise ValueError("Incomplete automated research verification: " + repr(failed))


def self_test():
    good = {name: {"result": "success", "outputs": {}} for name in REQUIRED}
    require_success(good)
    bad = [None, [], {}, dict(good, unexpected={"result": "success"})]
    for name in REQUIRED:
        bad.append({k: v for k, v in good.items() if k != name})
        for result in ("failure", "cancelled", "skipped", "pending", None):
            bad.append(dict(good, **{name: {"result": result}}))
        bad.append(dict(good, **{name: {}}))
        bad.append(dict(good, **{name: "success"}))
    for sample in bad:
        try:
            require_success(sample)
        except ValueError:
            pass
        else:
            raise AssertionError("Invalid dependency state accepted")
    print(f"AUTOMATED_RESEARCH_BARRIER: {len(bad) + 1} fixtures passed")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()
    if args.self_test:
        self_test()
    else:
        try:
            require_success(json.loads(os.environ["RESEARCH_NEEDS"]))
        except (KeyError, ValueError) as error:
            raise SystemExit(str(error)) from error
        print("All automated research and emulator lanes passed; not release approval.")

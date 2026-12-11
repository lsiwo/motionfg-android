#!/usr/bin/env python3
"""Offline structural verification, not a fact check."""
import argparse
from pathlib import Path
import re
from urllib.parse import unquote, urlsplit

ROOT = Path(__file__).resolve().parents[1]
PACK = ROOT / "docs/research/dlss"
REQUIRED = frozenset((
    "ANDROID_FEASIBILITY.md", "BEHAVIOR_ARTIFACT_ATLAS.md", "CHANGELOG.md",
    "DLSS5_NEURAL_RENDERING.md", "DLSS_TAXONOMY.md", "DLSS_VERSION_HISTORY.md",
    "FRAME_GENERATION.md", "INDEPENDENT_DESIGN.md", "INPUT_OUTPUT_CONTRACTS.md",
    "LEARNING_CHECKS.md", "RAY_RECONSTRUCTION.md", "README.md",
    "REFLEX_LATENCY.md", "SOURCE_REGISTER.md", "SR_DLAA.md",
    "STREAMLINE_CONTRACT_DELTA.md",
))
LABEL = re.compile(r"\b(?:CONFIRMED|OBSERVED|INFERRED|HYPOTHESIS|UNKNOWN-NOT-PUBLIC)\b")
SOURCE = re.compile(r"\[S([0-9]+)\]")
SOURCE_ROW = re.compile(r"^(?:\|\s*|- )S([0-9]+)(?:\s*\||\s+—).*$", re.M)
ANSWER = re.compile(r"^([0-9]+)\.\s+(.+)$", re.M)
LINK = re.compile(r"\]\(([^)\n]+)\)")


def verify(docs, local_file):
    missing = REQUIRED - set(docs)
    if missing:
        raise ValueError(f"Missing documents: {sorted(missing)}")
    for name in sorted(REQUIRED):
        if not re.search(r"^#{1,6} \S", docs[name], re.M):
            raise ValueError(f"Missing document heading: {name}")
    registry = {}
    for match in SOURCE_ROW.finditer(docs["SOURCE_REGISTER.md"]):
        sid = int(match[1])
        if sid in registry or not re.search(r"https://[^\s|]+", match[0]):
            raise ValueError(f"Duplicate or incomplete source: S{sid:02d}")
        registry[sid] = match[0]
    if not set(range(1, 22)).issubset(registry):
        raise ValueError("Missing established source IDs S01-S21")
    for name, body in docs.items():
        for sid in SOURCE.findall(body):
            if int(sid) not in registry:
                raise ValueError(f"Unregistered citation {sid} in {name}")
        for raw in LINK.findall(body):
            parts = urlsplit(raw)
            if parts.scheme in ("https", "http"):
                continue
            if parts.scheme or parts.netloc:
                raise ValueError(f"Unsupported link in {name}: {raw}")
            if parts.path and not local_file(name, unquote(parts.path)):
                raise ValueError(f"Missing or outside-repository link in {name}: {raw}")
    index = {urlsplit(x).path for x in LINK.findall(docs["README.md"])}
    if not (REQUIRED - {"README.md"}).issubset(index):
        raise ValueError("Knowledge pack index is incomplete")
    answers = ANSWER.findall(docs["LEARNING_CHECKS.md"])
    if [int(n) for n, _ in answers] != list(range(1, 17)):
        raise ValueError("Expected 16 uniquely ordered learning answers")
    for n, body in answers:
        if not SOURCE.search(body) or not LABEL.search(body):
            raise ValueError(f"Learning answer {n} lacks source or evidence label")
    return len(REQUIRED), len(registry), len(answers)


def main():
    docs = {p.name: p.read_text(encoding="utf-8") for p in PACK.glob("*.md")}
    def local_file(name, target):
        path = (PACK / name).parent / target
        return path.resolve().is_relative_to(ROOT.resolve()) and path.is_file()
    result = verify(docs, local_file)
    print("KNOWLEDGE_PACK: %d documents, %d sources, %d learning answers; structural pass only" % result)
    return docs, local_file


def self_test(docs, local_file):
    cases = []
    def changed(name, transform):
        candidate = dict(docs)
        candidate[name] = transform(candidate[name])
        cases.append(candidate)
    cases.append({k: v for k, v in docs.items() if k != "SR_DLAA.md"})
    changed("SR_DLAA.md", lambda s: "")
    changed("SR_DLAA.md", lambda s: s + "\n[S999]\n")
    changed("SR_DLAA.md", lambda s: s + "\n[bad](missing.md)\n")
    changed("SR_DLAA.md", lambda s: s + "\n[bad](../../../../outside.md)\n")
    changed("SOURCE_REGISTER.md", lambda s: s + "\n- S01 — https://example.com\n")
    changed("SOURCE_REGISTER.md", lambda s: "\n".join(l for l in s.splitlines() if not l.startswith("- S21 —")))
    changed("README.md", lambda s: s.replace("(STREAMLINE_CONTRACT_DELTA.md)", "(SOURCE_REGISTER.md)"))
    changed("LEARNING_CHECKS.md", lambda s: s.replace("1. SR", "2. SR", 1))
    changed("LEARNING_CHECKS.md", lambda s: s.replace("[S01][S03] — CONFIRMED.", "— CONFIRMED.", 1))
    changed("LEARNING_CHECKS.md", lambda s: s.replace("[S01][S03] — CONFIRMED.", "[S01][S03].", 1))
    for index, candidate in enumerate(cases, 1):
        try:
            verify(candidate, local_file)
        except ValueError:
            continue
        raise AssertionError(f"Invalid knowledge pack accepted: fixture {index}")
    print(f"KNOWLEDGE_PACK: {len(cases)} negative fixtures passed")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()
    docs, local_file = main()
    if args.self_test:
        self_test(docs, local_file)

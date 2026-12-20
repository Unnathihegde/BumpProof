#!/usr/bin/env python3
"""Regenerate the <!-- RESULTS --> table in README.md from bench/results/."""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
SYNTH_JSON = REPO_ROOT / "bench" / "results" / "synth.json"
REAL_JSON = REPO_ROOT / "bench" / "results" / "real.json"
README_PATH = REPO_ROOT / "README.md"

START_MARKER = "<!-- RESULTS -->"
END_MARKER = "<!-- /RESULTS -->"


def render_block(synth: dict, real: dict) -> str:
    so = synth["overall"]
    rs = real["summary"]
    rt = rs["by_split"]["test"]
    test_total = rt["evaluated"] + sum(
        1 for c in real["cases"] if c["split"] == "test" and c["status"] == "infra_failed"
    )
    test_infra = test_total - rt["evaluated"]

    lines = [
        START_MARKER,
        f"Synthetic benchmark (`bench/results/synth.json`, {synth['case_count']} cases) and "
        f"real BUMP `test` split (`bench/results/real.json`, {rt['evaluated']} evaluated / "
        f"{test_infra} infra-failed of {test_total} test cases; 0 analyzer failures):",
        "",
        "| Benchmark | Tool | Precision | Recall | F1 |",
        "| --- | --- | ---: | ---: | ---: |",
        f"| BumpProof-Synth ({synth['case_count']} cases) | **BumpProof** | {so['bumpproof']['precision']:.2f}% | {so['bumpproof']['recall']:.2f}% | **{so['bumpproof']['f1']:.2f}%** |",
        f"| BumpProof-Synth ({synth['case_count']} cases) | `import-grep` | {so['import_grep']['precision']:.2f}% | {so['import_grep']['recall']:.2f}% | {so['import_grep']['f1']:.2f}% |",
        f"| BumpProof-Synth ({synth['case_count']} cases) | `japicmp-names` | {so['japicmp_names']['precision']:.2f}% | {so['japicmp_names']['recall']:.2f}% | {so['japicmp_names']['f1']:.2f}% |",
        f"| BUMP `test` split ({rt['evaluated']} eval / {test_infra} infra-failed) | **BumpProof** | {rt['bumpproof']['precision']:.2f}% | {rt['bumpproof']['recall']:.2f}% | **{rt['bumpproof']['f1']:.2f}%** |",
        f"| BUMP `test` split ({rt['evaluated']} eval / {test_infra} infra-failed) | `import-grep` | {rt['import_grep']['precision']:.2f}% | {rt['import_grep']['recall']:.2f}% | {rt['import_grep']['f1']:.2f}% |",
        f"| BUMP `test` split ({rt['evaluated']} eval / {test_infra} infra-failed) | `japicmp-names` | {rt['japicmp_names']['precision']:.2f}% | {rt['japicmp_names']['recall']:.2f}% | {rt['japicmp_names']['f1']:.2f}% |",
        END_MARKER,
    ]
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Render benchmark results into README.md.")
    parser.add_argument("--check", action="store_true", help="Exit 1 if README.md is out of date")
    args = parser.parse_args(argv)

    synth = json.loads(SYNTH_JSON.read_text(encoding="utf-8"))
    real = json.loads(REAL_JSON.read_text(encoding="utf-8"))
    block = render_block(synth, real)

    readme = README_PATH.read_text(encoding="utf-8")
    start = readme.find(START_MARKER)
    end = readme.find(END_MARKER)
    if start < 0 or end < 0 or end < start:
        print("error: <!-- RESULTS --> markers not found in README.md", file=sys.stderr)
        return 1

    updated = readme[:start] + block + readme[end + len(END_MARKER) :]
    if args.check:
        if updated != readme:
            print("README.md results block is out of date; run python scripts/render_results.py", file=sys.stderr)
            return 1
        return 0

    README_PATH.write_text(updated, encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

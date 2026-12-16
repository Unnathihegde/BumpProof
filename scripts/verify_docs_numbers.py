#!/usr/bin/env python3
"""Check that the v2 held-out numbers in README.md match the analysis reports.

The five registered v2 primary cases are read from ``reports/*-analysis.json``.
Compiler coverage comes from ``compilerCrosscheck`` in each report and the
unresolved rate comes from ``summary.unresolvedSymbolsTotal`` divided by
``summary.usesTotal + summary.unresolvedSymbolsTotal``.

Exit code 0 when every check passes, 1 on any mismatch or missing input.
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

# The five registered v2 primary cases, in registered order
# (docs/heldout-v2-plan.md section 2).
V2_CASE_SHAS = (
    "f5a34301592bb62474489de79069d7873ffe070e",
    "17778ff224c38fe03999cac8caa1814b68fd0ef2",
    "b1a941400d68445d76056ab8833cd6d2e3455954",
    "5fcd0c3ad7727850c47602b17530dc355e5bd097",
    "d54b56b91c11f21b97d4903143b04b7c1f10c255",
)

REPO_ROOT = Path(__file__).resolve().parent.parent


def load_metrics(reports_dir: Path) -> dict[str, int]:
    """Read the v2 analysis reports and return pooled coverage/unresolved counts."""
    totals = {
        "uses": 0,
        "unresolved": 0,
        "unique_errors": 0,
        "covered": 0,
        "missed": 0,
    }
    for sha in V2_CASE_SHAS:
        path = reports_dir / f"{sha}-analysis.json"
        if not path.is_file():
            raise FileNotFoundError(f"missing analysis report: {path}")
        report = json.loads(path.read_text(encoding="utf-8"))
        summary = report["summary"]
        crosscheck = report["compilerCrosscheck"]
        uses = int(summary["usesTotal"])
        unresolved = int(summary["unresolvedSymbolsTotal"])
        affected = int(summary["affected"])
        unaffected = int(summary["unaffected"])
        unique_errors = int(crosscheck["uniqueErrors"])
        covered = int(crosscheck["covered"])
        missed = int(crosscheck["missed"])
        if len(report.get("uses", [])) != uses:
            raise ValueError(f"{path}: len(uses) != summary.usesTotal")
        if len(report.get("unresolved", [])) != unresolved:
            raise ValueError(f"{path}: len(unresolved) != summary.unresolvedSymbolsTotal")
        if affected + unaffected != uses:
            raise ValueError(f"{path}: affected + unaffected != usesTotal")
        if covered + missed != unique_errors:
            raise ValueError(f"{path}: covered + missed != uniqueErrors")
        totals["uses"] += uses
        totals["unresolved"] += unresolved
        totals["unique_errors"] += unique_errors
        totals["covered"] += covered
        totals["missed"] += missed
    if totals["unique_errors"] == 0:
        raise ValueError("no unique compiler errors in the v2 reports")
    return totals


def check_number(text: str, label: str, token: str, pattern: str) -> bool:
    """Return True when a regex ``pattern`` matches, printing PASS or FAIL."""
    if re.search(pattern, text):
        print(f"PASS {label}: {token}")
        return True
    print(f"FAIL {label}: expected {token}", file=sys.stderr)
    return False


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--readme", type=Path, default=REPO_ROOT / "README.md")
    parser.add_argument("--reports-dir", type=Path, default=REPO_ROOT / "reports")
    args = parser.parse_args(argv)

    try:
        totals = load_metrics(args.reports_dir)
        readme = args.readme.read_text(encoding="utf-8")
    except (OSError, ValueError, KeyError, json.JSONDecodeError) as exc:
        print(f"FAIL cannot read inputs: {exc}", file=sys.stderr)
        return 1

    covered = totals["covered"]
    errors = totals["unique_errors"]
    coverage_token = f"{covered}/{errors}"
    coverage_pct = f"{covered * 100.0 / errors:.1f}%"
    unresolved_total = totals["unresolved"]
    uses_total = totals["uses"]
    unresolved_denom = uses_total + unresolved_total
    unresolved_token = f"{unresolved_total}/{unresolved_denom}"

    ok = True
    ok &= check_number(
        readme,
        "coverage count",
        coverage_token,
        rf"(?<![\d/]){re.escape(coverage_token)}(?![\d/])",
    )
    ok &= check_number(
        readme,
        "coverage percentage",
        coverage_pct,
        rf"(?<![\d.]){re.escape(coverage_pct)}(?![\d])",
    )
    ok &= check_number(
        readme,
        "unresolved count",
        unresolved_token,
        rf"(?<![\d/]){re.escape(unresolved_token)}(?![\d/])",
    )
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())

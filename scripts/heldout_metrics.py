#!/usr/bin/env python3
"""Held-out evaluation metrics for the four evaluable cases.

Subcommands
-----------
sample   read the four evaluable reports, print automatic metrics, and draw
         the stratified manual sample with seed 20261214. Writes
         reports/heldout-metrics.json and reports/heldout-sample.txt.
score    read a verdicts JSON (written by the adjudicator) and print pooled
         precision with Wilson 95% confidence intervals.

The case order, seed and strata are fixed in docs/heldout-evaluation.md before
the run. Nothing here touches the analyzer.
"""

from __future__ import annotations

import json
import math
import random
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
REPORTS = ROOT / "reports"
SEED = 20261214
PER_STRATUM = 10
# Evaluable set in pre-registered order. 8502 (spec 1) failed symlink
# extraction, 249c (spec 2) had no offline Maven classpath, abe2 (backup 7)
# has an empty spring-boot-starter jar, so the registered backup 5b90 (spec 6)
# fills the fourth slot. See docs/heldout-evaluation.md section 6.
CASES = [
    "115827c6675f532a4d33751d1a0c0ba394bbd304",
    "c7c9590a206d4fb77dd05b9df391d888e6181667",
    "8e1f0f08eef839903067c7c11432117c4897d0cd",
    "5b90c67ef2d2ebb296534ea2ce8d8955cf6854c7",
]


def load(sha: str) -> dict:
    return json.loads((REPORTS / f"{sha}-analysis.json").read_text(encoding="utf-8"))


def wilson(k: int, n: int, z: float = 1.959963984540054) -> list[float]:
    if n == 0:
        return [0.0, 0.0]
    p = k / n
    denom = 1 + z * z / n
    centre = (p + z * z / (2 * n)) / denom
    half = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / denom
    return [max(0.0, centre - half), min(1.0, centre + half)]


def sample() -> int:
    rng = random.Random(SEED)
    rows = []
    lines = [
        "Held-out manual verdict sample",
        f"seed={SEED} strata=affected/unaffected per case, up to {PER_STRATUM} each",
        "Adjudicate with javap on the extracted old/new jars plus the source line.",
        "affected correct  = member/type absent from new jar, or old signature not source-compatible",
        "unaffected correct = member/type present and source-compatible in new jar",
        "ambiguous = incorrect (conservative)",
        "",
    ]
    totals = {"uses": 0, "affected": 0, "unaffected": 0, "unresolved": 0}
    covered = 0
    errors = 0
    for sha in CASES:
        d = load(sha)
        s = d["summary"]
        cc = d.get("compilerCrosscheck") or {}
        totals["uses"] += s["usesTotal"]
        totals["affected"] += s["affected"]
        totals["unaffected"] += s["unaffected"]
        totals["unresolved"] += s["unresolvedSymbolsTotal"]
        covered += cc.get("covered", 0)
        errors += cc.get("uniqueErrors", 0)
        n = s["usesTotal"] + s["unresolvedSymbolsTotal"]
        rate = s["unresolvedSymbolsTotal"] / n if n else 0.0
        lines.append(f"== {sha}  {d.get('case', {}).get('project', '')} "
                     f"// {d.get('case', {}).get('library', '')}")
        lines.append(f"uses={s['usesTotal']} affected={s['affected']} "
                     f"unaffected={s['unaffected']} unresolved={s['unresolvedSymbolsTotal']} "
                     f"unresolvedRate={rate:.4f} coverage={cc.get('covered', 0)}/{cc.get('uniqueErrors', 0)}")
        changes = {c["id"]: c for c in d.get("apiChanges", [])}
        by_status = {"affected": [], "unaffected": []}
        for u in d["uses"]:
            by_status.setdefault(u["status"], []).append(u)
        for status in ("affected", "unaffected"):
            pop = by_status[status]
            k = min(PER_STRATUM, len(pop))
            chosen = rng.sample(pop, k) if k else []
            lines.append(f"-- {status}: population={len(pop)} sampled={k}")
            for u in chosen:
                desc = "; ".join(
                    f"{cid}: {changes[cid]['description']}" if cid in changes else cid
                    for cid in u.get("changes", [])
                )
                rows.append({
                    "case": sha, "id": u["id"], "status": status,
                    "kind": u["kind"], "file": u["file"], "line": u["line"],
                    "column": u["column"], "code": u["code"],
                    "symbol": u["symbol"], "declaringType": u["declaringType"],
                    "receiverType": u["receiverType"], "returnType": u["returnType"],
                    "changes": u.get("changes", []), "changeDescriptions": desc,
                    "reason": u.get("reason"),
                })
                lines.append(
                    f"  {u['id']} {u['kind']} {u['file']}:{u['line']}:{u['column']}\n"
                    f"    code: {u['code']}\n"
                    f"    symbol: {u['symbol']}  declaring: {u['declaringType']}\n"
                    f"    changes: {desc or '(none)'}\n"
                    f"    reason: {u.get('reason')}"
                )
        lines.append("")

    pooled_rate = totals["unresolved"] / (totals["uses"] + totals["unresolved"]) \
        if totals["uses"] + totals["unresolved"] else 0.0
    coverage = covered / errors if errors else 0.0
    lines.append(f"POOLED coverage={covered}/{errors} ({coverage:.4f}) "
                 f"uses={totals['uses']} affected={totals['affected']} "
                 f"unaffected={totals['unaffected']} unresolved={totals['unresolved']} "
                 f"unresolvedRate={pooled_rate:.4f}")
    lines.append(f"sample rows={len(rows)}")

    out = {
        "seed": SEED,
        "perStratum": PER_STRATUM,
        "cases": CASES,
        "totals": totals,
        "coverage": {"covered": covered, "uniqueErrors": errors, "rate": coverage},
        "unresolvedRate": pooled_rate,
        "sample": rows,
    }
    (REPORTS / "heldout-metrics.json").write_text(
        json.dumps(out, indent=2) + "\n", encoding="utf-8")
    (REPORTS / "heldout-sample.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print("\n".join(lines))
    return 0


def score(path: str) -> int:
    verdicts = json.loads(Path(path).read_text(encoding="utf-8"))
    out = {}
    for status in ("affected", "unaffected"):
        vs = [v for v in verdicts if v["status"] == status]
        k = sum(1 for v in vs if v["correct"])
        out[status] = {"correct": k, "n": len(vs),
                       "rate": (k / len(vs)) if vs else None,
                       "wilson95": wilson(k, len(vs))}
    all_vs = verdicts
    k = sum(1 for v in all_vs if v["correct"])
    out["pooled"] = {"correct": k, "n": len(all_vs),
                     "rate": (k / len(all_vs)) if all_vs else None,
                     "wilson95": wilson(k, len(all_vs))}
    print(json.dumps(out, indent=2))
    return 0


if __name__ == "__main__":
    if len(sys.argv) < 2 or sys.argv[1] not in ("sample", "score"):
        print(__doc__)
        sys.exit(2)
    if sys.argv[1] == "sample":
        sys.exit(sample())
    if len(sys.argv) != 3:
        print("usage: heldout_metrics.py score <verdicts.json>")
        sys.exit(2)
    sys.exit(score(sys.argv[2]))

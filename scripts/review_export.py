#!/usr/bin/env python3
"""Export a blinded manual-review sample from the finished held-out results.

This script reads only finished ``reports/<case>-analysis.json`` files and
never edits the analyzer, ``scripts/heldout_metrics.py``, or any existing
result. It draws a deterministic stratified sample from three analyzer
statuses and writes:

  reports/review-export/blinded-review-sheet.csv
  reports/review-export/review-key.json
  reports/review-export/manifest.json

Fixed seed and sample sizes (also written to manifest.json):
  SEED = 20261215
  SAMPLE_SIZES = affected: 5, unaffected: 15
  UNRESOLVED_PER_CASE = 3 (fixed quota per case; fewer entries are taken if
  the case has fewer, with inLibraryScope entries taken first within each case)

The finished case list has four evaluable cases. The frozen pre-registration
(docs/heldout-evaluation.md) lists five primary cases plus two backups, but two
primaries were environment-unusable (8502: symlink extraction; 249c: offline
Maven classpath), one backup (5b90) filled the fourth slot, and backup 7
(abe2) was also not evaluable because its updated artifact jar was empty.
"""

from __future__ import annotations

import argparse
import csv
import hashlib
import json
import random
import sys
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parent.parent

SEED = 20261215
SAMPLE_SIZES = {
    "affected": 5,
    "unaffected": 15,
}
UNRESOLVED_PER_CASE = 3
STRATA = ("affected", "unaffected", "unresolved")
QUESTION = "Would this break on upgrade?"

# The four evaluable cases from scripts/heldout_metrics.py, in its fixed order.
CASES = (
    "115827c6675f532a4d33751d1a0c0ba394bbd304",
    "c7c9590a206d4fb77dd05b9df391d888e6181667",
    "8e1f0f08eef839903067c7c11432117c4897d0cd",
    "5b90c67ef2d2ebb296534ea2ce8d8955cf6854c7",
)

BLINDED_COLUMNS = (
    "review_id",
    "code_line",
    "old_api_signature",
    "new_api_signature",
    "question",
)


def sha256_file(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def format_old_signature(use: dict[str, Any]) -> str:
    symbol = use.get("symbol") or use.get("declaringType") or ""
    return_type = use.get("returnType")
    if return_type and "#" in symbol:
        return f"{return_type} {symbol}"
    return symbol or "(not recorded)"


def format_new_signature(
    use: dict[str, Any], changes_by_id: dict[str, dict[str, Any]]
) -> str:
    old_signature = format_old_signature(use)
    linked = [
        changes_by_id[change_id]
        for change_id in use.get("changes", [])
        if change_id in changes_by_id
    ]
    if not linked:
        return old_signature

    rendered: list[str] = []
    for change in linked:
        kind = change.get("kind", "")
        new_name = change.get("newName")
        if kind == "return_type_changed" and new_name:
            rendered.append(f"{new_name} {use.get('symbol', '')}".strip())
        elif kind == "superclass_changed" and new_name:
            rendered.append(f"extends {new_name}")
        elif new_name:
            rendered.append(str(new_name))
        elif kind.endswith("_removed"):
            rendered.append("[not present in new API]")
        else:
            rendered.append("[new signature not recorded in API diff]")
    return "; ".join(dict.fromkeys(rendered)) or old_signature


def load_population(reports_dir: Path) -> tuple[dict[str, list[dict[str, Any]]], list[dict[str, str]]]:
    strata: dict[str, list[dict[str, Any]]] = {stratum: [] for stratum in STRATA}
    inputs: list[dict[str, str]] = []

    for case_sha in CASES:
        report_path = reports_dir / f"{case_sha}-analysis.json"
        if not report_path.is_file():
            raise FileNotFoundError(f"missing finished analysis report: {report_path}")
        report = json.loads(report_path.read_text(encoding="utf-8"))
        inputs.append(
            {
                "case": case_sha,
                "path": report_path.as_posix(),
                "sha256": sha256_file(report_path),
            }
        )
        changes_by_id = {
            change["id"]: change for change in report.get("apiChanges", [])
        }
        case_info = report.get("case", {})

        for use in report.get("uses", []):
            status = use.get("status")
            if status not in strata:
                continue
            old_signature = format_old_signature(use)
            new_signature = format_new_signature(use, changes_by_id)
            changes = use.get("changes", [])
            change_descriptions = [
                f"{change_id}: {changes_by_id[change_id].get('description', '')}"
                if change_id in changes_by_id
                else str(change_id)
                for change_id in changes
            ]
            strata[status].append(
                {
                    "stratum": status,
                    "case_sha": case_sha,
                    "project": case_info.get("project"),
                    "library": case_info.get("library"),
                    "item_id": use.get("id"),
                    "source_file": use.get("file"),
                    "line": use.get("line"),
                    "column": use.get("column"),
                    "kind": use.get("kind"),
                    "code_line": use.get("code", ""),
                    "old_api_signature": old_signature,
                    "new_api_signature": new_signature,
                    "changes": changes,
                    "change_descriptions": change_descriptions,
                    "reason": use.get("reason"),
                }
            )

        for unresolved in report.get("unresolved", []):
            strata["unresolved"].append(
                {
                    "stratum": "unresolved",
                    "case_sha": case_sha,
                    "project": case_info.get("project"),
                    "library": case_info.get("library"),
                    "item_id": unresolved.get("id"),
                    "source_file": unresolved.get("file"),
                    "line": unresolved.get("line"),
                    "column": unresolved.get("column"),
                    "kind": unresolved.get("kind"),
                    "code_line": unresolved.get("code", ""),
                    # The frozen report has no linked signature for unresolved nodes.
                    "old_api_signature": "(not recorded)",
                    "new_api_signature": "(not recorded)",
                    "changes": [],
                    "change_descriptions": [],
                    "reason": unresolved.get("reason"),
                    "in_library_scope": unresolved.get("inLibraryScope"),
                }
            )

    return strata, inputs


def draw_unresolved(
    unresolved: list[dict[str, Any]], rng: random.Random
) -> tuple[list[dict[str, Any]], dict[str, dict[str, int]]]:
    """Draw a fixed per-case quota, taking inLibraryScope entries first."""
    chosen: list[dict[str, Any]] = []
    per_case: dict[str, dict[str, int]] = {}
    for case_sha in CASES:
        case_pool = [item for item in unresolved if item["case_sha"] == case_sha]
        in_scope = [item for item in case_pool if item.get("in_library_scope") is True]
        out_of_scope = [
            item for item in case_pool if item.get("in_library_scope") is not True
        ]
        quota = min(UNRESOLVED_PER_CASE, len(case_pool))
        take_in = min(quota, len(in_scope))
        take_out = quota - take_in
        picked_in = rng.sample(in_scope, take_in) if take_in else []
        picked_out = rng.sample(out_of_scope, take_out) if take_out else []
        chosen.extend(picked_in)
        chosen.extend(picked_out)
        per_case[case_sha] = {
            "population": len(case_pool),
            "in_library_scope": len(in_scope),
            "out_of_library_scope": len(out_of_scope),
            "sampled": len(picked_in) + len(picked_out),
            "sampled_in_library_scope": len(picked_in),
            "sampled_out_of_library_scope": len(picked_out),
        }
    return chosen, per_case


def write_csv(path: Path, rows: list[dict[str, str]]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=list(BLINDED_COLUMNS))
        writer.writeheader()
        writer.writerows(rows)


def export(reports_dir: Path, out_dir: Path) -> int:
    strata, inputs = load_population(reports_dir)
    rng = random.Random(SEED)

    chosen_by_stratum: dict[str, list[dict[str, Any]]] = {}
    actual_sizes: dict[str, int] = {}
    for stratum in ("affected", "unaffected"):
        population = strata[stratum]
        requested = SAMPLE_SIZES[stratum]
        k = min(requested, len(population))
        chosen_by_stratum[stratum] = rng.sample(population, k)
        actual_sizes[stratum] = k

    chosen_unresolved, unresolved_by_case = draw_unresolved(
        strata["unresolved"], rng
    )
    chosen_by_stratum["unresolved"] = chosen_unresolved
    actual_sizes["unresolved"] = len(chosen_unresolved)

    selected: list[tuple[str, dict[str, Any]]] = []
    for stratum in STRATA:
        selected.extend((stratum, item) for item in chosen_by_stratum[stratum])
    rng.shuffle(selected)

    width = max(3, len(str(len(selected))))
    sheet_rows: list[dict[str, str]] = []
    key_items: list[dict[str, Any]] = []
    sampled_by_case: dict[str, dict[str, int]] = {
        case_sha: {stratum: 0 for stratum in STRATA} for case_sha in CASES
    }

    for index, (stratum, item) in enumerate(selected, start=1):
        review_id = f"R{index:0{width}d}"
        sheet_rows.append(
            {
                "review_id": review_id,
                "code_line": item["code_line"],
                "old_api_signature": item["old_api_signature"],
                "new_api_signature": item["new_api_signature"],
                "question": QUESTION,
            }
        )
        key_entry = dict(item)
        key_entry["review_id"] = review_id
        key_entry["analyzer_status"] = stratum
        key_items.append(key_entry)
        sampled_by_case[item["case_sha"]][stratum] += 1

    out_dir.mkdir(parents=True, exist_ok=True)
    sheet_path = out_dir / "blinded-review-sheet.csv"
    key_path = out_dir / "review-key.json"
    manifest_path = out_dir / "manifest.json"

    write_csv(sheet_path, sheet_rows)
    requested_sizes = {
        **SAMPLE_SIZES,
        "unresolved_per_case": UNRESOLVED_PER_CASE,
    }
    key_document = {
        "seed": SEED,
        "question": QUESTION,
        "sample_sizes": {
            "requested": requested_sizes,
            "actual": actual_sizes,
        },
        "unresolved_by_case": unresolved_by_case,
        "items": key_items,
    }
    key_path.write_text(
        json.dumps(key_document, indent=2, ensure_ascii=False) + "\n",
        encoding="utf-8",
    )

    manifest = {
        "script": "scripts/review_export.py",
        "seed": SEED,
        "rng": "Python random.Random(SEED)",
        "sampling_method": (
            "Stratified without replacement per stratum, sharing one RNG stream; "
            "affected and unaffected drawn in that fixed order; unresolved drawn "
            "as a fixed per-case quota in fixed CASES order, taking "
            "inLibraryScope entries first within each case and filling any "
            "remaining quota from other unresolved entries; selected items "
            "shuffled with the same RNG before assigning review IDs."
        ),
        "strata_order": list(STRATA),
        "unresolved_sampling": {
            "quota_per_case": UNRESOLVED_PER_CASE,
            "priority": "inLibraryScope entries first within each case",
            "case_order": list(CASES),
            "per_case": unresolved_by_case,
        },
        "sample_sizes": {
            "requested": requested_sizes,
            "actual": actual_sizes,
        },
        "population_sizes": {
            stratum: len(strata[stratum]) for stratum in STRATA
        },
        "sampled_by_case": sampled_by_case,
        "finished_cases": list(CASES),
        "case_list_result": (
            "4 evaluable cases in the finished case list vs 5 primary "
            "(plus 2 backups) in the frozen pre-registration; 2 primaries failed "
            "for environment reasons, backup 5b90 filled the fourth slot, and "
            "backup abe2 was also not evaluable."
        ),
        "inputs": inputs,
        "outputs": {
            "blinded_sheet": {
                "file": sheet_path.name,
                "sha256": sha256_file(sheet_path),
                "columns": list(BLINDED_COLUMNS),
            },
            "key": {
                "file": key_path.name,
                "sha256": sha256_file(key_path),
            },
        },
    }
    manifest_path.write_text(
        json.dumps(manifest, indent=2, ensure_ascii=False) + "\n",
        encoding="utf-8",
    )

    print(f"seed={SEED}")
    print(
        "population "
        + " ".join(f"{stratum}={len(strata[stratum])}" for stratum in STRATA)
    )
    print(
        "sample_sizes requested "
        + " ".join(
            f"{key}={value}" for key, value in requested_sizes.items()
        )
    )
    print(
        "sample_sizes actual "
        + " ".join(f"{stratum}={actual_sizes[stratum]}" for stratum in STRATA)
    )
    print(
        "unresolved_per_case "
        + " ".join(
            f"{case_sha[:7]}={unresolved_by_case[case_sha]['sampled']}"
            f"(in_scope={unresolved_by_case[case_sha]['sampled_in_library_scope']})"
            for case_sha in CASES
        )
    )
    print(f"blinded_sheet={sheet_path.as_posix()}")
    print(f"key={key_path.as_posix()}")
    print(f"manifest={manifest_path.as_posix()}")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Export a seeded three-stratum blinded review sample."
    )
    parser.add_argument(
        "--reports-dir",
        type=Path,
        default=ROOT / "reports",
        help="directory containing <case>-analysis.json files (default: reports/)",
    )
    parser.add_argument(
        "--out-dir",
        type=Path,
        default=None,
        help="output directory (default: <reports-dir>/review-export/)",
    )
    args = parser.parse_args(argv)
    reports_dir = args.reports_dir.resolve()
    out_dir = (args.out_dir or (reports_dir / "review-export")).resolve()
    return export(reports_dir, out_dir)


if __name__ == "__main__":
    sys.exit(main())

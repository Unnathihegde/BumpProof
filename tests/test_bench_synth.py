"""Regression gate for BumpProof-Synth overall F1 score."""

import json
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
BASELINE_PATH = REPO_ROOT / "bench" / "synth" / "baseline.json"
RESULTS_PATH = REPO_ROOT / "bench" / "results" / "synth.json"

sys.path.insert(0, str(REPO_ROOT / "scripts"))
import bench_synth  # noqa: E402


def test_synth_benchmark_has_at_least_60_cases():
    case_dirs = [
        p
        for p in (REPO_ROOT / "bench" / "synth").iterdir()
        if p.is_dir() and (p / "case.yaml").is_file()
    ]
    assert len(case_dirs) >= 60


def test_synth_overall_f1_does_not_drop_more_than_2_points_below_baseline():
    baseline = json.loads(BASELINE_PATH.read_text(encoding="utf-8"))
    if RESULTS_PATH.is_file():
        results = json.loads(RESULTS_PATH.read_text(encoding="utf-8"))
    else:
        results = bench_synth.run_benchmark(out_path=RESULTS_PATH, quiet=True)

    base_f1 = baseline["overall"]["bumpproof"]["f1"]
    curr_f1 = results["overall"]["bumpproof"]["f1"]
    assert curr_f1 >= base_f1 - 2.0, (
        f"BumpProof-Synth F1 dropped from {base_f1:.2f}% to {curr_f1:.2f}% (>2.0 pt drop)"
    )

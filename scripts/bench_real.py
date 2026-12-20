#!/usr/bin/env python3
"""BumpProof-Real benchmark runner over eligible BUMP cases in data/benchmark/.

Supports resumable per-case caching in work/<sha>/bench_real_cache.json,
parallel execution (--workers), deterministic sha256(sha) % 10 dev/test split,
and outputs bench/results/real.json and bench/results/real.md.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import hashlib
import json
import subprocess
import sys
import time
from collections import Counter, defaultdict
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
BENCH_DIR = REPO_ROOT / "data" / "benchmark"
WORK_DIR = REPO_ROOT / "work"
LOGS_DIR = REPO_ROOT / "logs"
REPORTS_DIR = REPO_ROOT / "reports"
DEFAULT_JSON = REPO_ROOT / "bench" / "results" / "real.json"
DEFAULT_MD = REPO_ROOT / "bench" / "results" / "real.md"
ANALYZER_JAR = REPO_ROOT / "analyzer" / "target" / "analyzer-jar-with-dependencies.jar"

sys.path.insert(0, str(REPO_ROOT / "scripts"))
import bench_synth  # noqa: E402
import run_case  # noqa: E402


def case_split(sha: str) -> str:
    bucket = int(hashlib.sha256(sha.encode("utf-8")).hexdigest(), 16) % 10
    return "test" if bucket < 2 else "dev"


def discover_eligible() -> list[dict]:
    cases: list[dict] = []
    for path in sorted(BENCH_DIR.glob("*.json")):
        data = json.loads(path.read_text(encoding="utf-8"))
        dep = data.get("updatedDependency") or {}
        if (
            data.get("failureCategory") == "COMPILATION_FAILURE"
            and dep.get("updatedFileType") == "JAR"
            and dep.get("versionUpdateType") in ("major", "minor", "patch")
        ):
            sha = data.get("breakingCommit") or path.stem
            cases.append(
                {
                    "sha": sha,
                    "project": data.get("project", ""),
                    "library": f"{dep.get('dependencyGroupID', '')}:{dep.get('dependencyArtifactID', '')}",
                    "versionUpdateType": dep.get("versionUpdateType", ""),
                    "split": case_split(sha),
                    "pre_image": data.get("preCommit", {}).get("dockerImage")
                    or f"ghcr.io/chains-project/breaking-updates:{sha}-pre",
                    "breaking_image": data.get("breakingCommitDockerImage")
                    or f"ghcr.io/chains-project/breaking-updates:{sha}-breaking",
                    "json_path": str(path),
                }
            )
    return cases


def docker_available() -> bool:
    try:
        p = subprocess.run(
            ["docker", "info"],
            capture_output=True,
            text=True,
            timeout=15,
        )
        return p.returncode == 0
    except (OSError, subprocess.SubprocessError):
        return False


def image_exists(image: str) -> bool:
    p = subprocess.run(
        ["docker", "image", "inspect", image],
        capture_output=True,
        text=True,
        timeout=15,
    )
    return p.returncode == 0


def ensure_image_no_repull(image: str) -> bool:
    if image_exists(image):
        return True
    p = subprocess.run(
        ["docker", "pull", image],
        capture_output=True,
        text=True,
        timeout=600,
    )
    return p.returncode == 0


def classify_miss(err: dict, api_changes: list[dict]) -> str:
    msg = (err.get("message") or "").lower()
    reason = (err.get("reason") or "").lower()
    if "wrong version" in msg or "bad class file" in msg or "class file" in msg:
        return "class-file version"
    if "only unresolved node(s)" in reason:
        return "resolver gap"
    if "uses exist at this line but none is marked affected" in reason:
        return "linking gap"
    if "no library-resolved use was found" in reason:
        # Check if message mentions a package outside changed apiChanges
        pkgs = {
            (c.get("oldName") or "").rsplit(".", 1)[0]
            for c in api_changes
            if "." in (c.get("oldName") or "")
        }
        if "package " in msg and not any(p.lower() in msg for p in pkgs if p):
            return "transitive"
        return "extraction gap"
    return "other"


def _infra_fail(case: dict, reason: str, duration_s: float) -> dict:
    return {
        "sha": case["sha"],
        "project": case["project"],
        "library": case["library"],
        "split": case["split"],
        "status": "infra_failed",
        "reason": reason,
        "duration_s": round(duration_s, 2),
    }


def _analyzer_fail(case: dict, reason: str, duration_s: float) -> dict:
    return {
        "sha": case["sha"],
        "project": case["project"],
        "library": case["library"],
        "split": case["split"],
        "status": "analyzer_failed",
        "reason": reason,
        "duration_s": round(duration_s, 2),
    }


def _evaluate_from_report(case: dict, report_path: Path, duration_s: float) -> dict:
    report = json.loads(report_path.read_text(encoding="utf-8"))
    cc = report.get("compilerCrosscheck") or {}
    errors = cc.get("errors") or []
    if not errors:
        return _infra_fail(case, "no_compiler_errors_in_log", duration_s)

    truth = {(e["file"], int(e["line"])) for e in errors}
    pred_bp = {
        (u["file"], int(u["line"]))
        for u in report.get("uses", [])
        if u.get("status") == "affected"
    }

    src_root = Path(report.get("inputs", {}).get("source", {}).get("root", ""))
    class_tokens, member_tokens = bench_synth.changed_symbols(report.get("apiChanges", []))
    if src_root.is_dir():
        pred_ig = bench_synth.grep_lines(src_root, class_tokens)
        pred_jn = bench_synth.grep_lines(src_root, member_tokens)
    else:
        pred_ig = set()
        pred_jn = set()

    miss_causes: dict[str, int] = Counter()
    api_changes = report.get("apiChanges", [])
    for e in errors:
        if not e.get("covered"):
            miss_causes[classify_miss(e, api_changes)] += 1

    summary = report.get("summary") or {}
    uses_total = int(summary.get("usesTotal", 0))
    unres_total = int(summary.get("unresolvedSymbolsTotal", 0))

    return {
        "sha": case["sha"],
        "project": case["project"],
        "library": case["library"],
        "split": case["split"],
        "status": "evaluated",
        "reason": None,
        "duration_s": round(duration_s, 2),
        "uses_total": uses_total,
        "unresolved_total": unres_total,
        "unresolved_rate": round(
            unres_total / (uses_total + unres_total) * 100, 2
        )
        if (uses_total + unres_total)
        else 0.0,
        "bumpproof": bench_synth._score_sets(pred_bp, truth),
        "import_grep": bench_synth._score_sets(pred_ig, truth),
        "japicmp_names": bench_synth._score_sets(pred_jn, truth),
        "miss_causes": dict(miss_causes),
    }


def process_case(
    case: dict, java: str, has_docker: bool, refresh: bool = False
) -> dict:
    sha = case["sha"]
    case_work = WORK_DIR / sha
    cache_path = case_work / "bench_real_cache.json"
    if cache_path.is_file() and not refresh:
        return json.loads(cache_path.read_text(encoding="utf-8"))

    t0 = time.monotonic()
    manifest_path = case_work / "extraction.json"
    breaking_log = LOGS_DIR / f"{sha}-breaking.log"
    report_path = REPORTS_DIR / f"{sha}-analysis.json"
    REPORTS_DIR.mkdir(parents=True, exist_ok=True)
    case_work.mkdir(parents=True, exist_ok=True)

    result: dict
    # Fast path: use cached extraction + breaking log without Docker if available.
    if manifest_path.is_file() and breaking_log.is_file():
        parsed = run_case.parse_maven(breaking_log.read_text(encoding="utf-8", errors="replace"))
        if parsed.get("compiler_error_count_unique", 0) == 0:
            reason = parsed.get("reason") or "no_compiler_errors_in_log"
            result = _infra_fail(case, reason, time.monotonic() - t0)
        else:
            proc = subprocess.run(
                [
                    java,
                    "-jar",
                    str(ANALYZER_JAR),
                    "--manifest",
                    str(manifest_path),
                    "--out",
                    str(report_path),
                ],
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                timeout=300,
            )
            if proc.returncode != 0 or not report_path.is_file():
                result = _analyzer_fail(case, f"analyzer_exit_{proc.returncode}", time.monotonic() - t0)
            else:
                result = _evaluate_from_report(case, report_path, time.monotonic() - t0)
    elif not has_docker:
        result = _infra_fail(case, "docker_unavailable", time.monotonic() - t0)
    else:
        if not (
            ensure_image_no_repull(case["pre_image"])
            and ensure_image_no_repull(case["breaking_image"])
        ):
            result = _infra_fail(case, "image_missing", time.monotonic() - t0)
        else:
            # Ensure -breaking.log exists via run_case if missing.
            if not breaking_log.is_file():
                rc_proc = subprocess.run(
                    [sys.executable, str(REPO_ROOT / "scripts" / "run_case.py"), "run", sha, "--no-pull", "--no-note"],
                    capture_output=True,
                    text=True,
                    encoding="utf-8",
                    errors="replace",
                    timeout=900,
                )
                if rc_proc.returncode != 0 and not breaking_log.is_file():
                    result = _infra_fail(case, f"run_case_exit_{rc_proc.returncode}", time.monotonic() - t0)
                    cache_path.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
                    return result

            an_proc = subprocess.run(
                [sys.executable, str(REPO_ROOT / "scripts" / "analyze.py"), sha, "--no-build", "--reports-dir", str(REPORTS_DIR)],
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                timeout=600,
            )
            if an_proc.returncode == 0 and report_path.is_file():
                result = _evaluate_from_report(case, report_path, time.monotonic() - t0)
            elif an_proc.returncode in (2, 64):
                out = (an_proc.stdout + "\n" + an_proc.stderr).lower()
                reason = "maven_offline_failure" if "classpath" in out else "extract_failed"
                result = _infra_fail(case, reason, time.monotonic() - t0)
            else:
                result = _analyzer_fail(case, f"analyze_exit_{an_proc.returncode}", time.monotonic() - t0)

    cache_path.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    return result


def summarize_results(results: list[dict]) -> dict:
    status_counts = Counter(r["status"] for r in results)
    infra_reasons = Counter(r["reason"] for r in results if r["status"] == "infra_failed")
    evaluated = [r for r in results if r["status"] == "evaluated"]

    def pool(rows: list[dict]) -> dict:
        out: dict = {"evaluated": len(rows)}
        for tool in ("bumpproof", "import_grep", "japicmp_names"):
            if not rows:
                out[tool] = {"tp": 0, "fp": 0, "fn": 0, "precision": 0.0, "recall": 0.0, "f1": 0.0}
                continue
            tp = sum(r[tool]["tp"] for r in rows)
            fp = sum(r[tool]["fp"] for r in rows)
            fn = sum(r[tool]["fn"] for r in rows)
            out[tool] = bench_synth._metrics_from_counts(tp, fp, fn)
        uses = sum(r["uses_total"] for r in rows)
        unres = sum(r["unresolved_total"] for r in rows)
        out["unresolved_rate"] = round(unres / (uses + unres) * 100, 2) if (uses + unres) else 0.0
        out["runtime_s"] = round(sum(r["duration_s"] for r in rows), 2)
        return out

    by_split = {}
    for sp in ("dev", "test"):
        by_split[sp] = pool([r for r in evaluated if r["split"] == sp])

    miss_totals: dict[str, int] = defaultdict(int)
    for r in evaluated:
        for k, v in r.get("miss_causes", {}).items():
            miss_totals[k] += v

    return {
        "total_cases": len(results),
        "status_counts": dict(status_counts),
        "infra_reasons": dict(infra_reasons),
        "overall": pool(evaluated),
        "by_split": by_split,
        "miss_causes": dict(miss_totals),
    }


def format_markdown(payload: dict) -> str:
    s = payload["summary"]
    lines = [
        "# BumpProof-Real Results",
        "",
        f"Total cases: **{s['total_cases']}** | Evaluated: **{s['status_counts'].get('evaluated', 0)}** "
        f"| Infra failed: **{s['status_counts'].get('infra_failed', 0)}** "
        f"| Analyzer failed: **{s['status_counts'].get('analyzer_failed', 0)}**",
        "",
    ]
    if s["infra_reasons"]:
        lines.append("Infra failure reasons: " + ", ".join(f"`{k}`: {v}" for k, v in sorted(s["infra_reasons"].items())))
        lines.append("")

    lines.extend([
        "## Pooled Metrics (Evaluated Cases Only)",
        "",
        "| Scope / Tool | TP | FP | FN | Precision% | Recall% | F1% | Unresolved% | Runtime (s) |",
        "| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |",
    ])
    for scope, block in [("overall", s["overall"]), ("dev", s["by_split"]["dev"]), ("test", s["by_split"]["test"])]:
        for tool in ("bumpproof", "import_grep", "japicmp_names"):
            m = block[tool]
            unr = f"{block['unresolved_rate']:.2f}" if tool == "bumpproof" else "-"
            rt = f"{block['runtime_s']:.2f}" if tool == "bumpproof" else "-"
            lines.append(
                f"| `{scope}` / `{tool}` | {m['tp']} | {m['fp']} | {m['fn']} | "
                f"{m['precision']:.2f} | {m['recall']:.2f} | {m['f1']:.2f} | {unr} | {rt} |"
            )

    if s["miss_causes"]:
        lines.extend(["", "## Miss Cause Classification", "", "| Cause | Count |", "| --- | ---: |"])
        for k, v in sorted(s["miss_causes"].items(), key=lambda kv: (-kv[1], kv[0])):
            lines.append(f"| {k} | {v} |")

    return "\n".join(lines) + "\n"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Run BumpProof-Real benchmark.")
    parser.add_argument("--limit", type=int, default=0, help="Max eligible cases to run (0 = all)")
    parser.add_argument("--workers", type=int, default=2, help="Parallel workers")
    parser.add_argument("--split", choices=("all", "dev", "test"), default="all")
    parser.add_argument("--refresh", action="store_true", help="Ignore per-case bench_real_cache.json")
    parser.add_argument("--out-json", type=Path, default=DEFAULT_JSON)
    parser.add_argument("--out-md", type=Path, default=DEFAULT_MD)
    args = parser.parse_args(argv)

    if not ANALYZER_JAR.is_file():
        raise FileNotFoundError(f"analyzer jar not found: {ANALYZER_JAR}")

    java = bench_synth.find_jdk_tool("java")
    has_docker = docker_available()
    cases = discover_eligible()
    if args.split != "all":
        cases = [c for c in cases if c["split"] == args.split]
    if args.limit > 0:
        cases = cases[: args.limit]

    results: list[dict] = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.workers) as pool:
        futs = [pool.submit(process_case, c, java, has_docker, args.refresh) for c in cases]
        for fut in concurrent.futures.as_completed(futs):
            results.append(fut.result())
    results.sort(key=lambda r: r["sha"])

    summary = summarize_results(results)
    payload = {"summary": summary, "cases": results}

    args.out_json.parent.mkdir(parents=True, exist_ok=True)
    args.out_json.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    md = format_markdown(payload)
    args.out_md.write_text(md, encoding="utf-8")
    print(md)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

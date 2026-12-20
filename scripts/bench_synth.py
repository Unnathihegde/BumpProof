#!/usr/bin/env python3
"""BumpProof-Synth benchmark runner (no Docker, no network).

Builds old-lib.jar and new-lib.jar for each case under bench/synth/, derives
ground-truth breaking lines by compiling app/ with javac against old-lib (must
succeed) and new-lib (javac errors = truth), runs the BumpProof analyzer, and
computes line-level precision, recall, and F1 against two baselines:
  - import-grep: flags lines importing or mentioning any changed class
  - japicmp-names: flags lines mentioning any changed member name

Writes results to bench/results/synth.json.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
from collections import defaultdict
from pathlib import Path

import yaml

REPO_ROOT = Path(__file__).resolve().parents[1]
SYNTH_DIR = REPO_ROOT / "bench" / "synth"
DEFAULT_OUT = REPO_ROOT / "bench" / "results" / "synth.json"
DEFAULT_JAR = REPO_ROOT / "analyzer" / "target" / "analyzer-jar-with-dependencies.jar"

sys.path.insert(0, str(REPO_ROOT))
import bumpproof_cli  # noqa: E402

JAVAC_ERROR_RE = re.compile(r"^(.+?\.java):(\d+):\s*error:", re.MULTILINE)


def find_jdk_tool(name: str) -> str:
    exe = f"{name}.exe" if os.name == "nt" else name
    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        cand = Path(java_home) / "bin" / exe
        if cand.is_file():
            return str(cand)
    found = shutil.which(name)
    if found and "javapath" not in found.lower():
        return found
    # Fallback on Windows if javapath shim is on PATH
    for root in (Path("C:/Program Files/Java"), Path("/usr/lib/jvm")):
        if root.is_dir():
            for child in sorted(root.iterdir(), reverse=True):
                cand = child / "bin" / exe
                if cand.is_file():
                    return str(cand)
    if found:
        return found
    raise RuntimeError(f"{name} executable not found")


def compile_jar(
    javac: str, src_dir: Path, jar_path: Path, release: int, work_dir: Path
) -> None:
    java_files = sorted(src_dir.rglob("*.java"))
    if not java_files:
        raise RuntimeError(f"no .java files under {src_dir}")
    classes_dir = work_dir / f"classes-{jar_path.stem}"
    classes_dir.mkdir(parents=True, exist_ok=True)
    cmd = [
        javac,
        "--release",
        str(release),
        "-Xlint:none",
        "-d",
        str(classes_dir),
        *[str(p) for p in java_files],
    ]
    res = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if res.returncode != 0:
        raise RuntimeError(f"failed to compile {src_dir}:\n{res.stdout}\n{res.stderr}")
    with zipfile.ZipFile(jar_path, "w") as zf:
        for cf in sorted(classes_dir.rglob("*.class")):
            zf.write(cf, cf.relative_to(classes_dir).as_posix())


def compile_app(
    javac: str, app_dir: Path, lib_jar: Path, release: int, out_dir: Path
) -> tuple[int, set[tuple[str, int]], str]:
    java_files = sorted(app_dir.rglob("*.java"))
    if not java_files:
        raise RuntimeError(f"no .java files under {app_dir}")
    out_dir.mkdir(parents=True, exist_ok=True)
    cmd = [
        javac,
        "--release",
        str(release),
        "-Xlint:none",
        "-cp",
        str(lib_jar),
        "-d",
        str(out_dir),
        *[str(p) for p in java_files],
    ]
    res = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    output = (res.stdout or "") + "\n" + (res.stderr or "")
    errors: set[tuple[str, int]] = set()
    app_resolved = app_dir.resolve()
    for match in JAVAC_ERROR_RE.finditer(output):
        raw_file = Path(match.group(1)).resolve()
        try:
            rel = raw_file.relative_to(app_resolved).as_posix()
        except ValueError:
            rel = Path(match.group(1)).name
        errors.add((rel, int(match.group(2))))
    return res.returncode, errors, output


def changed_symbols(api_changes: list[dict]) -> tuple[set[str], set[str]]:
    """Return (changed_class_tokens, changed_member_tokens) from apiChanges."""
    classes: set[str] = set()
    members: set[str] = set()
    for ch in api_changes:
        old_name = ch.get("oldName") or ""
        if "#" in old_name:
            owner, rest = old_name.split("#", 1)
            member = rest.split("(", 1)[0]
            _add_class_tokens(classes, owner)
            if member == "<init>":
                _add_class_tokens(members, owner)
            elif member:
                members.add(member)
        elif old_name:
            _add_class_tokens(classes, old_name)
            _add_class_tokens(members, old_name)
    return classes, members


def _add_class_tokens(target: set[str], fqn: str) -> None:
    clean = fqn.replace("$", ".")
    target.add(clean)
    for part in clean.split("."):
        if part and part[0].isupper():
            target.add(part)


def grep_lines(app_dir: Path, tokens: set[str]) -> set[tuple[str, int]]:
    if not tokens:
        return set()
    pattern = re.compile(r"\b(?:" + "|".join(re.escape(t) for t in sorted(tokens)) + r")\b")
    hits: set[tuple[str, int]] = set()
    for jf in sorted(app_dir.rglob("*.java")):
        rel = jf.relative_to(app_dir).as_posix()
        if "/target/" in f"/{rel}" or "/.git/" in f"/{rel}":
            continue
        try:
            text = jf.read_text(encoding="utf-8", errors="replace")
        except OSError:
            continue
        for idx, line in enumerate(text.splitlines(), start=1):
            if pattern.search(line):
                hits.add((rel, idx))
    return hits


def evaluate_case(
    case_dir: Path, javac: str, java: str, analyzer_jar: Path
) -> dict:
    meta = yaml.safe_load((case_dir / "case.yaml").read_text(encoding="utf-8"))
    name = meta["name"]
    change_kind = meta["change_kind"]
    target_java = int(meta.get("target_java", 11))
    new_lib_java = int(meta.get("new_lib_java", target_java))

    with tempfile.TemporaryDirectory(prefix=f"synth-{name}-") as td:
        work = Path(td)
        old_jar = work / "library-old.jar"
        new_jar = work / "library-new.jar"
        compile_jar(javac, case_dir / "old-lib", old_jar, target_java, work)
        compile_jar(javac, case_dir / "new-lib", new_jar, new_lib_java, work)

        pre_rc, pre_errs, pre_out = compile_app(
            javac, case_dir / "app", old_jar, target_java, work / "app-pre"
        )
        if pre_rc != 0 or pre_errs:
            raise RuntimeError(
                f"case {name}: app/ failed to compile against old-lib:\n{pre_out}"
            )

        _, truth, _ = compile_app(
            javac, case_dir / "app", new_jar, target_java, work / "app-new"
        )

        manifest = bumpproof_cli.build_manifest(
            old_jar,
            new_jar,
            case_dir / "app",
            target_java,
            old_jar,
            new_jar,
            work / "no-breaking.log",
        )
        manifest_path = work / "extraction.json"
        report_path = work / "report.json"
        manifest_path.write_text(json.dumps(manifest, indent=2), encoding="utf-8")

        proc = subprocess.run(
            [java, "-jar", str(analyzer_jar), "--manifest", str(manifest_path), "--out", str(report_path)],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=120,
        )
        if proc.returncode != 0:
            raise RuntimeError(
                f"case {name}: analyzer failed ({proc.returncode}):\n{proc.stderr}\n{proc.stdout}"
            )
        report = json.loads(report_path.read_text(encoding="utf-8"))

    pred_bp = {
        (u["file"], int(u["line"]))
        for u in report.get("uses", [])
        if u.get("status") == "affected"
    }
    class_tokens, member_tokens = changed_symbols(report.get("apiChanges", []))
    pred_import_grep = grep_lines(case_dir / "app", class_tokens)
    pred_japicmp_names = grep_lines(case_dir / "app", member_tokens)

    return {
        "name": name,
        "change_kind": change_kind,
        "truth": sorted([list(x) for x in truth]),
        "bumpproof": _score_sets(pred_bp, truth),
        "import_grep": _score_sets(pred_import_grep, truth),
        "japicmp_names": _score_sets(pred_japicmp_names, truth),
        "pred_bumpproof": sorted([list(x) for x in pred_bp]),
        "unresolved_count": report.get("summary", {}).get("unresolvedSymbolsTotal", 0),
    }


def _score_sets(pred: set[tuple[str, int]], truth: set[tuple[str, int]]) -> dict:
    tp = len(pred & truth)
    fp = len(pred - truth)
    fn = len(truth - pred)
    return _metrics_from_counts(tp, fp, fn)


def _metrics_from_counts(tp: int, fp: int, fn: int) -> dict:
    prec = tp / (tp + fp) if (tp + fp) else (1.0 if fn == 0 else 0.0)
    rec = tp / (tp + fn) if (tp + fn) else (1.0 if fp == 0 else 0.0)
    f1 = (2 * prec * rec / (prec + rec)) if (prec + rec) else 0.0
    return {
        "tp": tp,
        "fp": fp,
        "fn": fn,
        "precision": round(prec * 100, 2),
        "recall": round(rec * 100, 2),
        "f1": round(f1 * 100, 2),
    }


def aggregate(results: list[dict]) -> dict:
    tools = ("bumpproof", "import_grep", "japicmp_names")
    overall = {}
    for tool in tools:
        tp = sum(r[tool]["tp"] for r in results)
        fp = sum(r[tool]["fp"] for r in results)
        fn = sum(r[tool]["fn"] for r in results)
        overall[tool] = _metrics_from_counts(tp, fp, fn)

    by_kind: dict[str, dict] = {}
    grouped: dict[str, list[dict]] = defaultdict(list)
    for r in results:
        grouped[r["change_kind"]].append(r)
    for kind in sorted(grouped):
        rows = grouped[kind]
        entry: dict = {"cases": len(rows)}
        for tool in tools:
            tp = sum(r[tool]["tp"] for r in rows)
            fp = sum(r[tool]["fp"] for r in rows)
            fn = sum(r[tool]["fn"] for r in rows)
            entry[tool] = _metrics_from_counts(tp, fp, fn)
        by_kind[kind] = entry
    return {"overall": overall, "by_kind": by_kind}


def print_table(summary: dict, total_cases: int) -> None:
    print(f"BumpProof-Synth ({total_cases} cases)")
    print("-" * 88)
    print(f"{'Category / Tool':<36} {'TP':>4} {'FP':>4} {'FN':>4} {'Prec%':>7} {'Rec%':>7} {'F1%':>7}")
    print("-" * 88)
    for tool in ("bumpproof", "import_grep", "japicmp_names"):
        m = summary["overall"][tool]
        print(
            f"{'OVERALL [' + tool + ']':<36} {m['tp']:>4} {m['fp']:>4} {m['fn']:>4} "
            f"{m['precision']:>7.2f} {m['recall']:>7.2f} {m['f1']:>7.2f}"
        )
    print("-" * 88)
    for kind, row in summary["by_kind"].items():
        m = row["bumpproof"]
        ig = row["import_grep"]
        jn = row["japicmp_names"]
        print(
            f"{kind + ' (' + str(row['cases']) + ')':<36} {m['tp']:>4} {m['fp']:>4} {m['fn']:>4} "
            f"{m['precision']:>7.2f} {m['recall']:>7.2f} {m['f1']:>7.2f}  "
            f"(ig={ig['f1']:.1f}%, jn={jn['f1']:.1f}%)"
        )


def run_benchmark(
    synth_dir: Path = SYNTH_DIR,
    out_path: Path = DEFAULT_OUT,
    analyzer_jar: Path = DEFAULT_JAR,
    workers: int = 4,
    quiet: bool = False,
) -> dict:
    if not analyzer_jar.is_file():
        raise FileNotFoundError(f"analyzer jar not found: {analyzer_jar}")
    javac = find_jdk_tool("javac")
    java = find_jdk_tool("java")
    case_dirs = sorted(p for p in synth_dir.iterdir() if p.is_dir() and (p / "case.yaml").is_file())
    if not case_dirs:
        raise RuntimeError(f"no synth cases found in {synth_dir}")

    results: list[dict] = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as pool:
        futs = [pool.submit(evaluate_case, d, javac, java, analyzer_jar) for d in case_dirs]
        for fut in concurrent.futures.as_completed(futs):
            results.append(fut.result())
    results.sort(key=lambda r: r["name"])

    summary = aggregate(results)
    payload = {
        "case_count": len(results),
        "overall": summary["overall"],
        "by_kind": summary["by_kind"],
        "cases": results,
    }
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    if not quiet:
        print_table(summary, len(results))
    return payload


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Run the BumpProof-Synth benchmark.")
    parser.add_argument("--synth-dir", type=Path, default=SYNTH_DIR)
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT)
    parser.add_argument("--analyzer-jar", type=Path, default=DEFAULT_JAR)
    parser.add_argument("--workers", type=int, default=4)
    parser.add_argument("--quiet", action="store_true")
    args = parser.parse_args(argv)
    run_benchmark(
        synth_dir=args.synth_dir,
        out_path=args.out,
        analyzer_jar=args.analyzer_jar,
        workers=args.workers,
        quiet=args.quiet,
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

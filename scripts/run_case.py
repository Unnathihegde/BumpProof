#!/usr/bin/env python3
"""run_case.py — reproduce a single BUMP case from ghcr.io/chains-project/breaking-updates.

Why this script looks like this
-------------------------------
1. The image's DEFAULT CMD is what produced the benchmark label. All 1142
   `*ReproductionCommand` strings in data/benchmark are literally
   `docker run <image>` with no arguments (verified), so "run the JSON command"
   and "run the image" are the SAME invocation. We run the image and record its
   effective CMD from `docker image inspect` into the report, so the report
   shows exactly what executed.

2. That CMD is  sh -c "mvn clean test -B | tee %s.log"
   A POSIX shell pipeline returns the exit status of its LAST command (tee),
   so `docker run` exits 0 even when Maven fails. The container exit code is
   therefore NOT the pass/fail signal. We parse the log for BUILD SUCCESS /
   BUILD FAILURE. (The `%s.log` is an unsubstituted build-template placeholder
   inside the image; it is discarded with --rm and does not affect us.)

3. `--network none`: dependencies are baked into the image's ~/.m2. If Maven
   still reaches for the network, that is classified as a NON_COMPILE_FAILURE,
   never as a reproduced break.

Exit codes
----------
 0  REPRODUCED_COMPILE_FAILURE  breaking build fails with a compiler error
 2  PRE_FAILED                  the -pre image did not build; case unusable
 3  NOT_REPRODUCED              the -breaking image built cleanly
 4  NON_COMPILE_FAILURE         breaking failed, but not at compilation
 5  IMAGE_UNAVAILABLE           image missing and not pulled / pull denied
 6  TIMEOUT                     a run exceeded --timeout
 7  UNCLASSIFIED                no BUILD marker and not a timeout
64  environment/usage problem (Docker not running, bad arguments)

Usage
-----
    python scripts/run_case.py list [--category COMPILATION_FAILURE] [--dedupe] [--limit 10]
    python scripts/run_case.py run <sha-or-path> [--timeout 1800] [--no-pull] [--no-note]
"""

from __future__ import annotations

import argparse
import json
import re
import secrets
import shutil
import subprocess
import sys
import time
from pathlib import Path
from typing import Any, NoReturn

ROOT = Path(__file__).resolve().parents[1]
BENCHMARK_DIR = ROOT / "data" / "benchmark"
LOG_DIR = ROOT / "logs"
REPORT_DIR = ROOT / "reports"
NOTE_DIR = ROOT / "notes"
NOTE_TEMPLATE = NOTE_DIR / "TEMPLATE.md"

IMAGE_REPO = "ghcr.io/chains-project/breaking-updates"
PLATFORM = "linux/amd64"
DOCKER_INFO_TIMEOUT = 30
# Policy decision: both runs are sealed. Cases whose own tests need the network
# are therefore UNUSABLE OFFLINE and belong in notes/skipped-cases.md.
NETWORK_POLICY = "none"

EXIT_CODES = {
    "REPRODUCED_COMPILE_FAILURE": 0,
    "PRE_FAILED": 2,
    "NOT_REPRODUCED": 3,
    "NON_COMPILE_FAILURE": 4,
    "IMAGE_UNAVAILABLE": 5,
    "TIMEOUT": 6,
    "UNCLASSIFIED": 7,
    "ENVIRONMENT": 64,
}

ANSI = re.compile(r"\x1b\[[0-9;?]*[A-Za-z]")
BUILD_RE = re.compile(r"^\[(?:INFO|ERROR)\]\s+BUILD\s+(SUCCESS|FAILURE)\b", re.M)
# [ERROR] /path/Foo.java:[12,34] cannot find symbol
JAVAC_ERR = re.compile(r"^\[ERROR\]\s+(?P<loc>\S+\.java:\[\d+(?:,\d+)?\])\s*(?P<msg>.*)$")
# /path/Foo.java:[12,34]  ->  file, line, column
LOC_RE = re.compile(r"^(?P<file>.+?\.java):\[(?P<line>\d+)(?:,(?P<col>\d+))?\]$")


def error_key(loc: str, msg: str) -> tuple[str, int, int, str]:
    """Identity of one diagnostic: (file, line, column, message)."""
    m = LOC_RE.match(loc)
    if not m:
        return (loc.replace("\\", "/"), 0, 0, msg)
    return (m.group("file").replace("\\", "/"), int(m.group("line")),
            int(m.group("col") or 0), msg)

# Ordered: first match wins. These describe *why* a non-compile failure happened.
FAILURE_REASONS: list[tuple[str, re.Pattern[str]]] = [
    ("dependency_resolution_or_network", re.compile(
        r"Could not resolve dependencies|Could not transfer artifact|Could not find artifact|"
        r"Non-resolvable|UnknownHostException|Connection refused|Network is unreachable|"
        r"Temporary failure in name resolution|REMOTE content not available", re.I)),
    ("enforcer", re.compile(r"maven-enforcer-plugin|enforcer.*violation", re.I)),
    ("werror", re.compile(r"failOnWarning|Werror|warnings? found and failOnWarning", re.I)),
    ("dependency_lock", re.compile(r"dependency-lock-maven-plugin|Could not acquire the lock", re.I)),
    ("plugin_failure", re.compile(r"Failed to execute goal", re.I)),
]


def eprint(*a: Any) -> None:
    print(*a, file=sys.stderr)


def _usage_error(msg: str) -> NoReturn:
    """Usage problems exit 64, never argparse's default 2."""
    eprint(f"usage error: {msg}")
    raise SystemExit(EXIT_CODES["ENVIRONMENT"])


def run(cmd: list[str], timeout: float | None = None) -> subprocess.CompletedProcess[str]:
    return subprocess.run(cmd, capture_output=True, text=True,
                          encoding="utf-8", errors="replace", timeout=timeout)


# --------------------------------------------------------------------------- cases

def resolve_case(arg: str) -> Path:
    p = Path(arg)
    if p.is_file():
        return p
    cand = BENCHMARK_DIR / f"{arg}.json"
    if cand.is_file():
        return cand
    matches = list(BENCHMARK_DIR.glob(f"{arg}*.json"))
    if not matches:
        _usage_error(f"no case matches {arg!r} under {BENCHMARK_DIR}")
    if len(matches) > 1:
        _usage_error(f"{arg!r} is ambiguous: {[m.stem[:12] for m in matches[:5]]}")
    return matches[0]


def load_case(path: Path) -> dict[str, Any]:
    with open(path, encoding="utf-8") as fh:
        raw = json.load(fh)
    ud = raw.get("updatedDependency") or {}
    return {
        "sha": raw.get("breakingCommit") or path.stem,
        "path": str(path),
        "project": raw.get("project"),
        "org": raw.get("projectOrganisation"),
        "url": raw.get("url"),
        "library": f'{ud.get("dependencyGroupID")}:{ud.get("dependencyArtifactID")}',
        "group": ud.get("dependencyGroupID"),
        "artifact": ud.get("dependencyArtifactID"),
        "old_version": ud.get("previousVersion"),
        "new_version": ud.get("newVersion"),
        "update_type": ud.get("versionUpdateType"),
        "java": raw.get("javaVersionUsedForReproduction"),
        "expected_category": raw.get("failureCategory"),
        "pre_command": raw.get("preCommitReproductionCommand"),
        "breaking_command": raw.get("breakingUpdateReproductionCommand"),
    }


# --------------------------------------------------------------------------- docker

def docker_check() -> str | None:
    """Return an error string if Docker is unusable, else None."""
    try:
        p = run(["docker", "info", "--format", "{{.OSType}}|{{.ServerVersion}}"],
                timeout=DOCKER_INFO_TIMEOUT)
    except FileNotFoundError:
        return "docker executable not found on PATH"
    except subprocess.TimeoutExpired:
        return "`docker info` timed out; is Docker Desktop healthy?"
    if p.returncode != 0:
        return f"Docker daemon not reachable:\n{p.stderr.strip()}"
    ostype, _, version = p.stdout.strip().partition("|")
    if ostype != "linux":
        return (f"Docker is running '{ostype}' containers; these images are Linux. "
                "Switch Docker Desktop to Linux containers.")
    print(f"docker {version} (linux) ok")
    return None


def image_present(image: str) -> bool:
    return run(["docker", "image", "inspect", image]).returncode == 0


def image_effective_cmd(image: str) -> dict[str, Any]:
    p = run(["docker", "image", "inspect", "--format",
             "{{json .Config.Entrypoint}}|{{json .Config.Cmd}}|{{.Config.WorkingDir}}", image])
    if p.returncode != 0:
        return {"error": p.stderr.strip()}
    entry, _, rest = p.stdout.strip().partition("|")
    cmd, _, workdir = rest.partition("|")
    try:
        return {"entrypoint": json.loads(entry), "cmd": json.loads(cmd), "workdir": workdir}
    except json.JSONDecodeError:
        return {"raw": p.stdout.strip()}


def free_gb(path: Path) -> float:
    return shutil.disk_usage(path).free / 1e9


def ensure_image(image: str, allow_pull: bool, pull_timeout: float) -> tuple[bool, str | None]:
    if image_present(image):
        return True, None
    if not allow_pull:
        return False, f"image not present locally: {image}\n  fix: docker pull {image}"
    if free_gb(ROOT) < 3:
        return False, f"only {free_gb(ROOT):.1f} GB free; refusing to pull {image}"
    print(f"  pulling {image}  (free disk {free_gb(ROOT):.1f} GB)")
    try:
        p = subprocess.run(["docker", "pull", "--platform", PLATFORM, image],
                           timeout=pull_timeout)
    except subprocess.TimeoutExpired:
        return False, f"pull timed out after {pull_timeout:.0f}s: {image}"
    if p.returncode != 0:
        return False, f"pull failed (exit {p.returncode}): {image}"
    return True, None


def run_container(image: str, kind: str, sha: str, timeout: float) -> dict[str, Any]:
    LOG_DIR.mkdir(parents=True, exist_ok=True)
    log_path = LOG_DIR / f"{sha}-{kind}.log"
    err_path = LOG_DIR / f"{sha}-{kind}.stderr.log"
    name = f"bumpproof-{sha[:12]}-{kind}-{secrets.token_hex(3)}"
    cmd = ["docker", "run", "--rm", "--name", name,
           "--network", NETWORK_POLICY, "--platform", PLATFORM, image]

    started = time.monotonic()
    timed_out = False
    with open(log_path, "w", encoding="utf-8", errors="replace") as out, \
         open(err_path, "w", encoding="utf-8", errors="replace") as err:
        proc = subprocess.Popen(cmd, stdout=out, stderr=err)
        try:
            proc.wait(timeout=timeout)
        except subprocess.TimeoutExpired:
            timed_out = True
            # Kill the CONTAINER, not just the CLI processes: the client may
            # already be gone while the container keeps running.
            subprocess.run(["docker", "kill", name],
                           capture_output=True, text=True, timeout=60)
            try:
                proc.wait(timeout=60)
            except subprocess.TimeoutExpired:
                proc.kill()
    elapsed = time.monotonic() - started

    return {
        "ran": True,
        "kind": kind,
        "container": name,
        "image": image,
        "command": cmd,
        "network": NETWORK_POLICY,
        "exit_code": proc.returncode,
        "timed_out": timed_out,
        "duration_s": round(elapsed, 1),
        "log": str(log_path.relative_to(ROOT)),
        "stderr_log": str(err_path.relative_to(ROOT)),
    }


# --------------------------------------------------------------------------- parsing

def parse_maven(text: str) -> dict[str, Any]:
    """Turn one Maven log into a verdict. Deliberately independent of exit code."""
    text = ANSI.sub("", text)
    lines = text.splitlines()

    builds = [m.group(1) for m in BUILD_RE.finditer(text)]
    build = builds[-1] if builds else "UNKNOWN"  # last one wins in multi-module builds

    errors: list[tuple[int, str]] = []
    keys: list[tuple[str, int, int, str]] = []
    for i, line in enumerate(lines):
        m = JAVAC_ERR.match(line)
        if m:
            errors.append((i, line.rstrip()))
            keys.append(error_key(m.group("loc"), m.group("msg").strip()))

    # maven-compiler-plugin prints the diagnostics, then Maven's
    # "Failed to execute goal ... Compilation failure" summary prints them all
    # again. Report both numbers so a 2x inflation is visible, never silent.
    unique_keys = list(dict.fromkeys(keys))

    first_block = ""
    raw_window = None
    if errors:
        i0 = errors[0][0]
        # Keep the untouched neighbourhood of the first error so the extraction
        # can always be audited against the log it came from.
        raw_window = "\n".join(line.rstrip() for line in lines[max(0, i0 - 8): i0 + 12])
        block = [lines[i0].rstrip()]
        j = i0 + 1
        while j < len(lines) and len(block) < 7:
            nxt = lines[j].rstrip()
            if JAVAC_ERR.match(nxt) or BUILD_RE.match(nxt):
                break
            if nxt.startswith(("[INFO]", "[WARNING]")):
                break
            if not nxt.strip():
                break
            block.append(nxt)
            j += 1
        first_block = "\n".join(block)

    # A test that fails with UnknownHostException is still a TEST failure; the
    # network string is the cause, not the phase. If we let the flat pattern
    # list decide, a stack trace shadows the real reason.
    surefire_failed = bool(re.search(
        r"<<< (?:FAILURE|ERROR)!|There are test failures|Tests run:.*Failures: [1-9]",
        text))
    sandbox_network = bool(re.search(
        r"UnknownHostException|Connection refused|Network is unreachable|"
        r"Temporary failure in name resolution", text))

    reason = None
    if not errors:
        if surefire_failed:
            reason = "test_failure"
        else:
            for label, pattern in FAILURE_REASONS:
                if pattern.search(text):
                    reason = label
                    break

    return {
        "build": build,
        "compiler_error_count": len(errors),                    # raw, as printed
        "compiler_error_count_unique": len(unique_keys),         # by (file,line,col,msg)
        "compiler_error_duplicates": len(errors) - len(unique_keys),
        "first_compiler_error": errors[0][1] if errors else None,
        "first_error_block": first_block or None,
        "raw_window": raw_window,
        "reason": reason,
        "sandbox_network": sandbox_network,
    }


def classify(pre: dict[str, Any], breaking: dict[str, Any],
             expected: str | None) -> tuple[str, str | None, bool]:
    """Return (classification, reason, contradicts_benchmark)."""
    if pre.get("timed_out") or breaking.get("timed_out"):
        return "TIMEOUT", "timeout", False
    if breaking.get("exit_code") == 125 and breaking.get("build") == "UNKNOWN":
        return "IMAGE_UNAVAILABLE", "container_start_failed", False
    if breaking.get("exit_code") in (137, 139) and breaking.get("build") == "UNKNOWN":
        return "NON_COMPILE_FAILURE", "oom_or_crash", False

    if pre.get("build") != "SUCCESS":
        return "PRE_FAILED", pre.get("reason") or "pre_build_not_success", False

    if breaking.get("build") == "SUCCESS":
        return "NOT_REPRODUCED", None, expected not in (None, "")

    if breaking.get("build") == "FAILURE":
        if breaking.get("compiler_error_count", 0) > 0:
            return "REPRODUCED_COMPILE_FAILURE", None, False
        return ("NON_COMPILE_FAILURE",
                breaking.get("reason") or "build_failed_without_compiler_error", False)

    return "UNCLASSIFIED", breaking.get("reason") or "no_build_marker", False


def read_log(path: Path) -> str:
    try:
        return path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return ""


# --------------------------------------------------------------------------- notes

def render_note(case: dict[str, Any], report: dict[str, Any]) -> str:
    template = NOTE_TEMPLATE.read_text(encoding="utf-8")
    b = report["breaking"]
    values = {
        "sha": case["sha"],
        "project": case["project"] or "",
        "url": case["url"] or "",
        "library": case["library"],
        "old_version": case["old_version"] or "",
        "new_version": case["new_version"] or "",
        "update_type": case["update_type"] or "",
        "expected_category": case["expected_category"] or "",
        "java": str(case["java"] or ""),
        "observed": report["classification"],
        "log_path": b.get("log", ""),
        "first_error_block": b.get("first_error_block")
                            or "(none — this case did not fail at compilation)",
    }
    for key, val in values.items():
        template = template.replace("{{" + key + "}}", str(val))
    return template


# --------------------------------------------------------------------------- commands

def cmd_list(args: argparse.Namespace) -> int:
    seen: set[tuple[str, str]] = set()
    rows = []
    for path in sorted(BENCHMARK_DIR.glob("*.json")):
        case = load_case(path)
        if args.category and case["expected_category"] != args.category:
            continue
        if args.dedupe:
            key = (case["project"] or "", case["artifact"] or "")
            if key in seen:
                continue
            seen.add(key)
        rows.append((path.stat().st_size, case))
    rows.sort(key=lambda r: r[0])
    rows = rows[: args.limit]
    if not rows:
        eprint("no cases matched")
        return 64
    print(f"{'sha':14s} {'size':>8s}  {'project':32s} {'library':44s} version")
    for size, c in rows:
        ver = f'{c["old_version"]} -> {c["new_version"]}'
        print(f'{c["sha"][:12]:14s} {size:7d}B  {(c["project"] or "")[:32]:32s} '
              f'{c["library"][:44]:44s} {ver}')
    print(f"\n{len(rows)} shown"
          + (f" ({args.category})" if args.category else "")
          + ("  [deduped by project+artifact]" if args.dedupe else ""))
    return 0


def cmd_run(args: argparse.Namespace) -> int:
    case = load_case(resolve_case(args.case))
    sha = case["sha"]
    print(f"case    {sha[:12]}  {case['project']}  {case['library']} "
          f"{case['old_version']} -> {case['new_version']}")
    print(f"json    failureCategory={case['expected_category']}  java={case['java']}")
    print(f"json    pre command: {case['pre_command']}")

    err = docker_check()
    if err:
        eprint("\nENVIRONMENT\n" + err)
        return EXIT_CODES["ENVIRONMENT"]

    report: dict[str, Any] = {
        "schema_version": 1,
        "case": case,
        "network_policy": {"pre": NETWORK_POLICY, "breaking": NETWORK_POLICY},
        "images": {},
        "runs": {},
    }

    for kind in ("pre", "breaking"):
        image = f"{IMAGE_REPO}:{sha}-{kind}"
        ok, why = ensure_image(image, allow_pull=not args.no_pull,
                               pull_timeout=args.pull_timeout)
        report["images"][kind] = {"image": image, "present": ok}
        if not ok:
            eprint(f"\nIMAGE_UNAVAILABLE\n{why}")
            report["classification"] = "IMAGE_UNAVAILABLE"
            report["reason"] = why
            _write_report(sha, report)
            return EXIT_CODES["IMAGE_UNAVAILABLE"]
        report["images"][kind]["effective_cmd"] = image_effective_cmd(image)

    pre = run_container(f"{IMAGE_REPO}:{sha}-pre", "pre", sha, args.timeout)
    pre.update(parse_maven(read_log(ROOT / pre["log"])))
    report["runs"]["pre"] = pre
    print(f"pre     {pre['build']:8s} exit={pre['exit_code']} {pre['duration_s']}s")

    if pre.get("timed_out"):
        report["classification"] = "TIMEOUT"
        report["reason"] = "timeout"
        report["contradicts_benchmark"] = False
        report["breaking"] = {"ran": False}
        _write_report(sha, report)
        eprint(f"\nTIMEOUT: the -pre image exceeded {args.timeout:.0f}s. "
               f"Partial log kept at {pre['log']}.")
        return EXIT_CODES["TIMEOUT"]

    if pre["build"] != "SUCCESS":
        # Do not blame the upgrade for a broken baseline.
        report["classification"] = "PRE_FAILED"
        report["reason"] = pre["reason"] or "pre_build_not_success"
        report["breaking"] = {"ran": False}
        _write_report(sha, report)
        eprint(f"\nPRE_FAILED: the -pre image did not build cleanly "
               f"(build={pre['build']}, reason={report['reason']}).")
        if pre.get("sandbox_network"):
            eprint("  cause: the project's own tests reached for the network "
                   "(e.g. a real host) and --network none blocked it.")
            eprint("  => this case is not offline-reproducible. That is a sandbox "
                   "limitation, NOT evidence about the upgrade.")
        eprint(f"  log: {pre['log']}\n  This case is unusable as-is; do not record it as a break.")
        return EXIT_CODES["PRE_FAILED"]

    breaking = run_container(f"{IMAGE_REPO}:{sha}-breaking", "breaking", sha, args.timeout)
    breaking.update(parse_maven(read_log(ROOT / breaking["log"])))
    report["runs"]["breaking"] = breaking
    print(f"break   {breaking['build']:8s} exit={breaking['exit_code']} {breaking['duration_s']}s")

    classification, reason, contradicts = classify(pre, breaking, case["expected_category"])
    report["classification"] = classification
    report["reason"] = reason
    report["contradicts_benchmark"] = contradicts
    report["breaking"] = breaking
    _write_report(sha, report)

    print("\n" + "-" * 62)
    print(f"verdict   {classification}" + (f"  ({reason})" if reason else ""))
    raw = breaking["compiler_error_count"]
    uniq = breaking["compiler_error_count_unique"]
    note = f" ({raw - uniq} repeated by Maven's summary)" if raw != uniq else ""
    print(f"errors    {raw} raw / {uniq} unique{note}")
    if breaking.get("raw_window"):
        print("\n--- raw log window (untouched, for audit) ---")
        print(breaking["raw_window"])
        print("\n--- what the parser extracted ---")
        print(f"compiler_error_count : {raw} raw / {uniq} unique "
              f"({breaking['compiler_error_duplicates']} duplicates)")
        print(f"first_compiler_error : {breaking['first_compiler_error']}")
        print("first_error_block    :")
        for ln in (breaking["first_error_block"] or "").splitlines():
            print("  " + ln)
    print(f"\nlogs      {breaking['log']}")
    print(f"report    reports/{sha}.json")

    if classification == "NOT_REPRODUCED":
        eprint("\nNOT_REPRODUCED: the -breaking image built successfully. "
               "This is not a compile break.")
    elif classification == "NON_COMPILE_FAILURE":
        eprint(f"\nNON_COMPILE_FAILURE ({reason}): the breaking build failed but NOT at "
               "compilation. Do not record this as a compile break.")
    elif classification == "TIMEOUT":
        eprint(f"\nTIMEOUT after {args.timeout:.0f}s. Partial log kept at {breaking['log']}.")
    if contradicts:
        eprint("\nWARNING: benchmark says the breaking build should fail, but it passed.")

    if not args.no_note:
        NOTE_DIR.mkdir(parents=True, exist_ok=True)
        note = NOTE_DIR / f"{sha}.md"
        if note.exists():
            print(f"note      {note.relative_to(ROOT)} (exists, left untouched)")
        else:
            note.write_text(render_note(case, report), encoding="utf-8")
            print(f"note      {note.relative_to(ROOT)} (created)")

    return EXIT_CODES[classification]


def _write_report(sha: str, report: dict[str, Any]) -> None:
    REPORT_DIR.mkdir(parents=True, exist_ok=True)
    (REPORT_DIR / f"{sha}.json").write_text(
        json.dumps(report, indent=2) + "\n", encoding="utf-8")


class CaseParser(argparse.ArgumentParser):
    """Usage errors are environment/usage problems: exit 64, not argparse's 2."""

    def error(self, message: str) -> NoReturn:
        self.print_usage(sys.stderr)
        self.exit(EXIT_CODES["ENVIRONMENT"], f"{self.prog}: error: {message}\n")


def build_parser() -> argparse.ArgumentParser:
    p = CaseParser(description="Reproduce one BUMP case in Docker.")
    sub = p.add_subparsers(dest="command", required=True)

    pl = sub.add_parser("list", help="list benchmark cases")
    pl.add_argument("--category", default="COMPILATION_FAILURE")
    pl.add_argument("--dedupe", action="store_true",
                    help="one case per (project, artifact)")
    pl.add_argument("--limit", type=int, default=10)
    pl.set_defaults(func=cmd_list)

    pr = sub.add_parser("run", help="run one case")
    pr.add_argument("case", help="breakingCommit sha, short prefix, or path to .json")
    pr.add_argument("--timeout", type=float, default=1800.0,
                    help="per-container wall clock in seconds (default 1800)")
    pr.add_argument("--pull-timeout", type=float, default=1800.0)
    pr.add_argument("--no-pull", action="store_true",
                    help="fail instead of pulling a missing image")
    pr.add_argument("--no-note", action="store_true")
    pr.set_defaults(func=cmd_run)
    return p


def main(argv: list[str] | None = None) -> int:
    # Compiler errors and paths are not guaranteed to be ASCII, and the
    # Windows console defaults to cp1252. Never crash while printing evidence.
    for stream in (sys.stdout, sys.stderr):
        try:
            stream.reconfigure(encoding="utf-8", errors="replace")
        except (AttributeError, ValueError):
            pass
    args = build_parser().parse_args(argv)
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())

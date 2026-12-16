#!/usr/bin/env python3
"""Release hygiene checks for BumpProof.

Checks:
  docs-numbers            README v2 numbers match the committed reports.
  freeze-hashes           frozen analyzer/src tree hashes match the recorded tags.
  tracked-secrets         no secret-looking content or credential files are tracked.
  windows-paths           no local Windows user paths in release-controlled files.
  review-key-export-files no review-key or blinded export artifacts are tracked.
  files-over-5mb          no tracked file is larger than 5 MB.

Each check prints one PASS/FAIL line. The exit code is 0 only when all checks
pass. Committed analysis reports under ``reports/`` are frozen machine-generated
evidence and may contain historical extraction paths; they are excluded from
the windows-paths check but still scanned for secrets and size.
"""

from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

V1_TAG = "frozen-analyzer-5609f82"
V1_TREE = "f9ec4b2d29cd8477baef689ad412ee67ff082bd5"
V2_TAG = "v2-merged"
V2_TREE = "8610ef99e7f755c0e709846592d46f2e69217650"
V3_TAG = "v3-merged"
V3_TREE = "cbeca2dbffa6ba6d81d3867a14bd34c4ae4b7a11"

MAX_BYTES = 5 * 1024 * 1024

SECRET_PATTERNS = (
    ("private-key", re.compile(rb"-----BEGIN (?:RSA |EC |DSA |OPENSSH )?PRIVATE KEY-----")),
    ("aws-access-key", re.compile(rb"AKIA[0-9A-Z]{16}")),
    ("github-token", re.compile(rb"gh[pousr]_[A-Za-z0-9]{30,}")),
    ("slack-token", re.compile(rb"xox[baprs]-[A-Za-z0-9-]{10,}")),
    ("google-api-key", re.compile(rb"AIza[0-9A-Za-z\-_]{35}")),
    ("openai-key", re.compile(rb"sk-[A-Za-z0-9]{20,}")),
    (
        "credential-assignment",
        re.compile(
            rb"(?i)(?:api[_-]?key|secret|token|password|passwd|credential)"
            rb"\s*[:=]\s*[\"'][A-Za-z0-9_\-./+]{16,}[\"']"
        ),
    ),
)

SUSPICIOUS_TRACKED_NAME = re.compile(
    r"(?i)(^|/)(?:\.env(?:\..*)?|id_rsa|id_ed25519|[^/]*credentials?\.json|"
    r"[^/]*\.(?:pem|p12|jks))$"
)
WINDOWS_USER_PATH = re.compile(rb"C:(?:\\+|/)Users", re.IGNORECASE)
REVIEW_ARTIFACT_NAME = re.compile(
    r"(?i)(^|/)(?:review-key\.json|blinded-review-sheet\.csv)$"
)


def git(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["git", "-C", str(ROOT), *args],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
    )


def tracked_files() -> list[str]:
    completed = git("ls-files", "-z")
    if completed.returncode != 0:
        raise RuntimeError("git ls-files failed: " + completed.stderr.strip())
    return [name for name in completed.stdout.split("\0") if name]


def check_docs_numbers() -> tuple[bool, str]:
    completed = subprocess.run(
        [sys.executable, str(ROOT / "scripts" / "verify_docs_numbers.py")],
        cwd=str(ROOT),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
    )
    if completed.returncode == 0:
        return True, "README v2 numbers match the committed reports"
    detail = (completed.stderr or completed.stdout).strip().replace("\n", "; ")
    return False, detail or "verify_docs_numbers.py failed"


def check_freeze_hashes() -> tuple[bool, str]:
    problems: list[str] = []
    seen: list[str] = []
    # Every recorded freeze stays checkable; HEAD may sit on any of them.
    recorded = ((V1_TAG, V1_TREE), (V2_TAG, V2_TREE), (V3_TAG, V3_TREE))
    for tag, expected in recorded:
        exists = git("rev-parse", "--verify", "--quiet", f"refs/tags/{tag}")
        if exists.returncode != 0:
            problems.append(f"missing tag {tag}")
            continue
        value = git("rev-parse", f"{tag}:analyzer/src")
        got = value.stdout.strip()
        if value.returncode != 0 or got != expected:
            problems.append(f"{tag}:analyzer/src={got or '(missing)'} expected {expected}")
        else:
            seen.append(f"{tag}={got}")
    head = git("rev-parse", "HEAD:analyzer/src").stdout.strip()
    accepted = [tree for _, tree in recorded]
    if head not in accepted:
        problems.append(
            f"HEAD:analyzer/src={head or '(missing)'} expected one of "
            + ", ".join(f"{tree} ({tag})" for tag, tree in recorded)
        )
    else:
        seen.append(f"HEAD={head}")
    if problems:
        return False, "; ".join(problems)
    return True, ", ".join(seen)


def check_tracked_secrets(files: list[str]) -> tuple[bool, str]:
    if not files:
        return False, "no tracked files found"
    findings: list[str] = []
    for rel in files:
        if SUSPICIOUS_TRACKED_NAME.search(rel):
            findings.append(f"{rel} (suspicious filename)")
        path = ROOT / rel
        try:
            data = path.read_bytes()
        except OSError as exc:
            findings.append(f"{rel} (unreadable: {exc})")
            continue
        for label, pattern in SECRET_PATTERNS:
            if pattern.search(data):
                findings.append(f"{rel} ({label})")
    if findings:
        return False, "; ".join(findings)
    return True, f"no secret-looking content in {len(files)} tracked files"


def check_windows_paths(files: list[str]) -> tuple[bool, str]:
    release_hits: list[str] = []
    evidence_files = 0
    evidence_hits = 0
    for rel in files:
        try:
            data = (ROOT / rel).read_bytes()
        except OSError:
            continue
        count = len(WINDOWS_USER_PATH.findall(data))
        if not count:
            continue
        if rel.startswith("reports/"):
            evidence_files += 1
            evidence_hits += count
        else:
            release_hits.append(rel)
    if release_hits:
        return False, "Windows user-profile path in release files: " + ", ".join(release_hits)
    note = (
        f"no Windows user-profile paths outside reports/ "
        f"({evidence_files} committed report files with {evidence_hits} historical extraction paths excluded)"
    )
    return True, note


def check_review_artifacts(files: list[str]) -> tuple[bool, str]:
    hits: list[str] = []
    for rel in files:
        lower = rel.lower().replace("\\", "/")
        if (
            "/review-export/" in f"/{lower}"
            or lower.startswith("reports/review-export/")
            or REVIEW_ARTIFACT_NAME.search(rel)
        ):
            hits.append(rel)
    if hits:
        return False, "review-key/export artifact tracked: " + ", ".join(hits)
    return True, "no review-key or blinded review export files tracked"


def check_large_files(files: list[str]) -> tuple[bool, str]:
    oversized: list[str] = []
    for rel in files:
        path = ROOT / rel
        try:
            size = path.stat().st_size
        except OSError:
            continue
        if size > MAX_BYTES:
            oversized.append(f"{rel} ({size} bytes)")
    if oversized:
        return False, "tracked files over 5 MB: " + ", ".join(oversized)
    return True, f"no tracked files over 5 MB ({len(files)} files checked)"


def main() -> int:
    try:
        files = tracked_files()
    except RuntimeError as exc:
        print(f"FAIL tracked-files: {exc}")
        return 1

    checks = [
        ("docs-numbers", check_docs_numbers()),
        ("freeze-hashes", check_freeze_hashes()),
        ("tracked-secrets", check_tracked_secrets(files)),
        ("windows-paths", check_windows_paths(files)),
        ("review-key-export-files", check_review_artifacts(files)),
        ("files-over-5mb", check_large_files(files)),
    ]

    failed = 0
    for name, (ok, detail) in checks:
        status = "PASS" if ok else "FAIL"
        print(f"{status} {name}: {detail}")
        if not ok:
            failed += 1
    if failed:
        print(f"FAIL {failed} of {len(checks)} checks failed")
        return 1
    print(f"PASS all {len(checks)} checks")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

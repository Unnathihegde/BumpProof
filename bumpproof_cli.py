#!/usr/bin/env python3
"""Standalone BumpProof command-line wrapper.

Runs the frozen analyzer on arbitrary jars and source without the BUMP
benchmark image layout::

    python bumpproof_cli.py \
        --old old.jar --new new.jar --src path/to/project \
        --target-java 11 --out report.json

The wrapper writes a manifest compatible with the analyzer jar and invokes
``java -jar analyzer-jar-with-dependencies.jar --manifest ... --out ...``.
It does not modify any existing BumpProof script or the analyzer.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent


class CliError(Exception):
    """A user-facing error; printed without a Python traceback."""


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def jar_packages(path: Path) -> list[str]:
    """Package names of every class entry in a jar (matches scripts/analyze.py)."""
    packages: set[str] = set()
    try:
        with zipfile.ZipFile(path) as jar:
            for info in jar.infolist():
                name = info.filename
                if not name.endswith(".class") or name.startswith("META-INF/"):
                    continue
                if "/" not in name:
                    continue
                packages.add(name.rsplit("/", 1)[0].replace("/", "."))
    except (OSError, zipfile.BadZipFile) as exc:
        raise CliError(f"cannot read jar {path}: {exc}") from exc
    return sorted(packages)


def class_major(path: Path) -> int:
    """Class-file major of the first class entry in a jar (0 if none)."""
    try:
        with zipfile.ZipFile(path) as jar:
            for info in jar.infolist():
                if not info.filename.endswith(".class"):
                    continue
                with jar.open(info) as handle:
                    head = handle.read(8)
                if len(head) >= 8 and head[:4] == b"\xca\xfe\xba\xbe":
                    return int.from_bytes(head[6:8], "big")
    except (OSError, zipfile.BadZipFile) as exc:
        raise CliError(f"cannot read jar {path}: {exc}") from exc
    return 0


def source_roots(root: Path, kind: str) -> list[Path]:
    """All <module>/src/<kind>/java dirs under root, skipping generated trees."""
    found: list[Path] = []
    for path in root.glob(f"**/src/{kind}/java"):
        if not path.is_dir():
            continue
        rel = path.relative_to(root)
        if any(part in ("target", ".git") for part in rel.parts):
            continue
        found.append(path)
    return sorted(found)


def parse_target_java(raw: str) -> int:
    text = raw.strip()
    match = re.fullmatch(r"(?:1\.)?(\d+)", text)
    if not match:
        raise CliError(f"invalid --target-java value: {raw!r} (expected e.g. 8, 11, 17)")
    feature = int(match.group(1))
    if not 1 <= feature <= 99:
        raise CliError(f"invalid --target-java value: {raw!r} (expected 1..99)")
    return feature


def find_analyzer_jar(explicit: Path | None) -> Path:
    if explicit is not None:
        candidates = [explicit]
    else:
        env = os.environ.get("BUMPPROOF_ANALYZER_JAR")
        candidates = []
        if env:
            candidates.append(Path(env))
        candidates.extend(
            [
                REPO_ROOT / "analyzer" / "target" / "analyzer-jar-with-dependencies.jar",
                REPO_ROOT / "analyzer-jar-with-dependencies.jar",
            ]
        )
    for candidate in candidates:
        if candidate.is_file():
            return candidate.resolve()
    looked = ", ".join(str(c) for c in candidates)
    raise CliError(
        "analyzer jar not found (looked in: "
        + looked
        + "). Build it with 'mvn -f analyzer/pom.xml package' or pass "
        "--analyzer-jar."
    )


def build_manifest(
    old_jar: Path,
    new_jar: Path,
    src_dir: Path,
    target_feature: int,
    staged_old: Path,
    staged_new: Path,
    breaking_log: Path,
) -> dict:
    packages = sorted(set(jar_packages(old_jar)) | set(jar_packages(new_jar)))
    if not packages:
        raise CliError(
            f"no package names found in {old_jar.name} or {new_jar.name}; "
            "cannot determine the library scope"
        )
    old_major = class_major(old_jar)
    new_major = class_major(new_jar)
    if old_major < 45 or new_major < 45:
        raise CliError("old/new input is not a jar with valid class files")

    main_dirs = source_roots(src_dir, "main")
    test_dirs = source_roots(src_dir, "test")
    if not main_dirs and not test_dirs:
        if not any(src_dir.rglob("*.java")):
            raise CliError(f"no Java source files found under {src_dir}")
        main_dirs = [src_dir]
    main_files = sum(len(list(d.rglob("*.java"))) for d in main_dirs)
    test_files = sum(len(list(d.rglob("*.java"))) for d in test_dirs)
    if main_files + test_files == 0:
        raise CliError(f"no Java source files found under {src_dir}")

    old_sha = sha256_file(old_jar)
    new_sha = sha256_file(new_jar)
    synthetic_sha = hashlib.sha256(f"{old_sha}:{new_sha}".encode("utf-8")).hexdigest()[:40]
    pre_pom = src_dir / "pom.xml"
    pre_pom_sha = sha256_file(pre_pom) if pre_pom.is_file() else None

    return {
        "schemaVersion": 1,
        "case": {
            "sha": synthetic_sha,
            "project": src_dir.name or "standalone",
            "library": "local:library",
            "oldVersion": old_jar.stem or "old",
            "newVersion": new_jar.stem or "new",
            "javaVersion": str(target_feature),
            "expectedCategory": None,
        },
        "projectRootContainer": str(src_dir.resolve()),
        "libraryPackages": packages,
        "source": {
            "root": str(src_dir.resolve()),
            "mainDir": str(main_dirs[0].resolve()) if main_dirs else "",
            "testDir": str(test_dirs[0].resolve()) if test_dirs else "",
            "mainDirs": [str(d.resolve()) for d in main_dirs],
            "testDirs": [str(d.resolve()) for d in test_dirs],
            "mainFiles": main_files,
            "testFiles": test_files,
            "pruned": [],
            "prePomSha256": pre_pom_sha,
            "breakingPomSha256": None,
            "pomChanged": False,
        },
        "jars": {
            "old": {
                "path": str(staged_old.resolve()),
                "sha256": old_sha,
                "version": old_jar.stem or "old",
                "bytes": old_jar.stat().st_size,
                "classMajor": old_major,
            },
            "new": {
                "path": str(staged_new.resolve()),
                "sha256": new_sha,
                "version": new_jar.stem or "new",
                "bytes": new_jar.stat().st_size,
                "classMajor": new_major,
            },
        },
        "classpath": {
            "method": "standalone",
            "log": None,
            "libraryJar": str(staged_old.resolve()),
            "exitCode": 0,
            "jars": [str(staged_old.resolve())],
            "containerJars": [],
            "missing": [],
        },
        "images": {
            "pre": {"ref": "local:old", "digest": None, "id": None, "container": None},
            "breaking": {"ref": "local:new", "digest": None, "id": None, "container": None},
        },
        "breakingLog": str(breaking_log.resolve()),
    }


def run_cli(args: argparse.Namespace) -> int:
    old_jar = args.old.resolve()
    new_jar = args.new.resolve()
    src_dir = args.src.resolve()
    out_path = args.out.resolve()

    if not old_jar.is_file():
        raise CliError(f"old jar not found: {old_jar}")
    if not new_jar.is_file():
        raise CliError(f"new jar not found: {new_jar}")
    if not src_dir.is_dir():
        raise CliError(f"source directory not found: {src_dir}")

    target_feature = parse_target_java(args.target_java)
    analyzer_jar = find_analyzer_jar(args.analyzer_jar)
    java = shutil.which("java")
    if not java:
        raise CliError("java executable not found on PATH")

    try:
        out_path.parent.mkdir(parents=True, exist_ok=True)
    except OSError as exc:
        raise CliError(f"cannot create output directory {out_path.parent}: {exc}") from exc

    with tempfile.TemporaryDirectory(prefix="bumpproof-cli-") as tmp:
        work = Path(tmp)
        # Controlled names keep the old library jar out of the japicmp/type-solver
        # classpath (the analyzer filters classpath entries by the "library-" prefix).
        staged_old = work / "library-old.jar"
        staged_new = work / "library-new.jar"
        shutil.copyfile(old_jar, staged_old)
        shutil.copyfile(new_jar, staged_new)
        manifest = build_manifest(
            old_jar,
            new_jar,
            src_dir,
            target_feature,
            staged_old,
            staged_new,
            work / "no-breaking.log",
        )
        manifest_path = work / "extraction.json"
        manifest_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")

        command = [
            java,
            "-jar",
            str(analyzer_jar),
            "--manifest",
            str(manifest_path),
            "--out",
            str(out_path),
        ]
        completed = subprocess.run(
            command,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=1800,
        )
        if completed.returncode != 0:
            detail = (completed.stderr or completed.stdout or "").strip()
            if len(detail) > 4000:
                detail = detail[-4000:]
            print(
                f"error: analyzer failed with exit code {completed.returncode}"
                + (f"\n{detail}" if detail else ""),
                file=sys.stderr,
            )
            return 3
        if not out_path.is_file():
            raise CliError(f"analyzer reported success but did not write {out_path}")
        if completed.stdout.strip():
            print(completed.stdout.rstrip())
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Run the BumpProof static analyzer on standalone old/new jars."
    )
    parser.add_argument("--old", required=True, type=Path, help="old library jar")
    parser.add_argument("--new", required=True, type=Path, help="new library jar")
    parser.add_argument("--src", required=True, type=Path, help="project source directory")
    parser.add_argument(
        "--target-java", required=True, help="project target Java version (e.g. 11)"
    )
    parser.add_argument("--out", required=True, type=Path, help="output report JSON path")
    parser.add_argument(
        "--analyzer-jar",
        type=Path,
        default=None,
        help="path to analyzer-jar-with-dependencies.jar (optional)",
    )
    args = parser.parse_args(argv)
    try:
        return run_cli(args)
    except CliError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2
    except OSError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2
    except subprocess.TimeoutExpired:
        print("error: analyzer timed out after 1800 seconds", file=sys.stderr)
        return 3


if __name__ == "__main__":
    raise SystemExit(main())

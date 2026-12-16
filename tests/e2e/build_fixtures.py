#!/usr/bin/env python3
"""Build the tiny e2e fixture jars with javac and jar.

Old jar: Foo (with removeMe, Foo(int), nested Foo.Inner) and Newer, major 55.
New jar: Foo without removeMe, Foo(int) or Foo.Inner, and Newer compiled as
major 61 (Java 17) so the class-file-version check has something to flag.
"""

from __future__ import annotations

import argparse
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SAMPLE = Path(__file__).resolve().parent / "sample"
OLD_LIB = SAMPLE / "old-lib" / "src" / "main" / "java" / "example" / "lib"
NEW_LIB = SAMPLE / "new-lib" / "src" / "main" / "java" / "example" / "lib"
DEFAULT_OUT = SAMPLE / "build"


def find_tool(name: str) -> str:
    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        for exe in (name + ".exe", name):
            candidate = Path(java_home) / "bin" / exe
            if candidate.is_file():
                return str(candidate)
    found = shutil.which(name)
    if found:
        return found
    raise RuntimeError(f"{name} not found on PATH or JAVA_HOME")


def run(cmd: list[str]) -> None:
    completed = subprocess.run(cmd, capture_output=True, text=True, errors="replace")
    if completed.returncode != 0:
        detail = (completed.stderr or completed.stdout).strip()
        raise RuntimeError(
            "command failed (" + str(completed.returncode) + "): "
            + " ".join(cmd)
            + "\n"
            + detail
        )


def build_fixtures(out_dir: Path = DEFAULT_OUT) -> tuple[Path, Path]:
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    javac = find_tool("javac")
    jar_tool = find_tool("jar")
    old_jar = out_dir / "old-lib.jar"
    new_jar = out_dir / "new-lib.jar"

    with tempfile.TemporaryDirectory(prefix="bumpproof-fixtures-") as tmp:
        tmp_path = Path(tmp)
        old_classes = tmp_path / "old-classes"
        new_classes = tmp_path / "new-classes"
        old_classes.mkdir()
        new_classes.mkdir()

        # Old jar: everything on Java 11 (class-file major 55).
        run(
            [
                javac,
                "--release",
                "11",
                "-d",
                str(old_classes),
                str(OLD_LIB / "Foo.java"),
                str(OLD_LIB / "Newer.java"),
            ]
        )
        # New jar: Foo on Java 11, Newer on Java 17 (class-file major 61).
        run(
            [
                javac,
                "--release",
                "11",
                "-d",
                str(new_classes),
                str(NEW_LIB / "Foo.java"),
            ]
        )
        run(
            [
                javac,
                "--release",
                "17",
                "-d",
                str(new_classes),
                str(NEW_LIB / "Newer.java"),
            ]
        )
        for complete in (old_jar, new_jar):
            if complete.exists():
                complete.unlink()
        run([jar_tool, "--create", "--file", str(old_jar), "-C", str(old_classes), "."])
        run([jar_tool, "--create", "--file", str(new_jar), "-C", str(new_classes), "."])
    return old_jar, new_jar


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("out_dir", nargs="?", type=Path, default=DEFAULT_OUT)
    args = parser.parse_args(argv)
    try:
        old_jar, new_jar = build_fixtures(args.out_dir)
    except RuntimeError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1
    print(f"built {old_jar} ({old_jar.stat().st_size} bytes)")
    print(f"built {new_jar} ({new_jar.stat().st_size} bytes)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

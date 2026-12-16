#!/usr/bin/env python3
"""End-to-end tests for the standalone BumpProof CLI wrapper.

Builds the tiny fixture jars in a temporary directory, runs the wrapper on the
sample app, and checks the seven expected outcomes plus the report schema.
Set BUMPPROOF_USE_DOCKER=1 to run the same tests against the built Docker image.
"""

from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import jsonschema

ROOT = Path(__file__).resolve().parents[2]
HERE = Path(__file__).resolve().parent
SAMPLE_APP = HERE / "sample" / "app"
SCHEMA_PATH = ROOT / "analyzer" / "schema" / "analysis.schema.json"
SCHEMA = json.loads(SCHEMA_PATH.read_text(encoding="utf-8"))
USE_DOCKER = os.environ.get("BUMPPROOF_USE_DOCKER") == "1"
DOCKER_IMAGE = os.environ.get("BUMPPROOF_DOCKER_IMAGE", "bumpproof")


def find_maven() -> str:
    found = shutil.which("mvn")
    if found:
        return found
    for name in ("mvn.cmd", "mvn"):
        candidate = ROOT / "tools" / "maven" / "bin" / name
        if candidate.is_file():
            return str(candidate)
    raise RuntimeError("mvn not found on PATH")


class CliE2ETest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls._tmp = tempfile.TemporaryDirectory(prefix="bumpproof-e2e-")
        cls.work = Path(cls._tmp.name)
        # In Docker mode the bind-mounted directory must be writable by the
        # image's non-root user (uid 1000). Best effort: no-op on Windows.
        try:
            os.chmod(cls.work, 0o777)
        except OSError:
            pass
        build_dir = cls.work / "build"
        builder = subprocess.run(
            [sys.executable, str(HERE / "build_fixtures.py"), str(build_dir)],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=120,
        )
        if builder.returncode != 0:
            raise RuntimeError(
                "fixture build failed:\n" + builder.stdout + builder.stderr
            )
        cls.old_jar = build_dir / "old-lib.jar"
        cls.new_jar = build_dir / "new-lib.jar"
        cls.app_dir = cls.work / "app"
        shutil.copytree(SAMPLE_APP, cls.app_dir)
        if not USE_DOCKER:
            jar = ROOT / "analyzer" / "target" / "analyzer-jar-with-dependencies.jar"
            if not jar.is_file():
                packaged = subprocess.run(
                    [
                        find_maven(),
                        "-B",
                        "-q",
                        "-DskipTests",
                        "-f",
                        str(ROOT / "analyzer" / "pom.xml"),
                        "package",
                    ],
                    capture_output=True,
                    text=True,
                    encoding="utf-8",
                    errors="replace",
                    timeout=600,
                )
                if packaged.returncode != 0:
                    raise RuntimeError(
                        "analyzer package failed:\n"
                        + packaged.stdout
                        + packaged.stderr
                    )
        cls.default_report = cls._run_cli(cls.old_jar, cls.new_jar, "report.json")

    @classmethod
    def tearDownClass(cls) -> None:
        cls._tmp.cleanup()

    @classmethod
    def _run_cli(cls, old_jar: Path, new_jar: Path, out_name: str) -> dict:
        out_path = cls.work / out_name
        if USE_DOCKER:
            def container_path(path: Path) -> str:
                return "/data/" + path.relative_to(cls.work).as_posix()

            command = [
                "docker",
                "run",
                "--rm",
                "-v",
                f"{cls.work}:/data",
                DOCKER_IMAGE,
                "--old",
                container_path(old_jar),
                "--new",
                container_path(new_jar),
                "--src",
                "/data/app",
                "--target-java",
                "11",
                "--out",
                container_path(out_path),
            ]
        else:
            command = [
                sys.executable,
                str(ROOT / "bumpproof_cli.py"),
                "--old",
                str(old_jar),
                "--new",
                str(new_jar),
                "--src",
                str(cls.app_dir),
                "--target-java",
                "11",
                "--out",
                str(out_path),
            ]
        completed = subprocess.run(
            command,
            cwd=str(ROOT),
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=300,
        )
        if completed.returncode != 0:
            raise AssertionError(
                "wrapper failed with exit "
                + str(completed.returncode)
                + "\nstdout:\n"
                + completed.stdout
                + "\nstderr:\n"
                + completed.stderr
            )
        if not out_path.is_file():
            raise AssertionError(f"report not written: {out_path}")
        report = json.loads(out_path.read_text(encoding="utf-8"))
        jsonschema.validate(report, SCHEMA)
        return report

    def test_01_removed_method_affected(self) -> None:
        uses = [
            u for u in self.default_report["uses"] if "removeMe" in u["symbol"]
        ]
        self.assertEqual(len(uses), 1)
        self.assertEqual(uses[0]["status"], "affected")
        kinds = {c["kind"] for c in self.default_report["apiChanges"]}
        self.assertIn("method_removed", kinds)

    def test_02_unchanged_method_unaffected(self) -> None:
        uses = [
            u for u in self.default_report["uses"] if "keepMe" in u["symbol"]
        ]
        self.assertEqual(len(uses), 1)
        self.assertEqual(uses[0]["status"], "unaffected")

    def test_03_removed_nested_class_affected(self) -> None:
        uses = [
            u
            for u in self.default_report["uses"]
            if "Foo.Inner" in u["symbol"] or "Foo$Inner" in u["symbol"]
        ]
        self.assertTrue(uses, "expected uses of the nested class Foo.Inner")
        self.assertTrue(
            all(u["status"] == "affected" for u in uses),
            [(u["id"], u["status"]) for u in uses],
        )
        kinds = {c["kind"] for c in self.default_report["apiChanges"]}
        self.assertIn("class_removed", kinds)

    def test_04_removed_constructor_affected(self) -> None:
        uses = [
            u
            for u in self.default_report["uses"]
            if u["kind"] == "constructor_call"
            and "Foo#<init>(int)" in u["symbol"]
        ]
        self.assertEqual(len(uses), 1)
        self.assertEqual(uses[0]["status"], "affected")

    def test_05_newer_class_file_version_affected(self) -> None:
        uses = [
            u
            for u in self.default_report["uses"]
            if "Newer#hello" in u["symbol"]
        ]
        self.assertEqual(len(uses), 1)
        use = uses[0]
        self.assertEqual(use["status"], "affected")
        self.assertIsNotNone(use["reason"])
        self.assertIn("class file version", use["reason"])
        self.assertIn("61", use["reason"])
        self.assertEqual(use.get("classFileVersion"), "61")

    def test_06_unresolvable_call_listed_unresolved(self) -> None:
        unresolved = self.default_report["unresolved"]
        matches = [x for x in unresolved if "undefinedHelper" in x["code"]]
        self.assertTrue(matches, "expected undefinedHelper() in unresolved list")
        self.assertEqual(matches[0]["kind"], "method_call")
        self.assertTrue(matches[0]["id"].startswith("X"))
        self.assertGreaterEqual(
            self.default_report["summary"]["unresolvedSymbolsTotal"], 1
        )

    def test_07_identical_jars_zero_affected(self) -> None:
        report = self._run_cli(self.old_jar, self.old_jar, "report-nochange.json")
        self.assertGreater(report["summary"]["usesTotal"], 0)
        self.assertEqual(report["summary"]["affected"], 0)


if __name__ == "__main__":
    unittest.main()

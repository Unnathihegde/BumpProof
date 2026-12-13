"""Parsing/classification tests. No Docker required.

These pin down the two rules that matter:
  * a container exit code of 0 does NOT mean the build passed (shell pipeline);
  * a breaking build that fails without a compiler error is NOT a compile break.
"""

import contextlib
import io
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))

import run_case  # noqa: E402


COMPILE_ERROR_NEW_STYLE = """\
[INFO] Compiling 12 source files to /artifactory-plugin/target/classes
[INFO] -------------------------------------------------------------
[ERROR] COMPILATION ERROR :
[ERROR] /artifactory-plugin/src/main/java/org/jfrog/P4Manager.java:[21,35] cannot find symbol
[ERROR]   symbol:   method getPort()
[ERROR]   location: class org.jenkinsci.plugins.p4.P4Client
[INFO] 2 errors
[INFO] -------------------------------------------------------------
[INFO] BUILD FAILURE
[INFO] Total time:  9.412 s
"""

COMPILE_ERROR_OLD_STYLE = """\
[ERROR] Failed to execute goal org.apache.maven.plugins:maven-compiler-plugin:3.1:compile
[ERROR] /jadler/src/main/java/net/jadler/stubbing/server/JettyServerStubServer.java:[42,9] incompatible types: java.lang.Object cannot be converted to java.lang.String
  symbol:   variable something
  location: class JettyServerStubServer
[INFO] BUILD FAILURE
"""

BUILD_OK = """\
[INFO] Tests run: 14, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
[INFO] Total time:  41.003 s
"""

DEPENDENCY_FAILURE = """\
[ERROR] Failed to execute goal on project x: Could not resolve dependencies for project
[ERROR] Could not transfer artifact org.foo:bar:jar:1.0 from/to central (https://repo.maven.apache.org/maven2):
[ERROR] Network is unreachable
[INFO] BUILD FAILURE
"""

ANSI_LOG = "\x1b[1;31m[ERROR]\x1b[m /p/Foo.java:[3,4] cannot find symbol\n[INFO] BUILD FAILURE\n"

MULTI_MODULE = """\
[INFO] BUILD SUCCESS
[INFO] reactor summary
[INFO] BUILD SUCCESS
"""

TWO_MODULE_LAST_FAILS = """\
[INFO] BUILD SUCCESS
[INFO] BUILD SUCCESS
[INFO] BUILD FAILURE
"""


def outcome(**kw):
    base = {"ran": True, "exit_code": 0, "timed_out": False, "build": "SUCCESS",
            "compiler_error_count": 0, "reason": None}
    base.update(kw)
    return base


class TestParse(unittest.TestCase):
    def test_compile_error_new_style(self):
        r = run_case.parse_maven(COMPILE_ERROR_NEW_STYLE)
        self.assertEqual(r["build"], "FAILURE")
        self.assertEqual(r["compiler_error_count"], 1)
        self.assertIn("cannot find symbol", r["first_compiler_error"])
        self.assertIn("getPort()", r["first_error_block"])

    def test_compile_error_old_style_includes_context(self):
        r = run_case.parse_maven(COMPILE_ERROR_OLD_STYLE)
        self.assertEqual(r["compiler_error_count"], 1)
        self.assertIn("incompatible types", r["first_compiler_error"])
        self.assertIn("location:", r["first_error_block"])

    def test_build_success(self):
        r = run_case.parse_maven(BUILD_OK)
        self.assertEqual(r["build"], "SUCCESS")
        self.assertIsNone(r["first_compiler_error"])

    def test_dependency_failure_has_reason_not_compile_error(self):
        r = run_case.parse_maven(DEPENDENCY_FAILURE)
        self.assertEqual(r["build"], "FAILURE")
        self.assertEqual(r["compiler_error_count"], 0)
        self.assertEqual(r["reason"], "dependency_resolution_or_network")

    def test_ansi_is_stripped(self):
        r = run_case.parse_maven(ANSI_LOG)
        self.assertEqual(r["compiler_error_count"], 1)

    def test_last_build_marker_wins(self):
        self.assertEqual(run_case.parse_maven(MULTI_MODULE)["build"], "SUCCESS")
        self.assertEqual(run_case.parse_maven(TWO_MODULE_LAST_FAILS)["build"], "FAILURE")

    def test_no_build_marker_is_unknown(self):
        self.assertEqual(run_case.parse_maven("[INFO] Downloading something\n")["build"], "UNKNOWN")

    def test_raw_window_is_kept_for_audit(self):
        r = run_case.parse_maven(COMPILE_ERROR_NEW_STYLE)
        self.assertIn("[ERROR] /artifactory-plugin", r["raw_window"])
        self.assertIn("Compiling 12 source files", r["raw_window"])


FIXTURES = Path(__file__).resolve().parent / "fixtures"


class TestRealLogs(unittest.TestCase):
    """Trimmed copies of real BUMP logs. Added before the fix they pin down."""

    def test_pre_tests_that_need_network_are_a_test_failure(self):
        text = (FIXTURES / "b5b64613-pre-tests-need-network.log").read_text(encoding="utf-8")
        r = run_case.parse_maven(text)
        self.assertEqual(r["build"], "FAILURE")
        self.assertEqual(r["compiler_error_count"], 0)
        # A stack trace containing UnknownHostException must not be mistaken for
        # a dependency-resolution failure: the *phase* is the test phase.
        self.assertEqual(r["reason"], "test_failure")
        self.assertTrue(r["sandbox_network"])

    def test_maven_summary_repeats_are_not_double_counted(self):
        # Maven prints the diagnostics once, then repeats every one of them
        # inside "Failed to execute goal ... Compilation failure".
        text = (FIXTURES / "ea03-breaking-maven-repeats-errors.log").read_text(encoding="utf-8")
        r = run_case.parse_maven(text)
        self.assertEqual(r["build"], "FAILURE")
        self.assertEqual(r["compiler_error_count"], 6)            # raw, as printed
        self.assertEqual(r["compiler_error_count_unique"], 3)     # (file,line,col,msg)
        self.assertEqual(r["compiler_error_duplicates"], 3)
        self.assertIn("RedisGraphTransaction.java:[10,27]", r["first_compiler_error"])

    def test_without_repetition_raw_equals_unique(self):
        r = run_case.parse_maven(COMPILE_ERROR_NEW_STYLE)
        self.assertEqual(r["compiler_error_count"], r["compiler_error_count_unique"])
        self.assertEqual(r["compiler_error_duplicates"], 0)


class TestClassify(unittest.TestCase):
    def test_reproduced(self):
        br = run_case.parse_maven(COMPILE_ERROR_NEW_STYLE)
        c, _, mismatch = run_case.classify(outcome(), br, "COMPILATION_FAILURE")
        self.assertEqual(c, "REPRODUCED_COMPILE_FAILURE")
        self.assertFalse(mismatch)

    def test_exit_zero_but_build_failed_is_still_reproduced(self):
        # the `mvn ... | tee` pipeline trap: exit code 0, log says FAILURE
        br = dict(run_case.parse_maven(COMPILE_ERROR_NEW_STYLE), exit_code=0)
        c, _, _ = run_case.classify(outcome(), br, "COMPILATION_FAILURE")
        self.assertEqual(c, "REPRODUCED_COMPILE_FAILURE")

    def test_breaking_passed_is_not_reproduced(self):
        br = run_case.parse_maven(BUILD_OK)
        c, _, mismatch = run_case.classify(outcome(), br, "COMPILATION_FAILURE")
        self.assertEqual(c, "NOT_REPRODUCED")
        self.assertTrue(mismatch)

    def test_failure_without_compiler_error_is_not_a_break(self):
        br = run_case.parse_maven(DEPENDENCY_FAILURE)
        c, reason, _ = run_case.classify(outcome(), br, "COMPILATION_FAILURE")
        self.assertEqual(c, "NON_COMPILE_FAILURE")
        self.assertEqual(reason, "dependency_resolution_or_network")

    def test_pre_failure_is_reported_as_pre_failure(self):
        pre = outcome(build="FAILURE", reason="test_failure")
        c, _, _ = run_case.classify(pre, run_case.parse_maven(BUILD_OK), "COMPILATION_FAILURE")
        self.assertEqual(c, "PRE_FAILED")

    def test_pre_exit_zero_without_build_success_is_pre_failed(self):
        # The `mvn ... | tee` pipeline makes docker exit 0 regardless. Exit 0
        # must never be accepted as proof that the baseline build passed.
        pre = outcome(exit_code=0, build="UNKNOWN")
        c, _, _ = run_case.classify(pre, run_case.parse_maven(COMPILE_ERROR_NEW_STYLE),
                                    "COMPILATION_FAILURE")
        self.assertEqual(c, "PRE_FAILED")

    def test_pre_passes_only_on_build_success(self):
        pre = outcome(exit_code=0, build="SUCCESS")
        c, _, _ = run_case.classify(pre, run_case.parse_maven(COMPILE_ERROR_NEW_STYLE),
                                    "COMPILATION_FAILURE")
        self.assertEqual(c, "REPRODUCED_COMPILE_FAILURE")

    def test_timeout(self):
        c, _, _ = run_case.classify(outcome(), outcome(timed_out=True), "COMPILATION_FAILURE")
        self.assertEqual(c, "TIMEOUT")

    def test_oom_is_not_a_compile_break(self):
        br = outcome(build="UNKNOWN", exit_code=137)
        c, _, _ = run_case.classify(outcome(), br, "COMPILATION_FAILURE")
        self.assertEqual(c, "NON_COMPILE_FAILURE")

    def test_exit_codes_are_distinct(self):
        codes = {v: k for k, v in run_case.EXIT_CODES.items()}
        self.assertEqual(len(codes), len(run_case.EXIT_CODES))


class TestCommandLine(unittest.TestCase):
    """The entry point's exit codes, without Docker or a real case run."""

    def test_pre_timeout_is_timeout_not_pre_failed(self):
        sha = "ea03f6488449fcfe8cd0a678b4c64891e1427a32"
        fake_pre = {
            "ran": True,
            "kind": "pre",
            "container": "fake",
            "image": "fake",
            "command": [],
            "network": "none",
            "exit_code": 0,
            "timed_out": True,
            "duration_s": 1.0,
            "log": "missing-pre.log",
            "stderr_log": "missing-pre.stderr.log",
        }
        with tempfile.TemporaryDirectory() as td:
            report_dir = Path(td)
            with mock.patch.object(run_case, "docker_check", return_value=None), \
                 mock.patch.object(run_case, "ensure_image", return_value=(True, None)), \
                 mock.patch.object(run_case, "image_effective_cmd", return_value={}), \
                 mock.patch.object(run_case, "run_container", return_value=fake_pre), \
                 mock.patch.object(run_case, "REPORT_DIR", report_dir), \
                 contextlib.redirect_stdout(io.StringIO()), \
                 contextlib.redirect_stderr(io.StringIO()):
                rc = run_case.main(["run", sha, "--no-pull"])
            self.assertEqual(rc, run_case.EXIT_CODES["TIMEOUT"])
            report = json.loads((report_dir / f"{sha}.json").read_text(encoding="utf-8"))
            self.assertEqual(report["classification"], "TIMEOUT")
            self.assertEqual(report["reason"], "timeout")
            self.assertFalse(report["breaking"]["ran"])

    def test_bad_arguments_exit_64(self):
        with contextlib.redirect_stderr(io.StringIO()):
            with self.assertRaises(SystemExit) as cm:
                run_case.main(["run"])  # missing required case id
        self.assertEqual(cm.exception.code, run_case.EXIT_CODES["ENVIRONMENT"])

    def test_unknown_case_exit_64(self):
        with contextlib.redirect_stderr(io.StringIO()):
            with self.assertRaises(SystemExit) as cm:
                run_case.main(["run", "no-such-case-xyz"])
        self.assertEqual(cm.exception.code, run_case.EXIT_CODES["ENVIRONMENT"])

    def test_ambiguous_case_exit_64(self):
        with contextlib.redirect_stderr(io.StringIO()):
            with self.assertRaises(SystemExit) as cm:
                run_case.main(["run", ""])  # matches every JSON -> ambiguous
        self.assertEqual(cm.exception.code, run_case.EXIT_CODES["ENVIRONMENT"])

    def test_docker_info_has_30_second_timeout(self):
        seen = {}

        def fake_run(cmd, timeout=None):
            seen["cmd"] = cmd
            seen["timeout"] = timeout
            raise subprocess.TimeoutExpired(cmd, timeout)

        with mock.patch.object(run_case, "run", side_effect=fake_run):
            err = run_case.docker_check()
        self.assertIn("timed out", err)
        self.assertIn("info", seen["cmd"])
        self.assertEqual(seen["timeout"], 30)


if __name__ == "__main__":
    unittest.main()

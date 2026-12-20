"""Parsing and classification tests."""

import sys
from pathlib import Path

import pytest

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

FIXTURES = Path(__file__).resolve().parent / "fixtures"


def outcome(**kw):
    base = {
        "ran": True,
        "exit_code": 0,
        "timed_out": False,
        "build": "SUCCESS",
        "compiler_error_count": 0,
        "reason": None,
    }
    base.update(kw)
    return base


def test_compile_error_new_style():
    r = run_case.parse_maven(COMPILE_ERROR_NEW_STYLE)
    assert r["build"] == "FAILURE"
    assert r["compiler_error_count"] == 1
    assert "cannot find symbol" in r["first_compiler_error"]
    assert "getPort()" in r["first_error_block"]


def test_compile_error_old_style_includes_context():
    r = run_case.parse_maven(COMPILE_ERROR_OLD_STYLE)
    assert r["compiler_error_count"] == 1
    assert "incompatible types" in r["first_compiler_error"]
    assert "location:" in r["first_error_block"]


def test_build_success():
    r = run_case.parse_maven(BUILD_OK)
    assert r["build"] == "SUCCESS"
    assert r["first_compiler_error"] is None


def test_dependency_failure_has_reason_not_compile_error():
    r = run_case.parse_maven(DEPENDENCY_FAILURE)
    assert r["build"] == "FAILURE"
    assert r["compiler_error_count"] == 0
    assert r["reason"] == "dependency_resolution_or_network"


def test_ansi_is_stripped():
    r = run_case.parse_maven(ANSI_LOG)
    assert r["compiler_error_count"] == 1


@pytest.mark.parametrize(
    ("log_text", "expected_build"),
    [
        (MULTI_MODULE, "SUCCESS"),
        (TWO_MODULE_LAST_FAILS, "FAILURE"),
        ("[INFO] Downloading something\n", "UNKNOWN"),
    ],
)
def test_build_marker_resolution(log_text, expected_build):
    assert run_case.parse_maven(log_text)["build"] == expected_build


def test_raw_window_is_kept_for_audit():
    r = run_case.parse_maven(COMPILE_ERROR_NEW_STYLE)
    assert "[ERROR] /artifactory-plugin" in r["raw_window"]
    assert "Compiling 12 source files" in r["raw_window"]


def test_pre_tests_that_need_network_are_a_test_failure():
    text = (FIXTURES / "b5b64613-pre-tests-need-network.log").read_text(encoding="utf-8")
    r = run_case.parse_maven(text)
    assert r["build"] == "FAILURE"
    assert r["compiler_error_count"] == 0
    assert r["reason"] == "test_failure"
    assert r["sandbox_network"] is True


def test_maven_summary_repeats_are_not_double_counted():
    text = (FIXTURES / "ea03-breaking-maven-repeats-errors.log").read_text(encoding="utf-8")
    r = run_case.parse_maven(text)
    assert r["build"] == "FAILURE"
    assert r["compiler_error_count"] == 6
    assert r["compiler_error_count_unique"] == 3
    assert r["compiler_error_duplicates"] == 3
    assert "RedisGraphTransaction.java:[10,27]" in r["first_compiler_error"]


def test_without_repetition_raw_equals_unique():
    r = run_case.parse_maven(COMPILE_ERROR_NEW_STYLE)
    assert r["compiler_error_count"] == r["compiler_error_count_unique"]
    assert r["compiler_error_duplicates"] == 0


@pytest.mark.parametrize(
    ("pre", "br", "expected_cls", "expected_reason", "expected_mismatch"),
    [
        (outcome(), run_case.parse_maven(COMPILE_ERROR_NEW_STYLE), "REPRODUCED_COMPILE_FAILURE", None, False),
        (
            outcome(),
            dict(run_case.parse_maven(COMPILE_ERROR_NEW_STYLE), exit_code=0),
            "REPRODUCED_COMPILE_FAILURE",
            None,
            False,
        ),
        (outcome(), run_case.parse_maven(BUILD_OK), "NOT_REPRODUCED", None, True),
        (
            outcome(),
            run_case.parse_maven(DEPENDENCY_FAILURE),
            "NON_COMPILE_FAILURE",
            "dependency_resolution_or_network",
            False,
        ),
        (outcome(build="FAILURE", reason="test_failure"), run_case.parse_maven(BUILD_OK), "PRE_FAILED", "test_failure", False),
        (
            outcome(exit_code=0, build="UNKNOWN"),
            run_case.parse_maven(COMPILE_ERROR_NEW_STYLE),
            "PRE_FAILED",
            None,
            False,
        ),
        (
            outcome(exit_code=0, build="SUCCESS"),
            run_case.parse_maven(COMPILE_ERROR_NEW_STYLE),
            "REPRODUCED_COMPILE_FAILURE",
            None,
            False,
        ),
        (outcome(), outcome(timed_out=True), "TIMEOUT", "timeout", False),
        (outcome(), outcome(build="UNKNOWN", exit_code=137), "NON_COMPILE_FAILURE", None, False),
    ],
)
def test_classify_outcomes(pre, br, expected_cls, expected_reason, expected_mismatch):
    cls, reason, mismatch = run_case.classify(pre, br, "COMPILATION_FAILURE")
    assert cls == expected_cls
    if expected_reason is not None:
        assert reason == expected_reason
    assert mismatch is expected_mismatch


def test_exit_codes_are_distinct():
    codes = {v: k for k, v in run_case.EXIT_CODES.items()}
    assert len(codes) == len(run_case.EXIT_CODES)


@pytest.mark.parametrize(
    "argv",
    [
        ["run"],
        ["run", "no-such-case-xyz"],
        ["run", ""],
    ],
)
def test_bad_or_unknown_cli_arguments_exit_64(argv, capsys):
    with pytest.raises(SystemExit) as exc:
        run_case.main(argv)
    assert exc.value.code == run_case.EXIT_CODES["ENVIRONMENT"]

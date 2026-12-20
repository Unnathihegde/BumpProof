"""Tests for the freeze-hash check in ``scripts/final_check.py``.

The check is exercised against throwaway git repositories so the real tags and
the real freeze trees are never touched or rewritten.
"""

from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))

import final_check  # noqa: E402


class FreezeHashCheckTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.repo = Path(self.tmp.name)
        self.git("init", "-q")
        self.git("config", "user.email", "test@example.com")
        self.git("config", "user.name", "BumpProof Test")
        self.commits: dict[str, str] = {}
        self.trees: dict[str, str] = {}
        for tag in (final_check.V1_TAG, final_check.V2_TAG, final_check.V3_TAG):
            self.write_class(f"// {tag}\n")
            self.git("add", "-A")
            self.git("commit", "-q", "-m", tag)
            self.git("tag", tag)
            self.commits[tag] = self.git("rev-parse", "HEAD").stdout.strip()
            self.trees[tag] = self.git("rev-parse", "HEAD:analyzer/src").stdout.strip()
        self.assertEqual(len(set(self.trees.values())), 3)

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def git(self, *args: str) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            ["git", "-C", str(self.repo), *args],
            check=True,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
        )

    def write_class(self, text: str) -> None:
        path = self.repo / "analyzer" / "src" / "Demo.java"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")

    def commit_class(self, text: str, message: str) -> None:
        self.write_class(text)
        self.git("add", "-A")
        self.git("commit", "-q", "-m", message)

    def patched(self) -> mock._patch:
        return mock.patch.multiple(
            final_check,
            ROOT=self.repo,
            V1_TREE=self.trees[final_check.V1_TAG],
            V2_TREE=self.trees[final_check.V2_TAG],
            V3_TREE=self.trees[final_check.V3_TAG],
        )

    def test_all_recorded_freezes_and_current_head_accepted(self) -> None:
        with self.patched():
            ok, detail = final_check.check_freeze_hashes()
        self.assertTrue(ok, detail)
        self.assertIn(f"{final_check.V3_TAG}=", detail)
        self.assertIn("HEAD=", detail)

    def test_wrong_v3_tag_hash_fails(self) -> None:
        self.git("tag", "-d", final_check.V3_TAG)
        self.commit_class("// wrong v3 tree\n", "wrong v3 tree")
        self.git("tag", final_check.V3_TAG)
        self.git("checkout", "-q", self.commits[final_check.V3_TAG])
        with self.patched():
            ok, detail = final_check.check_freeze_hashes()
        self.assertFalse(ok)
        self.assertIn(f"{final_check.V3_TAG}:analyzer/src=", detail)
        self.assertIn(f"expected {self.trees[final_check.V3_TAG]}", detail)

    def test_wrong_head_hash_fails(self) -> None:
        self.commit_class("// wrong head tree\n", "wrong head tree")
        with self.patched():
            ok, detail = final_check.check_freeze_hashes()
        self.assertFalse(ok)
        self.assertIn("HEAD:analyzer/src=", detail)
        self.assertIn("expected one of", detail)

    def test_missing_tag_fails(self) -> None:
        self.git("tag", "-d", final_check.V1_TAG)
        with self.patched():
            ok, detail = final_check.check_freeze_hashes()
        self.assertFalse(ok)
        self.assertIn(f"missing tag {final_check.V1_TAG}", detail)


if __name__ == "__main__":
    unittest.main()

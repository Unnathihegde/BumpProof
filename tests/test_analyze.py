"""Static-analyzer plumbing tests. No Docker, no jars, no analyzer build."""

import json
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))

import analyze  # noqa: E402


class TestClasspathParsing(unittest.TestCase):
    def test_debug_classpath_is_parsed_and_deduped(self):
        log = (
            "\x1b[1m[DEBUG]\x1b[0m Classpath:\n"
            "[DEBUG]  /root/.m2/repository/a/a/1/a-1.jar\n"
            "[DEBUG]  /root/.m2/repository/a/a/1/a-1.jar\n"
            "[DEBUG]  /root/.m2/repository/b/b/2/b-2.jar\n"
            "[DEBUG]  /JRedisGraph/target/classes\n"
        )
        self.assertEqual(
            analyze.parse_debug_classpath(log),
            ["/root/.m2/repository/a/a/1/a-1.jar",
             "/root/.m2/repository/b/b/2/b-2.jar"],
        )

    def test_debug_path_lists_are_parsed_across_modules(self):
        log = (
            "[DEBUG]   (f) compilePath = [/proj/a/target/classes, "
            "/root/.m2/repository/a/a/1/a-1.jar]\n"
            "[DEBUG]   (f) testPath = [/proj/a/target/test-classes, "
            "/root/.m2/repository/a/a/1/a-1.jar, "
            "/root/.m2/repository/b/b/2/b-2.jar]\n"
        )
        self.assertEqual(
            analyze.parse_debug_classpath(log),
            ["/root/.m2/repository/a/a/1/a-1.jar",
             "/root/.m2/repository/b/b/2/b-2.jar"],
        )

    def test_source_roots_finds_each_module_and_skips_target(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            for rel in ("a/src/main/java", "b/src/main/java",
                        "b/target/generated/src/main/java"):
                (root / rel).mkdir(parents=True)
            self.assertEqual(
                [p.relative_to(root).as_posix() for p in analyze.source_roots(root, "main")],
                ["a/src/main/java", "b/src/main/java"],
            )

    def test_jar_packages_are_derived_from_class_entries(self):
        with tempfile.TemporaryDirectory() as td:
            p = Path(td) / "lib.jar"
            with zipfile.ZipFile(p, "w") as jar:
                jar.writestr("module-info.class", b"")
                jar.writestr("META-INF/versions/9/a/b/C.class", b"")
                jar.writestr("a/b/C.class", b"")
                jar.writestr("a/b/c/D.class", b"")
            self.assertEqual(analyze.jar_packages(p), ["a.b", "a.b.c"])

    def test_cp_file_is_split_on_colon(self):
        self.assertEqual(
            analyze.parse_cp_file("/x/a.jar:/y/b.jar:/x/a.jar"),
            ["/x/a.jar", "/y/b.jar"],
        )

    def test_container_jar_maps_into_host_m2(self):
        host = Path("C:/work/m2")
        self.assertEqual(
            analyze.map_container_jar("/root/.m2/repository/redis/clients/jedis/3.9.0/jedis-3.9.0.jar", host),
            host / "redis/clients/jedis/3.9.0/jedis-3.9.0.jar",
        )
        self.assertIsNone(analyze.map_container_jar("/usr/share/java/foo.jar", host))


class TestJarInspection(unittest.TestCase):
    def test_class_major_is_read_from_a_class_entry(self):
        with tempfile.TemporaryDirectory() as td:
            p = Path(td) / "fake.jar"
            with zipfile.ZipFile(p, "w") as jar:
                jar.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n")
                jar.writestr("a/b/C.class", b"\xca\xfe\xba\xbe\x00\x00\x00\x37")
            self.assertEqual(analyze.class_major(p), 55)

    def test_jar_without_classes_returns_zero(self):
        with tempfile.TemporaryDirectory() as td:
            p = Path(td) / "empty.jar"
            with zipfile.ZipFile(p, "w") as jar:
                jar.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n")
            self.assertEqual(analyze.class_major(p), 0)

    def test_non_zip_file_returns_zero(self):
        with tempfile.TemporaryDirectory() as td:
            p = Path(td) / "junk"
            p.write_bytes(b"not a zip")
            self.assertEqual(analyze.class_major(p), 0)


class TestSchemaAndExpectations(unittest.TestCase):
    def test_schema_rejects_report_without_required_sections(self):
        import jsonschema
        schema = json.loads(analyze.SCHEMA_PATH.read_text(encoding="utf-8"))
        with self.assertRaises(jsonschema.ValidationError):
            jsonschema.validate({"schemaVersion": "1.0.0"}, schema)

    def test_expectations_require_affected_use_with_text(self):
        with tempfile.TemporaryDirectory() as td:
            exp_dir = Path(td)
            expected = {
                "requiredUses": [
                    {"file": "src/A.java", "line": 12, "contains": ["Client"]}
                ]
            }
            (exp_dir / "abc-expected.json").write_text(json.dumps(expected), encoding="utf-8")
            report = {
                "uses": [
                    {"file": "src/A.java", "line": 12, "symbol": "redis.clients.jedis.Client",
                     "code": "import redis.clients.jedis.Client;", "status": "affected"}
                ]
            }
            report_path = exp_dir / "report.json"
            report_path.write_text(json.dumps(report), encoding="utf-8")

            with mock.patch.object(analyze, "EXPECT_DIR", exp_dir):
                self.assertEqual(analyze.check_expectations("abc", report_path), [])

                report["uses"][0]["status"] = "unaffected"
                report_path.write_text(json.dumps(report), encoding="utf-8")
                failures = analyze.check_expectations("abc", report_path)
                self.assertEqual(len(failures), 1)
                self.assertIn("expected affected", failures[0])

    def test_exit_codes_are_distinct(self):
        self.assertEqual(len(set(analyze.EXIT.values())), len(analyze.EXIT))


if __name__ == "__main__":
    unittest.main()

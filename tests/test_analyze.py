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

    def test_m2_coordinates_are_read_from_the_repository_path(self):
        self.assertEqual(
            analyze.m2_coordinates(
                "/root/.m2/repository/org/springframework/spring-context/6.0.4/"
                "spring-context-6.0.4.jar"),
            ("org.springframework", "spring-context", "6.0.4"),
        )
        self.assertIsNone(analyze.m2_coordinates("/work/target/classes"))
        self.assertIsNone(analyze.m2_coordinates(
            "/root/.m2/repository/org/springframework/spring-context/6.0.4/"
            "spring-context-6.0.4-sources.jar"))

    def test_dependency_map_keeps_the_resolved_version(self):
        deps = analyze.dependency_map([
            "/root/.m2/repository/org/springframework/spring-core/5.3.24/spring-core-5.3.24.jar",
            "/root/.m2/repository/org/springframework/spring-context/5.3.24/"
            "spring-context-5.3.24.jar",
        ])
        self.assertEqual(deps["org.springframework:spring-core"]["version"], "5.3.24")
        self.assertEqual(deps["org.springframework:spring-context"]["version"], "5.3.24")

    def test_artifact_ids_fall_back_to_the_coordinate_on_collision(self):
        changed = [
            {"artifact": "common", "coordinate": "a:common"},
            {"artifact": "common", "coordinate": "b:common"},
            {"artifact": "unique", "coordinate": "c:unique"},
        ]
        analyze.artifact_ids(changed, "primary")
        self.assertEqual([c["artifact_id"] for c in changed],
                         ["a:common", "b:common", "unique"])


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

    @staticmethod
    def _jar(major=55):
        return {"path": "x.jar", "sha256": "0" * 64, "version": "1",
                "bytes": 1, "classMajor": major}

    def _report(self, multi):
        jars = {"old": self._jar(), "new": self._jar()}
        api = {"id": "C001", "kind": "class_removed", "oldName": "a.B",
               "description": "removed", "binaryCompatible": False,
               "sourceCompatible": False}
        use = {"id": "U001", "file": "A.java", "line": 1, "column": 1,
               "kind": "import", "code": "import a.B;", "symbol": "a.B",
               "status": "affected", "changes": ["C001"], "reason": "removed"}
        inputs = {
            "images": {"pre": {"ref": "p", "digest": None},
                       "breaking": {"ref": "b", "digest": None}},
            "source": {"root": ".", "mainDir": ".", "testDir": "",
                       "mainFiles": 1, "testFiles": 0, "pruned": []},
            "jars": jars,
            "tools": {"analyzerVersion": "0", "javaVersion": "11",
                      "japicmp": "0", "javaparser": "0",
                      "japicmpMode": "library"},
            "classpath": {"method": None, "exitCode": 0, "jars": [],
                          "containerJars": [], "missing": []},
        }
        if multi:
            inputs["artifacts"] = [
                {"artifact": "lib-a", "coordinate": "g:lib-a",
                 "old": self._jar(), "new": self._jar()},
            ]
            api["artifact"] = "lib-a"
            use["artifact"] = "lib-a"
        return {
            "schemaVersion": "1.0.0",
            "generatedAt": "2026-01-01T00:00:00Z",
            "case": {"sha": "0" * 40, "project": "p", "library": "g:lib-a",
                     "oldVersion": "1", "newVersion": "2"},
            "inputs": inputs,
            "apiChanges": [api],
            "uses": [use],
            "unresolved": [],
            "summary": {"usesTotal": 1, "affected": 1, "unaffected": 0,
                        "unresolvedUses": 0, "unresolvedSymbolsTotal": 0,
                        "byKind": {}, "byStatus": {}, "byFile": {}},
        }

    def test_schema_accepts_single_and_multi_artifact_reports(self):
        import jsonschema
        schema = json.loads(analyze.SCHEMA_PATH.read_text(encoding="utf-8"))
        jsonschema.validate(self._report(multi=False), schema)
        jsonschema.validate(self._report(multi=True), schema)

    def test_schema_rejects_artifact_without_coordinate(self):
        import jsonschema
        schema = json.loads(analyze.SCHEMA_PATH.read_text(encoding="utf-8"))
        report = self._report(multi=True)
        del report["inputs"]["artifacts"][0]["coordinate"]
        with self.assertRaises(jsonschema.ValidationError):
            jsonschema.validate(report, schema)

    def test_schema_requires_artifact_jar_facts(self):
        import jsonschema
        schema = json.loads(analyze.SCHEMA_PATH.read_text(encoding="utf-8"))
        report = self._report(multi=True)
        del report["inputs"]["artifacts"][0]["new"]["classMajor"]
        with self.assertRaises(jsonschema.ValidationError):
            jsonschema.validate(report, schema)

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

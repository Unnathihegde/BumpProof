#!/usr/bin/env python3
"""analyze.py — static analysis of one BUMP case.

Pipeline
--------
1. Extract, without starting the project: source and ~/.m2 out of the -pre and
   -breaking images with `docker create` + `docker cp`. The project root and
   the updated library's two jars come from the image working dir and the
   Maven coordinates in the benchmark case.
2. Ask Maven *inside* a --network none container for the project's real test
   classpath (`mvn -o -B -X test-compile`, falling back to
   `dependency:build-classpath`). Every jar is then resolved on the host copy
   of the m2 repository; nothing is guessed from a directory listing.
3. Run the Java analyzer (japicmp + JavaParser symbol solver) over the -pre
   sources, link uses to API changes, and cross-check against the real
   -breaking compiler log. The scan scope is the set of packages in the two
   library jars.
4. Validate the produced JSON against analyzer/schema/analysis.schema.json and,
   when tests/analysis/<sha>-expected.json exists, check required uses.

Exit codes
----------
 0  report written, schema valid, expectations met
 2  extraction failed (docker, source, m2, or classpath)
 3  analyzer failed or produced no report
 4  report is schema-invalid or an expectation failed
64  usage / environment problem (Docker, Java, bad case id)

Usage
-----
    python scripts/analyze.py <sha> [--refresh] [--rebuild] [--no-build]
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import secrets
import shutil
import subprocess
import sys
import time
import zipfile
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parents[1]
BENCHMARK_DIR = ROOT / "data" / "benchmark"
WORK_DIR = ROOT / "work"
REPORTS_DIR = ROOT / "reports"
ANALYZER_DIR = ROOT / "analyzer"
ANALYZER_JAR = ANALYZER_DIR / "target" / "analyzer-jar-with-dependencies.jar"
SCHEMA_PATH = ANALYZER_DIR / "schema" / "analysis.schema.json"
EXPECT_DIR = ROOT / "tests" / "analysis"

IMAGE_REPO = "ghcr.io/chains-project/breaking-updates"
PLATFORM = "linux/amd64"
M2_CONTAINER = "/root/.m2/repository"
NETWORK_POLICY = "none"

EXIT = {
    "OK": 0,
    "EXTRACT": 2,
    "ANALYZER": 3,
    "SCHEMA": 4,
    "ENVIRONMENT": 64,
}

ANSI = re.compile(r"\x1b\[[0-9;?]*[A-Za-z]")
DEBUG_JAR = re.compile(r"^\[DEBUG\]\s+(/\S+\.jar)\s*$", re.M)
DEBUG_PATH_LIST = re.compile(
    r"\[DEBUG\]\s+\(f\)\s+(?:compilePath|testPath)\s*=\s*\[(.*?)\]", re.S)


class Fail(Exception):
    def __init__(self, code: int, message: str):
        super().__init__(message)
        self.code = code


def run(cmd: list[str], timeout: float | None = None,
        env: dict[str, str] | None = None) -> subprocess.CompletedProcess[str]:
    return subprocess.run(cmd, capture_output=True, text=True,
                          encoding="utf-8", errors="replace", timeout=timeout, env=env)


def java_home() -> str | None:
    """Derive JAVA_HOME from the JDK on PATH; the inherited value may be stale."""
    for exe in ("javac", "java"):
        found = shutil.which(exe)
        if not found:
            continue
        home = Path(found).resolve().parents[1]
        if (home / "bin" / "javac.exe").is_file() or (home / "bin" / "javac").is_file():
            return str(home)
    # Oracle's javapath shim is not a JDK layout; ask the JVM where it really is.
    java = shutil.which("java")
    if java:
        try:
            p = run([java, "-XshowSettings:properties", "-version"], timeout=30)
            for line in (p.stdout + p.stderr).splitlines():
                key, sep, value = line.partition("=")
                if sep and key.strip() == "java.home":
                    home = Path(value.strip())
                    if ((home / "bin" / "javac.exe").is_file()
                            or (home / "bin" / "javac").is_file()):
                        return str(home)
        except (OSError, subprocess.SubprocessError):
            pass
    return None


def docker(*args: str, timeout: float | None = None) -> subprocess.CompletedProcess[str]:
    return run(["docker", *args], timeout=timeout)


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def class_major(path: Path) -> int:
    """Class-file major version of the first .class entry in a jar (0 if none)."""
    try:
        with zipfile.ZipFile(path) as jar:
            for info in jar.infolist():
                if not info.filename.endswith(".class"):
                    continue
                with jar.open(info) as fh:
                    head = fh.read(8)
                if len(head) >= 8 and head[:4] == b"\xca\xfe\xba\xbe":
                    return int.from_bytes(head[6:8], "big")
    except (OSError, zipfile.BadZipFile):
        return 0
    return 0


def resolve_case(arg: str) -> Path:
    p = Path(arg)
    if p.is_file():
        return p
    cand = BENCHMARK_DIR / f"{arg}.json"
    if cand.is_file():
        return cand
    matches = list(BENCHMARK_DIR.glob(f"{arg}*.json"))
    if not matches:
        raise Fail(EXIT["ENVIRONMENT"], f"no case matches {arg!r} under {BENCHMARK_DIR}")
    if len(matches) > 1:
        raise Fail(EXIT["ENVIRONMENT"],
                   f"{arg!r} is ambiguous: {[m.stem[:12] for m in matches[:5]]}")
    return matches[0]


def load_case(path: Path) -> dict[str, Any]:
    raw = json.loads(path.read_text(encoding="utf-8"))
    ud = raw.get("updatedDependency") or {}
    return {
        "sha": raw.get("breakingCommit") or path.stem,
        "project": raw.get("project"),
        "library": f'{ud.get("dependencyGroupID")}:{ud.get("dependencyArtifactID")}',
        "old_version": ud.get("previousVersion"),
        "new_version": ud.get("newVersion"),
        "java": raw.get("javaVersionUsedForReproduction"),
        "expected_category": raw.get("failureCategory"),
    }


def library_coords(case: dict[str, Any]) -> tuple[str, str]:
    group, _, artifact = (case.get("library") or "").partition(":")
    if not group or not artifact:
        raise Fail(EXIT["ENVIRONMENT"],
                   f"case has no library coordinates: {case.get('library')!r}")
    return group, artifact


def m2_relative(group: str, artifact: str, version: str) -> Path:
    return Path(*group.split(".")) / artifact / version


def source_roots(root: Path, kind: str) -> list[Path]:
    """All <module>/src/<kind>/java dirs, skipping generated and VCS trees."""
    found = []
    for p in root.glob(f"**/src/{kind}/java"):
        if not p.is_dir():
            continue
        rel = p.relative_to(root)
        if any(part in ("target", ".git") for part in rel.parts):
            continue
        found.append(p)
    return sorted(found)


def jar_packages(path: Path) -> list[str]:
    """Package prefixes (dot form) of every class in a jar."""
    packages = set()
    with zipfile.ZipFile(path) as jar:
        for info in jar.infolist():
            name = info.filename
            if not name.endswith(".class") or name.startswith("META-INF/"):
                continue
            if "/" not in name:
                continue
            packages.add(name.rsplit("/", 1)[0].replace("/", "."))
    return sorted(packages)


# --------------------------------------------------------------------------- docker

def require_docker() -> None:
    try:
        p = docker("info", "--format", "{{.OSType}}", timeout=30)
    except FileNotFoundError:
        raise Fail(EXIT["ENVIRONMENT"], "docker executable not found on PATH")
    except subprocess.TimeoutExpired:
        raise Fail(EXIT["ENVIRONMENT"], "`docker info` timed out")
    if p.returncode != 0:
        raise Fail(EXIT["ENVIRONMENT"], f"Docker not reachable:\n{p.stderr.strip()}")
    if p.stdout.strip() != "linux":
        raise Fail(EXIT["ENVIRONMENT"], "Docker is not running Linux containers")


def image_meta(image: str) -> dict[str, str]:
    p = docker("image", "inspect", image, "--format",
               "{{.Id}}|{{index .RepoDigests 0}}")
    if p.returncode != 0:
        raise Fail(EXIT["ENVIRONMENT"],
                   f"image not present: {image}\n  fix: docker pull {image}")
    image_id, _, digest = p.stdout.strip().partition("|")
    return {"id": image_id, "digest": digest}


def image_working_dir(image: str) -> str:
    """The project root inside the image, from its configured working dir."""
    p = docker("image", "inspect", image, "--format", "{{.Config.WorkingDir}}")
    if p.returncode != 0:
        raise Fail(EXIT["ENVIRONMENT"],
                   f"cannot read working dir of {image}: {p.stderr.strip()}")
    wd = p.stdout.strip()
    if not wd or not wd.startswith("/"):
        raise Fail(EXIT["EXTRACT"],
                   f"{image} has no absolute working dir (got {wd!r})")
    return wd


def copy_out(container: str, src: str, dest: Path, required: bool = True) -> bool:
    dest.parent.mkdir(parents=True, exist_ok=True)
    p = docker("cp", f"{container}:{src}", str(dest))
    if p.returncode != 0:
        if required:
            raise Fail(EXIT["EXTRACT"], f"docker cp {src} failed: {p.stderr.strip()}")
        return False
    return True


def prune_generated(src_root: Path) -> list[str]:
    pruned = []
    for name in ("target", ".git"):
        p = src_root / name
        if p.exists():
            shutil.rmtree(p, ignore_errors=True)
            pruned.append(f"{name}/")
    return pruned


def copy_m2(container: str, dest: Path) -> None:
    if dest.exists():
        shutil.rmtree(dest)
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp = dest.parent / (dest.name + "-tmp-" + secrets.token_hex(3))
    p = docker("cp", f"{container}:{M2_CONTAINER}", str(tmp))
    if p.returncode != 0:
        raise Fail(EXIT["EXTRACT"], f"docker cp of {M2_CONTAINER} failed: {p.stderr.strip()}")
    # On Windows a just-copied tree can stay briefly locked by sync/AV scanners.
    last: OSError | None = None
    for delay in (0, 1, 2, 4, 8):
        if delay:
            time.sleep(delay)
        try:
            tmp.rename(dest)
            return
        except PermissionError as e:
            last = e
    raise Fail(EXIT["EXTRACT"], f"cannot move extracted m2 into place: {last}")


def find_in_image(image: str, pattern: str) -> list[str]:
    p = docker("run", "--rm", "--network", NETWORK_POLICY, "--platform", PLATFORM,
               image, "sh", "-c", f"find /root/.m2 -name '{pattern}' 2>/dev/null | sort")
    if p.returncode != 0:
        return []
    return [line.strip() for line in p.stdout.splitlines() if line.strip()]


# --------------------------------------------------------------------------- classpath

def parse_debug_classpath(log_text: str) -> list[str]:
    text = ANSI.sub("", log_text)
    seen: list[str] = []
    # Maven prints resolved plugin paths as `(f) compilePath = [/a.jar, /b.jar]`
    # (possibly spanning lines); older output prints one jar per line.
    for m in DEBUG_PATH_LIST.finditer(text):
        for raw in m.group(1).split(","):
            entry = raw.strip()
            if entry.endswith(".jar") and entry not in seen:
                seen.append(entry)
    for m in DEBUG_JAR.finditer(text):
        entry = m.group(1)
        if entry not in seen:
            seen.append(entry)
    return seen


def parse_cp_file(text: str) -> list[str]:
    entries = []
    for raw in text.strip().split(":"):
        raw = raw.strip()
        if raw.endswith(".jar") and raw not in entries:
            entries.append(raw)
    return entries


def map_container_jar(entry: str, m2_host: Path) -> Path | None:
    prefix = M2_CONTAINER + "/"
    if not entry.startswith(prefix):
        return None
    rel = entry[len(prefix):]
    return m2_host / rel


def m2_coordinates(entry: str) -> tuple[str, str, str] | None:
    """group, artifact, version from a container m2 jar path (no classifiers)."""
    prefix = M2_CONTAINER + "/"
    if not entry.startswith(prefix) or not entry.endswith(".jar"):
        return None
    parts = entry[len(prefix):].split("/")
    if len(parts) < 4:
        return None
    group = ".".join(parts[:-3])
    artifact = parts[-3]
    version = parts[-2]
    if not group or not artifact or not version:
        return None
    if parts[-1] != f"{artifact}-{version}.jar":
        # Classifier jars are not the artifact's main API jar.
        return None
    return group, artifact, version


def dependency_map(entries: list[str]) -> dict[str, dict[str, str]]:
    """Maven coordinate -> resolved version and container path."""
    found: dict[str, dict[str, str]] = {}
    for entry in entries:
        coords = m2_coordinates(entry)
        if coords is None:
            continue
        group, artifact, version = coords
        found[f"{group}:{artifact}"] = {
            "group": group,
            "artifact": artifact,
            "version": version,
            "entry": entry,
        }
    return found


def maven_dependency_entries(image: str, project_root: str,
                             work: Path, log_name: str) -> list[str]:
    """Resolve the -breaking dependency graph inside the image, without a mount.

    The image already contains the breaking project and its populated local
    repository, so an offline verbose test-compile reaches every module's
    resolved classpath even when compilation fails (`--fail-never`).
    """
    log_path = work / log_name
    cmd = ["docker", "run", "--rm", "--network", NETWORK_POLICY,
           "--platform", PLATFORM,
           "--name", f"bp-deps-{secrets.token_hex(4)}",
           "-w", project_root, image,
           "mvn", "-o", "-B", "-X", "--fail-never", "test-compile"]
    proc = run(cmd, timeout=3600)
    text = proc.stdout + proc.stderr
    log_path.write_text(text, encoding="utf-8", errors="replace")
    return parse_debug_classpath(text)


def copy_jars_from_image(image: str, wanted: list[tuple[str, Path]]) -> None:
    """Copy container jar paths out of a throwaway create/cp/rm container."""
    if not wanted:
        return
    name = f"bp-jars-{secrets.token_hex(4)}"
    p = docker("create", "--name", name, "--platform", PLATFORM, image)
    if p.returncode != 0:
        raise Fail(EXIT["EXTRACT"], f"docker create {image} failed: {p.stderr.strip()}")
    try:
        for entry, dest in wanted:
            dest.parent.mkdir(parents=True, exist_ok=True)
            cp = docker("cp", f"{name}:{entry}", str(dest))
            if cp.returncode != 0:
                # Only artifacts with a real old and new jar are added.
                dest.unlink(missing_ok=True)
    finally:
        docker("rm", "-f", name)


def changed_artifact_pairs(pre_entries: list[str], breaking_entries: list[str],
                           primary: str, old_m2: Path, work: Path,
                           breaking_image: str) -> list[dict[str, Any]]:
    """Artifacts whose resolved version differs between -pre and -breaking."""
    before = dependency_map(pre_entries)
    after = dependency_map(breaking_entries)
    changed = []
    for coordinate in sorted(set(before) & set(after)):
        if coordinate == primary:
            continue
        old = before[coordinate]
        new = after[coordinate]
        if old["version"] == new["version"]:
            continue
        old_path = map_container_jar(old["entry"], old_m2)
        if old_path is None or not old_path.is_file():
            continue
        changed.append({
            "coordinate": coordinate,
            "group": old["group"],
            "artifact": old["artifact"],
            "old_version": old["version"],
            "new_version": new["version"],
            "old_path": old_path,
            "new_entry": new["entry"],
        })
    if changed:
        targets = []
        for item in changed:
            safe = item["coordinate"].replace(":", "__")
            item["new_path"] = work / "libs" / f"{safe}-{item['new_version']}.jar"
            targets.append((item["new_entry"], item["new_path"]))
        copy_jars_from_image(breaking_image, targets)
    return [item for item in changed if item.get("new_path") and item["new_path"].is_file()]


def artifact_ids(changed: list[dict[str, Any]], primary_artifact: str) -> None:
    """Use the Maven artifactId unless it collides, then use group:artifact."""
    counts: dict[str, int] = {}
    for item in changed:
        counts[item["artifact"]] = counts.get(item["artifact"], 0) + 1
    for item in changed:
        item["artifact_id"] = (item["artifact"]
                              if counts[item["artifact"]] == 1
                              and item["artifact"] != primary_artifact
                              else item["coordinate"])


def maven_classpath(image: str, src_dir: Path, project_root: str,
                    work: Path) -> dict[str, Any]:
    log_path = work / "classpath.log"

    def execute(args: list[str]) -> subprocess.CompletedProcess[str]:
        cmd = ["docker", "run", "--rm", "--network", NETWORK_POLICY,
               "--platform", PLATFORM,
               "--name", f"bp-cp-{secrets.token_hex(4)}",
               "-v", f"{src_dir}:{project_root}",
               "-w", project_root, image, *args]
        return run(cmd, timeout=1800)

    proc = execute(["mvn", "-o", "-B", "-X", "test-compile"])
    log_path.write_text(proc.stdout + proc.stderr, encoding="utf-8", errors="replace")
    entries = parse_debug_classpath(proc.stdout + proc.stderr)
    method = "mvn -o -B -X test-compile"

    if not entries:
        proc2 = execute(["mvn", "-o", "-B", "dependency:build-classpath",
                         "-Dmdep.includeScope=test",
                         f"-Dmdep.outputFile={project_root}/target/bp-cp.txt"])
        log_path.write_text(log_path.read_text(encoding="utf-8", errors="replace")
                            + "\n\n===== fallback: dependency:build-classpath =====\n"
                            + proc2.stdout + proc2.stderr, encoding="utf-8")
        cp_file = src_dir / "target" / "bp-cp.txt"
        if cp_file.is_file():
            entries = parse_cp_file(cp_file.read_text(encoding="utf-8"))
            method = "mvn -o -B dependency:build-classpath -Dmdep.includeScope=test"
        proc = proc2

    return {
        "method": method,
        "exit_code": proc.returncode,
        "log": str(log_path.relative_to(ROOT)),
        "container_jars": entries,
    }


# --------------------------------------------------------------------------- extraction

def repair_manifest(path: Path) -> None:
    """Refresh derived jar facts in a cached manifest (the jar itself is unchanged)."""
    data = json.loads(path.read_text(encoding="utf-8"))
    changed = False
    jars = [data["jars"][key] for key in ("old", "new")]
    for artifact in data["jars"].get("artifacts") or []:
        jars.extend([artifact["old"], artifact["new"]])
    for jar in jars:
        major = class_major(Path(jar["path"]))
        if jar.get("classMajor") != major:
            jar["classMajor"] = major
            changed = True
    if changed:
        path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")


def extraction_manifest(case: dict[str, Any], refresh: bool) -> Path:
    sha = case["sha"]
    group, artifact = library_coords(case)
    work = WORK_DIR / sha
    manifest_path = work / "extraction.json"
    if manifest_path.is_file() and not refresh:
        repair_manifest(manifest_path)
        return manifest_path

    if work.exists():
        shutil.rmtree(work)
    work.mkdir(parents=True)
    libs = work / "libs"
    libs.mkdir()

    pre_img = f"{IMAGE_REPO}:{sha}-pre"
    brk_img = f"{IMAGE_REPO}:{sha}-breaking"
    pre_meta = image_meta(pre_img)
    brk_meta = image_meta(brk_img)
    project_root = image_working_dir(pre_img)

    pre_name = f"bp-extract-{sha[:12]}-pre-{secrets.token_hex(3)}"
    brk_name = f"bp-extract-{sha[:12]}-brk-{secrets.token_hex(3)}"
    created = []
    try:
        for name, img in ((pre_name, pre_img), (brk_name, brk_img)):
            p = docker("create", "--name", name, "--platform", PLATFORM, img)
            if p.returncode != 0:
                raise Fail(EXIT["EXTRACT"], f"docker create {img} failed: {p.stderr.strip()}")
            created.append(name)

        pre_src_parent = work / "pre"
        pre_src_parent.mkdir()
        copy_out(pre_name, project_root, pre_src_parent / "source")
        copy_out(brk_name, f"{project_root}/pom.xml", work / "breaking-pom.xml")
        copy_m2(pre_name, work / "m2")

        new_target = libs / "new.jar"
        new_version = case["new_version"] or ""
        new_container = (f"{M2_CONTAINER}/"
                         f"{m2_relative(group, artifact, new_version).as_posix()}/"
                         f"{artifact}-{new_version}.jar")
        if not copy_out(brk_name, new_container, new_target, required=False):
            found = find_in_image(brk_img, f"{artifact}-{new_version}.jar")
            if not found:
                raise Fail(EXIT["EXTRACT"],
                           f"new {group}:{artifact} jar {new_version} not found in {brk_img}")
            p = docker("cp", f"{brk_name}:{found[0]}", str(new_target))
            if p.returncode != 0:
                raise Fail(EXIT["EXTRACT"], f"docker cp new jar failed: {p.stderr.strip()}")
    finally:
        for name in created:
            docker("rm", "-f", name)

    pre_root = work / "pre" / "source"
    pruned = prune_generated(pre_root)
    pre_pom = pre_root / "pom.xml"

    old_version = case["old_version"] or ""
    old_home = work / "m2" / Path(*group.split(".")) / artifact
    old_jars = sorted(old_home.glob(f"*/{artifact}-*.jar"))
    exact = [j for j in old_jars if j.name == f"{artifact}-{old_version}.jar"]
    old_candidates = exact or [j for j in old_jars if old_version and old_version in j.name]
    old_jar = old_candidates[0] if old_candidates else (old_jars[0] if old_jars else None)
    if old_jar is None:
        raise Fail(EXIT["EXTRACT"],
                   f"old {group}:{artifact} jar not found in the extracted m2")

    cp = maven_classpath(pre_img, pre_root, project_root, work)
    m2_host = work / "m2"
    host_jars = []
    missing = []
    for entry in cp["container_jars"]:
        mapped = map_container_jar(entry, m2_host)
        if mapped is None:
            missing.append(entry)
        elif not mapped.is_file():
            missing.append(entry)
        else:
            host_jars.append(str(mapped))
    if not host_jars:
        raise Fail(EXIT["EXTRACT"],
                   f"Maven produced no usable classpath jars (log: {cp['log']})")

    library_entry = next((p for p in host_jars if Path(p).name == old_jar.name), None)
    if library_entry is None:
        library_entry = str(old_jar)
        host_jars.insert(0, library_entry)

    main_dirs = source_roots(pre_root, "main")
    test_dirs = source_roots(pre_root, "test")
    if not main_dirs and not test_dirs:
        raise Fail(EXIT["EXTRACT"],
                   f"no src/main/java or src/test/java dirs under {pre_root}")
    main_files = sum(len(list(d.rglob("*.java"))) for d in main_dirs)
    test_files = sum(len(list(d.rglob("*.java"))) for d in test_dirs)
    breaking_pom = work / "breaking-pom.xml"

    changed: list[dict[str, Any]] = []
    pre_deps = cp["container_jars"]
    breaking_deps = maven_dependency_entries(brk_img, project_root, work,
                                             "dependencies-breaking.log")
    changed = changed_artifact_pairs(
        pre_deps, breaking_deps, f"{group}:{artifact}", work / "m2", work, brk_img)
    artifact_ids(changed, artifact)
    if changed:
        print("transitive  " + ", ".join(
            f"{item['coordinate']} {item['old_version']} -> {item['new_version']}"
            for item in changed))

    package_set = set(jar_packages(old_jar)) | set(jar_packages(new_target))
    for item in changed:
        package_set.update(jar_packages(item["old_path"]))
        package_set.update(jar_packages(item["new_path"]))
    library_packages = sorted(package_set)
    if not library_packages:
        raise Fail(EXIT["EXTRACT"],
                   f"no package names in {artifact} jars; cannot scope the scan")

    primary_jar_info = {
        "old": {
            "path": str(old_jar),
            "sha256": sha256_file(old_jar),
            "version": old_version,
            "bytes": old_jar.stat().st_size,
            "classMajor": class_major(old_jar),
        },
        "new": {
            "path": str(new_target),
            "sha256": sha256_file(new_target),
            "version": new_version,
            "bytes": new_target.stat().st_size,
            "classMajor": class_major(new_target),
        },
    }
    artifact_entries = None
    if changed:
        artifact_entries = [{
            "artifact": artifact,
            "coordinate": f"{group}:{artifact}",
            **primary_jar_info,
        }]
        for item in changed:
            artifact_entries.append({
                "artifact": item["artifact_id"],
                "coordinate": item["coordinate"],
                "old": {
                    "path": str(item["old_path"]),
                    "sha256": sha256_file(item["old_path"]),
                    "version": item["old_version"],
                    "bytes": item["old_path"].stat().st_size,
                    "classMajor": class_major(item["old_path"]),
                },
                "new": {
                    "path": str(item["new_path"]),
                    "sha256": sha256_file(item["new_path"]),
                    "version": item["new_version"],
                    "bytes": item["new_path"].stat().st_size,
                    "classMajor": class_major(item["new_path"]),
                },
            })

    manifest = {
        "schemaVersion": 1,
        "case": {
            "sha": sha,
            "project": case["project"],
            "library": case["library"],
            "oldVersion": case["old_version"],
            "newVersion": case["new_version"],
            "javaVersion": str(case["java"] or ""),
            "expectedCategory": case["expected_category"],
        },
        "projectRootContainer": project_root,
        "libraryPackages": library_packages,
        "source": {
            "root": str(pre_root),
            "mainDir": str(main_dirs[0]) if main_dirs else "",
            "testDir": str(test_dirs[0]) if test_dirs else "",
            "mainDirs": [str(d) for d in main_dirs],
            "testDirs": [str(d) for d in test_dirs],
            "mainFiles": main_files,
            "testFiles": test_files,
            "pruned": pruned,
            "prePomSha256": sha256_file(pre_pom) if pre_pom.is_file() else None,
            "breakingPomSha256": sha256_file(breaking_pom) if breaking_pom.is_file() else None,
            "pomChanged": (pre_pom.is_file() and breaking_pom.is_file()
                           and sha256_file(pre_pom) != sha256_file(breaking_pom)),
        },
        "jars": {
            "old": primary_jar_info["old"],
            "new": primary_jar_info["new"],
            **({"artifacts": artifact_entries} if artifact_entries else {}),
        },
        "classpath": {
            "method": cp["method"],
            "log": cp["log"],
            "libraryJar": library_entry,
            "exitCode": cp["exit_code"],
            "jars": host_jars,
            "containerJars": cp["container_jars"],
            "missing": missing,
        },
        "images": {
            "pre": {"ref": pre_img, **pre_meta, "container": pre_name},
            "breaking": {"ref": brk_img, **brk_meta, "container": brk_name},
        },
        "breakingLog": str((ROOT / "logs" / f"{sha}-breaking.log").resolve()),
    }
    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    return manifest_path


# --------------------------------------------------------------------------- analyzer

def build_analyzer(rebuild: bool) -> None:
    if ANALYZER_JAR.is_file() and not rebuild:
        return
    sys.path.insert(0, str(ROOT / "scripts"))
    import bootstrap_maven  # noqa: E402

    mvn = bootstrap_maven.ensure()
    env = dict(os.environ)
    home = java_home()
    if home:
        env["JAVA_HOME"] = home
    print(f"building analyzer (first build downloads dependencies) ...")
    p = run([str(mvn), "-B", "-f", str(ANALYZER_DIR / "pom.xml"), "package"],
            timeout=1800, env=env)
    if p.returncode != 0:
        raise Fail(EXIT["ANALYZER"],
                   "analyzer build failed\n" + p.stdout[-4000:] + p.stderr[-4000:])
    if not ANALYZER_JAR.is_file():
        raise Fail(EXIT["ANALYZER"], f"analyzer jar missing after build: {ANALYZER_JAR}")


def run_analyzer(manifest: Path, out: Path) -> None:
    java = shutil.which("java")
    if not java:
        raise Fail(EXIT["ENVIRONMENT"], "java not found on PATH")
    out.parent.mkdir(parents=True, exist_ok=True)
    p = run([java, "-jar", str(ANALYZER_JAR),
             "--manifest", str(manifest), "--out", str(out)], timeout=1800)
    if p.returncode != 0:
        raise Fail(EXIT["ANALYZER"],
                   "analyzer failed\n" + p.stdout[-4000:] + p.stderr[-4000:])
    print(p.stdout.rstrip())


def validate_schema(report_path: Path) -> None:
    try:
        import jsonschema
    except ImportError:
        raise Fail(EXIT["ENVIRONMENT"],
                   "python package 'jsonschema' is required for report validation")
    schema = json.loads(SCHEMA_PATH.read_text(encoding="utf-8"))
    report = json.loads(report_path.read_text(encoding="utf-8"))
    try:
        jsonschema.validate(report, schema)
    except jsonschema.ValidationError as e:
        where = "/".join(str(p) for p in e.absolute_path)
        raise Fail(EXIT["SCHEMA"], f"report does not match schema at {where}:\n{e.message}")


def check_expectations(sha: str, report_path: Path) -> list[str]:
    exp_file = EXPECT_DIR / f"{sha}-expected.json"
    if not exp_file.is_file():
        return []
    spec = json.loads(exp_file.read_text(encoding="utf-8"))
    report = json.loads(report_path.read_text(encoding="utf-8"))
    uses = report.get("uses", [])
    failures = []
    for req in spec.get("requiredUses", []):
        file = req["file"]
        line = int(req["line"])
        needles = req.get("contains", [])
        match = None
        for u in uses:
            if u["file"] != file or u["line"] != line:
                continue
            haystack = " ".join(str(u.get(k, "")) for k in
                                ("symbol", "code", "declaringType"))
            if all(n in haystack for n in needles):
                match = u
                break
        if match is None:
            failures.append(f"missing required use {file}:{line} containing {needles}")
        elif match.get("status") != "affected" and req.get("requireAffected", True):
            failures.append(f"use {file}:{line} is {match.get('status')}, expected affected")
    return failures


def summarize(case: dict[str, Any], report: dict[str, Any],
              reports_dir: Path = REPORTS_DIR) -> None:
    s = report["summary"]
    cc = report.get("compilerCrosscheck") or {}
    print(f"\nreport    {reports_dir / (case['sha'] + '-analysis.json')}")
    print(f"source    {report['inputs']['source']['mainFiles']} main + "
          f"{report['inputs']['source']['testFiles']} test files")
    print(f"classpath {len(report['inputs']['classpath']['jars'])} jars via "
          f"{report['inputs']['classpath']['method']} "
          f"(exit {report['inputs']['classpath']['exitCode']})")
    print(f"uses      {s['usesTotal']} total, {s['affected']} affected, "
          f"{s['unaffected']} unaffected, {s['unresolvedSymbolsTotal']} unresolved symbols")
    if cc:
        print(f"compiler  {cc['uniqueErrors']} unique errors, {cc['covered']} covered, "
              f"{cc['missed']} without an affected use")
    unresolved = report.get("unresolved", [])
    if unresolved:
        print("unresolved symbols (never dropped):")
        for u in unresolved[:10]:
            where = "library" if u["inLibraryScope"] else "other"
            print(f"  {u['id']} {u['file']}:{u['line']} [{where}] {u['code'][:70]}"
                  f"  -- {u['reason'][:90]}")
        if len(unresolved) > 10:
            print(f"  ... {len(unresolved) - 10} more in the report")


# --------------------------------------------------------------------------- main

def main(argv: list[str] | None = None) -> int:
    for stream in (sys.stdout, sys.stderr):
        try:
            stream.reconfigure(encoding="utf-8", errors="replace")
        except (AttributeError, ValueError):
            pass

    parser = argparse.ArgumentParser(description="Static analysis for one BUMP case.")
    parser.add_argument("case", help="breakingCommit sha, short prefix, or path to .json")
    parser.add_argument("--refresh", action="store_true", help="re-extract from the images")
    parser.add_argument("--rebuild", action="store_true", help="rebuild the analyzer jar")
    parser.add_argument("--no-build", action="store_true", help="fail if the jar is missing")
    parser.add_argument("--reports-dir", default=str(REPORTS_DIR),
                        help="directory for <sha>-analysis.json (default: reports/)")
    args = parser.parse_args(argv)
    reports_dir = Path(args.reports_dir).resolve()

    try:
        case = load_case(resolve_case(args.case))
        sha = case["sha"]
        print(f"case      {sha[:12]}  {case['project']}  {case['library']} "
              f"{case['old_version']} -> {case['new_version']}")
        require_docker()

        print("extracting source, m2 and jars (docker create/cp; no project run) ...")
        manifest = extraction_manifest(case, refresh=args.refresh)

        if args.no_build:
            if not ANALYZER_JAR.is_file():
                raise Fail(EXIT["ANALYZER"], f"analyzer jar missing: {ANALYZER_JAR}")
        else:
            build_analyzer(rebuild=args.rebuild)

        out = reports_dir / f"{sha}-analysis.json"
        run_analyzer(manifest, out)
        validate_schema(out)
        print("schema    ok")

        failures = check_expectations(sha, out)
        if failures:
            print("expect    FAILED")
            for f in failures:
                print("  " + f)
            return EXIT["SCHEMA"]
        if (EXPECT_DIR / f"{sha}-expected.json").is_file():
            print("expect    ok")

        report = json.loads(out.read_text(encoding="utf-8"))
        summarize(case, report, reports_dir)
        return EXIT["OK"]

    except Fail as e:
        print(f"\nERROR: {e}", file=sys.stderr)
        return e.code
    except subprocess.TimeoutExpired as e:
        print(f"\nTIMEOUT: {e}", file=sys.stderr)
        return EXIT["EXTRACT"]
    except KeyboardInterrupt:
        print("\ninterrupted", file=sys.stderr)
        return 130


if __name__ == "__main__":
    sys.exit(main())

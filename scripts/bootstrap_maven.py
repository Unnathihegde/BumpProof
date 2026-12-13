#!/usr/bin/env python3
"""Download a pinned Apache Maven into tools/ (git-ignored) and verify it.

There is no Maven on this machine, and the analyzer needs a normal Java build
with dependencies from Maven Central. We do not put Maven on PATH; every call
uses the absolute path returned by ensure().

The archive is verified against the SHA-512 published next to it. That only
proves the download matches the mirror's file; it is not a signature check.
"""

from __future__ import annotations

import hashlib
import shutil
import sys
import tempfile
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MAVEN_VERSION = "3.9.9"
BASE_URL = f"https://archive.apache.org/dist/maven/maven-3/{MAVEN_VERSION}/binaries"
ZIP_NAME = f"apache-maven-{MAVEN_VERSION}-bin.zip"
DEST = ROOT / "tools" / "maven"
DOWNLOAD_DIR = ROOT / "tools" / "downloads"


def sha512(path: Path) -> str:
    h = hashlib.sha512()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def mvn_path() -> Path:
    name = "mvn.cmd" if sys.platform == "win32" else "mvn"
    return DEST / "bin" / name


def _download(url: str, dest: Path) -> None:
    print(f"  downloading {url}")
    with urllib.request.urlopen(url, timeout=120) as resp, open(dest, "wb") as out:
        shutil.copyfileobj(resp, out)


def ensure(quiet: bool = False) -> Path:
    """Return the mvn executable, downloading Maven once if necessary."""
    mvn = mvn_path()
    if mvn.is_file():
        return mvn

    DOWNLOAD_DIR.mkdir(parents=True, exist_ok=True)
    zip_path = DOWNLOAD_DIR / ZIP_NAME
    sha_path = DOWNLOAD_DIR / (ZIP_NAME + ".sha512")

    if not zip_path.is_file():
        _download(f"{BASE_URL}/{ZIP_NAME}", zip_path)
    if not sha_path.is_file():
        _download(f"{BASE_URL}/{ZIP_NAME}.sha512", sha_path)

    expected = sha_path.read_text(encoding="utf-8").split()[0].strip().lower()
    actual = sha512(zip_path)
    if expected != actual:
        raise SystemExit(f"maven zip checksum mismatch\n  expected {expected}\n  actual   {actual}")

    if not quiet:
        print(f"  maven {MAVEN_VERSION} sha512 ok ({actual[:16]}...)")

    with tempfile.TemporaryDirectory(dir=str(DOWNLOAD_DIR)) as tmp:
        with zipfile.ZipFile(zip_path) as zf:
            zf.extractall(tmp)
        extracted = Path(tmp) / f"apache-maven-{MAVEN_VERSION}"
        if not extracted.is_dir():
            raise SystemExit(f"unexpected zip layout: {extracted}")
        if DEST.exists():
            shutil.rmtree(DEST)
        shutil.move(str(extracted), str(DEST))

    if not mvn.is_file():
        raise SystemExit(f"maven extracted but {mvn} is missing")
    return mvn


def main() -> int:
    mvn = ensure()
    print(mvn)
    return 0


if __name__ == "__main__":
    sys.exit(main())

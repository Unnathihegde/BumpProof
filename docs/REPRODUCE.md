# Reproducing BumpProof results

Run every command from a clean checkout of this repository. Python 3 with
`jsonschema`, Java 11+ (the analyzer targets Java 11), Maven, and Docker with
Linux containers are needed for the commands below.

```text
python -m pip install jsonschema
```

If Maven is not on `PATH` and the pinned distribution is already in
`tools/maven/`, add it for the current shell:

```text
export PATH="$PWD/tools/maven/bin:$PATH"
```

## Unit tests

```text
python -m unittest discover -s tests -v
mvn -B -f analyzer/pom.xml test
```

The Python unit suite runs 38 tests; the analyzer Maven suite runs 41 tests.
The standalone CLI end-to-end suite builds its fixture jars with `javac` and
`jar` in a temporary directory and runs 7 tests:

```text
python -m unittest tests/e2e/test_cli.py -v
```

## Docker example

Build the multi-stage image (Maven/JDK 11 build stage, slim JRE 11 + Python
runtime stage, non-root `bumpproof` user) and run the sample app on the fixture
jars:

```text
docker build -t bumpproof .
python tests/e2e/build_fixtures.py
docker run --rm -v "$PWD:/work" bumpproof \
  --old /work/tests/e2e/sample/build/old-lib.jar \
  --new /work/tests/e2e/sample/build/new-lib.jar \
  --src /work/tests/e2e/sample/app \
  --target-java 11 \
  --out /work/tests/e2e/sample/build/report.json
```

The run prints `changes 4`, `uses 20 total, 11 affected, 9 unaffected, 1
unresolved-symbols`, and writes a report that validates against
`analyzer/schema/analysis.schema.json`. To run the same 7 end-to-end tests
against the built image:

```text
BUMPPROOF_USE_DOCKER=1 BUMPPROOF_DOCKER_IMAGE=bumpproof \
  python -m unittest tests/e2e/test_cli.py -v
```

## Regenerate the v1 metrics from committed reports

The manual verdict scores match the committed `reports/heldout-score.txt`
(27/28 pooled; affected 5/5, unaffected 22/23):

```text
python scripts/heldout_metrics.py score reports/heldout-verdicts.json
```

The v1 `reports/*-analysis.json` files currently in the tree are the documented
post-freeze development reruns, so `sample` on the working tree recomputes
16/43 coverage (28 uses: 24 affected, 4 unaffected, 969 unresolved). It rewrites
`reports/heldout-metrics.json` and `reports/heldout-sample.txt`; restore them
afterwards so the frozen snapshot stays committed:

```text
python scripts/heldout_metrics.py sample
git restore reports/heldout-metrics.json reports/heldout-sample.txt
```

To regenerate the frozen v1 snapshot (3/43 coverage, 28 uses: 5 affected, 23
unaffected, 969 unresolved) from the committed reports at the commit that
recorded that run (`e66703b`) in a temporary worktree:

```text
V1_WORKTREE="${TMPDIR:-/tmp}/bumpproof-v1"
git worktree add --detach "$V1_WORKTREE" e66703b
(cd "$V1_WORKTREE" && python scripts/heldout_metrics.py sample)
(cd "$V1_WORKTREE" && git diff --exit-code -- reports/heldout-metrics.json reports/heldout-sample.txt)
git worktree remove "$V1_WORKTREE"
```

The second subshell exits 0 when the regenerated files are byte-identical to
the recorded ones (ignoring checkout line endings).

## Regenerate the v2 metrics from committed reports

The v2 README numbers are checked directly from the five committed reports:

```text
python scripts/verify_docs_numbers.py
```

Expected lines: `PASS coverage count: 21/43`, `PASS coverage percentage:
48.8%`, and `PASS unresolved count: 2374/2849`.

The same five reports regenerate the per-case and pooled v2 coverage,
unresolved-rate, and in-library-scope metrics:

```text
python - <<'PY'
import json
from pathlib import Path

cases = [
    ("1", "f5a34301592bb62474489de79069d7873ffe070e"),
    ("2", "17778ff224c38fe03999cac8caa1814b68fd0ef2"),
    ("3", "b1a941400d68445d76056ab8833cd6d2e3455954"),
    ("4", "5fcd0c3ad7727850c47602b17530dc355e5bd097"),
    ("5", "d54b56b91c11f21b97d4903143b04b7c1f10c255"),
]

uses = unresolved = in_scope = covered = errors = 0
for number, sha in cases:
    report = json.loads(Path(f"reports/{sha}-analysis.json").read_text(encoding="utf-8"))
    summary = report["summary"]
    crosscheck = report["compilerCrosscheck"]
    total_unresolved = summary["unresolvedSymbolsTotal"]
    scope = sum(1 for entry in report["unresolved"] if entry.get("inLibraryScope"))
    rate = total_unresolved / (summary["usesTotal"] + total_unresolved)
    print(
        f"case {number} {sha[:7]}: uses={summary['usesTotal']} "
        f"affected={summary['affected']} unaffected={summary['unaffected']} "
        f"unresolved={total_unresolved} rate={rate:.4f} "
        f"coverage={crosscheck['covered']}/{crosscheck['uniqueErrors']} "
        f"inLibraryScope={scope}"
    )
    uses += summary["usesTotal"]
    unresolved += total_unresolved
    in_scope += scope
    covered += crosscheck["covered"]
    errors += crosscheck["uniqueErrors"]

print(
    f"pooled: uses={uses} unresolved={unresolved} "
    f"rate={unresolved / (uses + unresolved):.4f} "
    f"coverage={covered}/{errors} ({covered / errors:.1%}) "
    f"inLibraryScope={in_scope} ({in_scope / unresolved:.4f})"
)
PY
```

Expected final line: `pooled: uses=475 unresolved=2374 rate=0.8333
coverage=21/43 (48.8%) inLibraryScope=65 (0.0274)`. The manual verdict sample
(63/63 correct; 43/63 under the strict signature-only reading; AI-adjudicated)
is recorded in `docs/heldout-v2-plan.md` §6.6; it is a human/AI judgement over
the committed reports and has no automatic script.

## Verify freeze hashes

Current release branch (v2 freeze):

```text
git rev-parse HEAD:analyzer/src
# 8610ef99e7f755c0e709846592d46f2e69217650
```

Tagged freezes:

```text
git rev-parse frozen-analyzer-5609f82:analyzer/src
# f9ec4b2d29cd8477baef689ad412ee67ff082bd5
git rev-parse v2-merged:analyzer/src
# 8610ef99e7f755c0e709846592d46f2e69217650
```

`frozen-analyzer-5609f82` is the v1 frozen analyzer tag; `v2-merged` is the v2
frozen analyzer tag (`e84d6e69f01b8a486a70ed8f93470955156e163a`). Both
`git rev-parse` commands must print the hashes above.

## Release hygiene check

```text
python scripts/final_check.py
```

This checks the README v2 numbers, both freeze hashes and the current
`HEAD:analyzer/src`, tracked secrets, local Windows user-profile paths outside
the committed `reports/` evidence, review-key/export files, and tracked files over
5 MB. It prints one `PASS`/`FAIL` line per check and exits non-zero on failure.

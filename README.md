# BumpProof

[![CI](https://github.com/Unnathihegde/BumpProof/actions/workflows/ci.yml/badge.svg)](https://github.com/Unnathihegde/BumpProof/actions/workflows/ci.yml)
[![Coverage](https://img.shields.io/badge/JaCoCo%20line%20coverage-%3E%3D82%25-brightgreen)](analyzer/pom.xml)

BumpProof is a static analyzer that links Java dependency-bump compile errors to the exact API changes in the new jar.

**Before / after (`scoverage-maven-plugin`, `doxia-site-renderer` `1.0` → `1.11.1`):**

```java
// App code that breaks after bumping doxia-site-renderer
SiteRendererSink sink = new SiteRendererSink( context );
```

BumpProof flags the call as `affected` (`U003`) and links it to `C007` (`constructor_removed`: `SiteRendererSink#<init>(RenderingContext)`).

## Quickstart

Build the standalone Docker image and run it on your project with old and new library jars:

```text
docker build -t bumpproof .
docker run --rm -v "$PWD:/data" bumpproof --old /data/old.jar --new /data/new.jar --src /data/app --target-java 11 --out /data/report.json
```

Sample output snippet (from [examples/sample-analysis-report.json](examples/sample-analysis-report.json)):

```json
{
  "apiChanges": [
    {
      "id": "C007",
      "kind": "constructor_removed",
      "oldName": "org.apache.maven.doxia.siterenderer.sink.SiteRendererSink#<init>(RenderingContext)"
    }
  ],
  "uses": [
    {
      "id": "U003",
      "kind": "constructor_call",
      "status": "affected",
      "changes": ["C007"]
    }
  ]
}
```

## How it works

```mermaid
flowchart LR
    A["1. Jar Diff"] --> B["2. Source Scan"] --> C["3. Link"] --> D["4. Verdict"] --> E["5. Compiler Cross-Check"]
```

1. **Jar Diff:** Compares old and new jars with `japicmp` and normalizes API changes.
2. **Source Scan:** Parses `-pre` Java sources with JavaParser and resolves library symbol uses.
3. **Link:** Matches each resolved use to API changes across types, members, hierarchies, and class-file versions.
4. **Verdict:** Marks each use `affected` or `unaffected` with linked change IDs and reasons.
5. **Compiler Cross-Check:** Compares `affected` lines against `-breaking` `javac` errors when a build log is provided.

## Results

<!-- RESULTS -->
Synthetic benchmark (`bench/results/synth.json`, 67 cases) and real BUMP `test` split (`bench/results/real.json`, 4 evaluated / 37 infra-failed of 41 test cases; 0 analyzer failures):

| Benchmark | Tool | Precision | Recall | F1 |
| --- | --- | ---: | ---: | ---: |
| BumpProof-Synth (67 cases) | **BumpProof** | 88.89% | 71.64% | **79.34%** |
| BumpProof-Synth (67 cases) | `import-grep` | 37.07% | 64.18% | 46.99% |
| BumpProof-Synth (67 cases) | `japicmp-names` | 72.60% | 79.10% | 75.71% |
| BUMP `test` split (4 eval / 37 infra-failed) | **BumpProof** | 81.25% | 97.50% | **88.64%** |
| BUMP `test` split (4 eval / 37 infra-failed) | `import-grep` | 7.54% | 73.75% | 13.69% |
| BUMP `test` split (4 eval / 37 infra-failed) | `japicmp-names` | 5.12% | 100.00% | 9.74% |
<!-- /RESULTS -->

Earlier held-out runs scored `6.98%` (round 1) and `48.8%` (round 2) compiler-error coverage ([docs/history.md](docs/history.md)); since then we added class-file version checking, nested-class linking, transitive multi-artifact diffing, static-import attribution, multi-line call-chain line attribution, and Lombok unresolved filtering.

## Limitations

- `affected` means the referenced signature or class-file version changed, not a guarantee that `javac` will reject the line.
- Constructor and method overloads are matched by signature without full overload-applicability simulation.
- Parameter types are erased to simple names, so package-only parameter changes (`javax` → `jakarta`) can be missed on `@Override` methods.
- Generic bound tightening, wildcard return changes, and `superclass_changed` links are not yet modeled.
- Unresolved JavaParser nodes (e.g., fluent generic chains and FQN edge cases) remain in `unresolved` rather than being guessed; see [docs/limitations.md](docs/limitations.md).

## Development

```text
mvn -B -f analyzer/pom.xml test
python -m pytest
ruff check .
python scripts/bench_synth.py
python scripts/render_results.py --check
```

See [CONTRIBUTING.md](CONTRIBUTING.md) for setup and pull-request guidelines.

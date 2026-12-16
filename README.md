![CI](https://github.com/Unnathihegde/BumpProof/actions/workflows/ci.yml/badge.svg)

# BumpProof

Evaluation results: see docs/heldout-evaluation.md

BumpProof statically analyzes one BUMP benchmark case: a project that was bumped
to a new version of a Java library and whose build then fails to compile. For a
given case it reports **which places in the `-pre` source use the old library,
and which API change in the new jar can break each of them**
(`docs/analysis-schema.md:7-8`). It does this without running the project under
analysis: the driver extracts source, the Maven repository and the old/new jars
from the benchmark images, asks Maven offline for the real test classpath, then
runs a Java analyzer over the `-pre` sources
(`scripts/analyze.py:4-19`).

The report is machine-readable JSON validated against
`analyzer/schema/analysis.schema.json` (`docs/analysis-schema.md:3-5`;
`scripts/analyze.py:591-603`). See [Limitations](docs/limitations.md) for what
`affected`, unresolved entries, and coverage misses do and do not mean.

## Status

v1 held-out coverage is **3/43 (7%)** on 4 evaluable cases. The post-freeze
fixes (class-file version check and nested-class linking) raise coverage to
**16/43** on those same cases; those are tuned development results, not
held-out evidence.

The v2 held-out run on **5 fresh cases** reports **21/43 (48.8%)** compiler
coverage, **2374/2849** pooled unresolved, and **63/63** manual verdicts
correct. Under a strict signature-only reading the manual sample is **43/63**.
The run produced **47 class-version flags with no false positives**. Results and
every miss are in [`docs/heldout-v2-plan.md`](docs/heldout-v2-plan.md) §6.

Caveats: the 63 verdicts were judged by an AI agent, not independent human
reviewers; 20 of the affected verdicts depend on the Java toolchain not reading
class-file version 61 (they are not removed or changed signatures); case 1 has
20 of the 22 misses because the bump also updates transitive `spring-context`,
which the analyzer does not diff; and v2 is a different population from v1
(3/43), so this is not a like-for-like comparison.

## Worked example

A small example of the linker's constructor rule is the `JedisPool` case recorded
in `docs/evaluation-log.md:62-99` and tested in
`analyzer/src/test/java/bumpproof/analyzer/LinkerTest.java:156-177`.

Suppose the old jar contains a constructor `redis.clients.jedis.util.Pool#<init>()`,
that constructor is removed in the new jar, and the `-pre` project has:

```java
// -pre project source
new redis.clients.jedis.JedisPool();
```

The new jar still declares `JedisPool#<init>()`. The pipeline produces:

| Stage | Relevant result |
|---|---|
| API diff | `constructor_removed` for `redis.clients.jedis.util.Pool#<init>()` (`JarDiff.java:109-120`) |
| Source scan | `constructor_call` for `redis.clients.jedis.JedisPool#<init>()` (`SourceScan.java:143-158`) |
| Linker | `unaffected`, with no linked changes: a constructor call is matched only against removed constructors declared on the class being constructed, and constructors are not inherited (`Linker.java:134-145`) |

If instead `JedisPool#<init>()` itself were removed, the same call would be
marked `affected` and linked to that removal
(`LinkerTest.java:169-177`). Explicit and implicit `super(...)` calls are also
`constructor_call` uses, but they are checked only against the direct parent
(`docs/analysis-schema.md:107-116`).

## How to run it

Exact reproduction commands for tests, Docker, metrics, and freeze hashes are
in [docs/REPRODUCE.md](docs/REPRODUCE.md).

### Prerequisites

- Python 3, with the `jsonschema` package available for report validation
  (`scripts/analyze.py:591-598`).
- Java on `PATH` (`scripts/analyze.py:578-584`; `scripts/analyze.py:90-113`).
- Docker running Linux containers (`scripts/analyze.py:215-225`). The case's
  `-pre` and `-breaking` images must be present locally, e.g.
  `ghcr.io/chains-project/breaking-updates:<sha>-pre` and
  `ghcr.io/chains-project/breaking-updates:<sha>-breaking`
  (`scripts/analyze.py:59`; `scripts/analyze.py:228-235`;
  `scripts/analyze.py:405-406`). Pull them with `docker pull`.
- Maven does not need to be on `PATH`: the analyzer build bootstraps a pinned
  Maven distribution into `tools/maven/` and verifies its SHA-512
  (`scripts/bootstrap_maven.py:1-11`; `scripts/bootstrap_maven.py:23-27`;
  `scripts/bootstrap_maven.py:49-84`). The analyzer is built with Java 11
  (`analyzer/pom.xml:12-15`).

### Analyze a case

From the repository root:

```text
python scripts/analyze.py <sha> [--refresh] [--rebuild] [--no-build]
```

`<sha>` is a breaking-commit SHA, a short prefix, or a path to a case JSON file
(`scripts/analyze.py:144-157`; `scripts/analyze.py:668-673`). `--refresh`
re-extracts from the images, `--rebuild` rebuilds the analyzer jar, and
`--no-build` fails if the jar is missing (`scripts/analyze.py:670-672`). The
driver writes `work/<sha>/extraction.json` and
`reports/<sha>-analysis.json`, validates the report against the schema, checks
required uses when `tests/analysis/<sha>-expected.json` exists, and prints a
summary (`scripts/analyze.py:390-552`; `scripts/analyze.py:691-706`).

Exit codes are `0` (report written, schema valid, expectations met), `2`
(extraction failed), `3` (analyzer failed or produced no report), `4`
(schema-invalid or expectation failed), and `64` (usage/environment problem)
(`scripts/analyze.py:21-27`).

### Reproduce the benchmark break (optional)

```text
python scripts/run_case.py list --category COMPILATION_FAILURE
python scripts/run_case.py run <sha-or-path>
```

`run_case.py` runs the two benchmark images in Docker with `--network none`,
parses Maven output for `BUILD SUCCESS`/`BUILD FAILURE` rather than trusting the
container exit code, and classifies the result (`scripts/run_case.py:1-33`;
`scripts/run_case.py:223-262`; `scripts/run_case.py:342-364`). It writes
`logs/<sha>-{pre,breaking}.log` and `reports/<sha>.json`
(`scripts/run_case.py:223-262`; `scripts/run_case.py:549-552`).

### Held-out evaluation helpers

```text
python scripts/heldout_metrics.py sample
python scripts/heldout_metrics.py score <verdicts.json>
```

`sample` reads the pre-registered case reports, computes the automatic metrics,
draws the stratified manual sample, and writes `reports/heldout-metrics.json`
and `reports/heldout-sample.txt`; `score` reads adjudication verdicts and
reports pooled precision with Wilson 95% confidence intervals
(`scripts/heldout_metrics.py:4-13`; `scripts/heldout_metrics.py:51-155`;
`scripts/heldout_metrics.py:158-167`). These commands write results, so they
should not be run while a frozen evaluation run is in progress.

## Run with Docker

The image is built in two stages: Maven on Java 11 builds the analyzer jar,
then a slim JRE 11 + Python runtime runs the standalone `bumpproof_cli.py`
wrapper as a non-root user.

```text
docker build -t bumpproof .
```

Build the tiny end-to-end fixtures (the jars are generated by `javac` and `jar`,
not committed) and analyze the sample app:

```text
python tests/e2e/build_fixtures.py
docker run --rm -v "$PWD:/work" bumpproof \
  --old /work/tests/e2e/sample/build/old-lib.jar \
  --new /work/tests/e2e/sample/build/new-lib.jar \
  --src /work/tests/e2e/sample/app \
  --target-java 11 \
  --out /work/tests/e2e/sample/build/report.json
```

The wrapper accepts `--old <old.jar> --new <new.jar> --src <source dir>
--target-java <N> --out <report.json>` and calls the existing analyzer jar
without editing any existing analysis script. It creates the manifest for
standalone inputs, runs the analyzer, and writes a report that validates
against `analyzer/schema/analysis.schema.json`.

Run the end-to-end tests against the local wrapper, or against the built image:

```text
python -m unittest tests/e2e/test_cli.py -v
BUMPPROOF_USE_DOCKER=1 BUMPPROOF_DOCKER_IMAGE=bumpproof \
  python -m unittest tests/e2e/test_cli.py -v
```

On Linux, if the bind-mounted output directory is not writable by UID 1000,
add `--user "$(id -u):$(id -g)"` after `docker run --rm`. A missing input jar
or source directory exits non-zero with a plain `error:` message rather than a
Python stack trace.

Example CI job for a dependency-bump pull request (adjust the jar-building
step to your project):

```yaml
name: BumpProof on dependency bump
on: pull_request
jobs:
  analyze:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: "17"
      - name: Build old and new library jars
        run: |
          # Produce old-lib.jar (previous release) and new-lib.jar (this bump).
          mvn -q -DskipTests package
          cp target/your-library-*.jar new-lib.jar
      - name: Build BumpProof image
        run: docker build -t bumpproof https://github.com/Unnathihegde/BumpProof.git#main
      - name: Analyze
        run: |
          docker run --rm -v "$PWD:/work" bumpproof \
            --old /work/old-lib.jar --new /work/new-lib.jar \
            --src /work --target-java 11 --out /work/bumpproof-report.json
      - uses: actions/upload-artifact@v4
        with:
          name: bumpproof-report
          path: bumpproof-report.json
```

## Architecture

The analyzer entry point runs the stages in this order: jar diff, source scan,
linking, then report assembly and compiler cross-check
(`analyzer/src/main/java/bumpproof/analyzer/AnalyzerMain.java:60-198`).

### 1. Inputs and extraction

`scripts/analyze.py` creates containers from the `-pre` and `-breaking` images
and copies out the project source, the `~/.m2` repository, and the old/new
library jars using `docker create` and `docker cp`; it then obtains the project's
real test classpath by running Maven inside a `--network none` container
(`mvn -o -B -X test-compile`, with a `dependency:build-classpath` fallback)
(`scripts/analyze.py:4-13`; `scripts/analyze.py:390-552`). Container jar paths
are mapped onto the extracted host `m2` copy, and missing entries are recorded
as warnings (`scripts/analyze.py:458-477`; `docs/analysis-schema.md:38-44`). The
scan scope is the package set read from the entries of the old and new library
jars, not the Maven group id (`scripts/analyze.py:488-491`;
`docs/analysis-schema.md:69-76`).

### 2. API diff

`JarDiff.compare` uses japicmp (`analyzer/pom.xml:18-22`) to compare the old and
new jars, excluding the updated library's own jars from the comparison
classpath so the old jar cannot satisfy references while the new side is
analyzed (`analyzer/src/main/java/bumpproof/analyzer/JarDiff.java:35-59`). The
diff is normalized into `apiChanges` records with kinds such as
`class_removed`, `interface_removed`, `superclass_changed`, `method_removed`,
`constructor_removed`, `return_type_changed`, `parameter_type_changed`,
`field_removed`, and lower-case japicmp compatibility-change names
(`analyzer/src/main/java/bumpproof/analyzer/JarDiff.java:67-141`;
`analyzer/src/main/java/bumpproof/analyzer/JarDiff.java:145-199`;
`docs/analysis-schema.md:46-59`). Parameter types are canonicalized to simple
names so bytecode and source signatures can be compared
(`docs/analysis-schema.md:61-64`). Renames are not inferred: a removed type and
an added type are separate changes (`docs/analysis-schema.md:66-67`).

### 3. Source scan

`ScanSolver` builds a JavaParser solver from the JDK reflection solver, a
package-narrow solver for the JDK's `com.sun.net.httpserver` package, the
project's main and test source roots, and every jar on the classpath
(`analyzer/src/main/java/bumpproof/analyzer/ScanSolver.java:18-39`;
`analyzer/src/main/java/bumpproof/analyzer/JdkHttpServerTypeSolver.java`). It
deliberately does not expose the analyzer's own classpath to the scanned project
(`docs/evaluation-log.md:153-162`).

`SourceScan` parses the `-pre` main and test sources and emits a `uses` entry
for every resolved symbol whose declaring type's package is in the old/new
library jars. Use kinds are `import`, `type_reference`, `extends`, `implements`,
`annotation`, `method_call`, `constructor_call`, `field_access`, `override`,
and `inherited_implementation` (`docs/analysis-schema.md:69-116`;
`analyzer/src/main/java/bumpproof/analyzer/SourceScan.java:101-180`). Every node
that fails symbol resolution is recorded in the separate `unresolved` array with
file, line, column, kind, code, reason, and whether it is in library scope;
entries are never dropped (`docs/analysis-schema.md:146-151`;
`analyzer/src/main/java/bumpproof/analyzer/SourceScan.java:112-124`).

### 4. Linker

`Linker` indexes the normalized API changes by removed type, removed interface,
removed member/constructor signature, changed return/parameter type, and
removed field. It is given hierarchy probes for both the old and new jars
(`analyzer/src/main/java/bumpproof/analyzer/Linker.java:24-54`;
`analyzer/src/main/java/bumpproof/analyzer/AnalyzerMain.java:97-102`). Each use
gets either `affected` with one or more API-change ids, or `unaffected` with a
reason (`analyzer/src/main/java/bumpproof/analyzer/Linker.java:56-79`;
`docs/analysis-schema.md:88-96`).

The linking rules are documented in `docs/analysis-schema.md:118-144` and
implemented in `Linker.java`:

- A type use is affected if the type was removed; `implements` is also affected
  if the interface was removed (`Linker.java:81-98`).
- A member use is affected if its declaring type or receiver type was removed
  (`Linker.java:109-121`).
- A removed signature is affected unless the member is still reachable in the
  new jar hierarchy; a different return type on the replacement is affected
  (`Linker.java:134-168`). Return-type and parameter-type changes are affected
  (`Linker.java:170-180`).
- `inherited_implementation` and `override` uses handle project implementations
  that rely on an old library supertype/interface (`Linker.java:122-132`;
  `Linker.java:184-207`).
- Constructors are matched only against constructors declared on the class
  being constructed, not inherited constructors (`Linker.java:134-145`).

### 5. Verdict and compiler cross-check

After linking, uses and unresolved entries are sorted and assigned stable ids
(`U###`, `X###`), the summary is computed, and the report is written
(`analyzer/src/main/java/bumpproof/analyzer/AnalyzerMain.java:104-198`). The
report also contains a `compilerCrosscheck`: the unique `[ERROR]
file.java:[line,col]` diagnostics from `logs/<sha>-breaking.log` (duplicate
Maven summary lines collapsed) are marked covered only when an **affected** use
exists at the same file and line, with the linked use ids
(`analyzer/src/main/java/bumpproof/analyzer/CompilerCrosscheck.java:27-107`;
`docs/analysis-schema.md:153-174`). A miss records whether the line had only
unresolved nodes, had uses but none affected, or had no library-resolved use
(`CompilerCrosscheck.java:89-108`). This is a one-directional recall/coverage
check, not a precision metric, and it does not redefine `affected` as "fails to
compile" (`docs/analysis-schema.md:88-96`; `docs/analysis-schema.md:158-174`).

## Evaluation

The held-out evaluation was pre-registered before any held-out analyzer output
was seen (`docs/heldout-evaluation.md:1-5`).

### Frozen analyzer and held-out cases

- The analyzer is frozen at commit
  `5609f820ff12e32b07eecd98cf58dcc104e71a95` (`5609f82`). The `analyzer/src`
  tree at that commit is
  `f9ec4b2d29cd8477baef689ad412ee67ff082bd5`. No file under `analyzer/` may
  change during the held-out run (`docs/heldout-evaluation.md:7-25`;
  `docs/evaluation-log.md:190-198`).
- Cases were selected from the BUMP benchmark using only case metadata and
  image availability, never analyzer output, compiler logs, unresolved lists, or
  known limitations. Eligibility requires `COMPILATION_FAILURE`, a `JAR`
  updated dependency, a major/minor/patch bump, exclusion of previously opened
  cases, and existing `-pre` and `-breaking` GHCR images
  (`docs/heldout-evaluation.md:27-47`). Eligible cases are ranked by SHA-256 of
  the breaking commit, with a diversity rule over dependency coordinates and
  project organisation; the frozen primary and backup case lists are in
  `docs/heldout-evaluation.md:49-79`.

### Metrics

The pre-registered metrics are defined in `docs/heldout-evaluation.md:81-140`:

1. **Compiler-error coverage (primary).** From the `-breaking` compiler log,
   take unique compiler errors. An error is *covered* when the report has at
   least one affected use in the error's file and on the error's line. Report
   `covered / uniqueErrors` per case, every miss with file:line and a cause
   classification (resolver gap, linking/override gap, extraction gap, or
   other), and the micro-average `Σcovered / ΣuniqueErrors`. This measures
   recall against the compiler, not precision
   (`docs/heldout-evaluation.md:86-98`).
2. **Unresolved count relative to total uses.** Report `usesTotal`,
   `unresolvedSymbolsTotal`, and
   `unresolvedRate = unresolvedSymbolsTotal / (usesTotal + unresolvedSymbolsTotal)`
   per case and pooled across cases, with unresolved entries grouped by cause.
   Unresolved entries are never dropped (`docs/heldout-evaluation.md:100-110`;
   `docs/analysis-schema.md:146-151`).
3. **Manual verdict sample (precision).** The population is all `uses` in the
   case reports, split by `status` (`affected` / `unaffected`). Sample up to 10
   affected and 10 unaffected uses per case, drawing with a single
   `random.Random(20261214)` in fixed case and report order, and record the seed,
   drawn ids, and actual sample size per stratum. Adjudicate with `javap` on the
   extracted old and new jars plus the source line. An `affected` verdict is
   correct iff the targeted member/type is absent from the new jar or its old
   signature is not source-compatible with the new one; `unaffected` is correct
   iff the member/type is present and source-compatible; anything ambiguous or
   unverifiable counts as incorrect. Report correct/total per status per case,
   pooled proportions, and Wilson 95% confidence intervals
   (`docs/heldout-evaluation.md:112-134`;
   `scripts/heldout_metrics.py:41-48`).
4. **Secondary, descriptive only.** Uses, affected, unaffected, API-change
   count, unresolved-by-cause, schema validation, and runtime per case. No
   pass/fail threshold is set in advance (`docs/heldout-evaluation.md:136-140`).

### Results

Four of the seven pre-registered cases were evaluable; the two failing primary
cases and backup 7 failed for environment/eligibility reasons, not analyzer
verdicts, and the pre-registered backup `5b90` filled the fourth slot
(`docs/heldout-evaluation.md` §6).

| Case (see `docs/heldout-evaluation.md` §2) | Covered / unique errors | Unresolved / (uses + unresolved) | Manual affected correct | Manual unaffected correct |
|---|---|---|---|---|
| Primary 1 (`8502e85f…`, nem) | not evaluable | not evaluable | not evaluable | not evaluable |
| Primary 2 (`249c3b39…`, polyglot-maven) | not evaluable | not evaluable | not evaluable | not evaluable |
| Primary 3 (`115827c6…`, dropwizard-pac4j) | 3/6 | 10/15 (66.67%) | 4/4 | 0/1 |
| Primary 4 (`c7c9590a…`, scoverage-maven-plugin) | 0/3 | 5/9 (55.56%) | 1/1 | 3/3 |
| Primary 5 (`8e1f0f08…`, jooq-meta-postgres-flyway) | 0/30 | 1/11 (9.09%) | — | 10/10 |
| Backup 6 (`5b90c67e…`, LPVS) | 0/4 | 953/962 (99.06%) | — | 9/9 |
| Backup 7 (`abe29340…`, IDS-Messaging-Services) | not evaluable | not evaluable | not evaluable | not evaluable |
| **Pooled (4 evaluable)** | **3/43 (6.98%)** | **969/997 (97.19%)** | **5/5** | **22/23** |

- Compiler-error coverage is **3/43 (6.98%)**. **34 of 40 misses** are the
  Java 17 vs Java 11 class-file version blind spot in `8e1f` and `5b90`; the
  other six are out-of-scope transitive-package errors in `c7c959` (3) and
  `115827` (3, including one linking gap at `J2EHelper.java:80`). Every missed
  error and its classification is listed in `docs/heldout-evaluation.md` §7.
- The pooled unresolved rate is **969/997 (97.19%)**, dominated by LPVS
  (`5b90`, 953 unresolved, mostly Lombok-generated members). Unresolved entries
  grouped by cause are in `docs/heldout-evaluation.md` §8.
- The manual sample contained all 28 uses (seed `20261214`). Manual verdicts
  were judged by an AI agent using `javap` on the extracted old and new jars
  plus the source line. There is one false negative: `115827` `U004`, a
  nested-class type reference `javax.servlet.FilterRegistration.Dynamic` that is
  absent from the new jar but was not linked to
  `javax.servlet.FilterRegistration$Dynamic`. Manual precision is **27/28**
  (96.4%, Wilson 95% CI [82.3%, 99.4%]): affected 5/5 (100%, [56.6%, 100%]) and
  unaffected 22/23 (95.7%, [79.0%, 99.2%]). This precision figure comes with the
  caveat that the 19 unaffected verdicts in `8e1f` (10) and `5b90` (9) would be
  incorrect if "source-compatible" meant "compiles under Java 11".
- Secondary descriptive metrics: 694 API changes across the four evaluated
  cases (162, 57, 193 and 282), analyzer runtimes 87 s, 59 s, 33 s and 93 s, and
  schema validation `ok` for all four reports
  (`docs/heldout-evaluation.md` §§7, 9–10).

## Limitations and what this tool cannot do

See [docs/limitations.md](docs/limitations.md) for the detailed v1 analysis.
The main limits apply to both the benchmark driver and the standalone CLI:

- **Signature-level verdicts, not compiler proofs.** `affected` means the old
  type or signature was removed or changed under the linking rules; it is not
  a guarantee that `javac` rejects the line. Conversely, an unaffected verdict
  does not prove source compatibility, and the constructor-overload rule can
  miss an ambiguous override.
- **Unresolved symbols are reported separately.** Nodes the scanner cannot
  resolve go into `unresolved` and are not classified as affected or
  unaffected. They are not silently treated as safe; the v2 unresolved rate is
  2374/2849, and they include parser, Mockito, and generic-type gaps.
- **Artifacts outside the bump are not diffed.** The analyzer now diffs every
  old/new artifact pair reported for a bump, including transitive artifacts
  updated in the same bump (development results only). Libraries the bump does
  not update remain out of scope, because the analyzer does not walk a full
  dependency tree. The 20 of the 22 v2 coverage misses from case 1's transitive
  `spring-context` update belong to the unchanged v2 measurement.
- **Lombok and other generated members are invisible.** Annotation-generated
  members such as Lombok `@Slf4j` loggers are absent from the source AST and
  jar diff, so uses of them become unresolved entries rather than verdicts.
- **Single-artifact diff is superseded for bumped transitive artifacts
  (development).** The analyzer compares the old/new jar pairs reported for the
  bump, so transitive artifacts updated in the same bump are now diffed too.
  This is a development result only: the v2 held-out run predates it and its
  21/43 (48.8%) compiler coverage is unchanged. The analyzer still does not walk
  a full dependency tree, infer renames, or simulate full Java overload
  resolution.

## Credits

Benchmark case data in `data/benchmark` comes from BUMP under the MIT license (`data/LICENSE-BUMP`). Developed with AI coding assistance.

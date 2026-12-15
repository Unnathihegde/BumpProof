# Held-out evaluation — pre-registration

Status: **completed, see section 6 onward.** This document fixes the analyzer
version, the cases, and the metrics *before* any held-out case is analyzed.
Nothing here was written after seeing held-out analyzer output.

## 1. Frozen analyzer version

The frozen analyzer is commit **`5609f820ff12e32b07eecd98cf58dcc104e71a95`**
(short `5609f82`, "Resolve JDK com.sun.net.httpserver types in the scan
(Group A)").

| Artifact | Git object |
|---|---|
| `analyzer/` tree at that commit | `c184b40f6f23709a39992f3f8581d89eed240084` |
| `analyzer/src` tree | `f9ec4b2d29cd8477baef689ad412ee67ff082bd5` |
| `AnalyzerMain.java` blob | `f73d3d37ed60359d210878ef89b7ac6cc01f22d5` |
| `JdkHttpServerTypeSolver.java` blob | `0bed42597a0bb1187e7422a771086fa96eee6c3a` |
| `ScanSolver.java` blob | `221b95acda7d0e9b9ea9e04f80a8a31cd04ec874` |

Freeze rule: from the start of the held-out run, no file under `analyzer/` may
change. Documentation, notes, reports and logs may still be committed. If the
`analyzer/src` tree at run time differs from
`f9ec4b2d29cd8477baef689ad412ee67ff082bd5`, the run is invalid and must be
restarted on the frozen tree.

## 2. Case selection rule

Cases were chosen from the 571 BUMP case files in `data/benchmark/` using only
case metadata and image availability. **No analyzer output, compiler log,
unresolved list, or known limitation was consulted for selection.**

Eligibility, fixed before ranking:

1. `failureCategory == "COMPILATION_FAILURE"` — the analyzer targets compile
   breaks.
2. `updatedDependency.updatedFileType == "JAR"` — the analyzer diffs jars.
3. `updatedDependency.versionUpdateType` is `major`, `minor`, or `patch` — a
   real version bump, not `other`.
4. The commit is not one of the seven already opened in this study:
   `ea03`, `0e8625`, `38c99`, `2dfaa`, `4aab`, `b5b646`, `f714a`. The last two
   were opened and rejected as offline-unusable, so they are not held out.
5. Both `-pre` and `-breaking` GHCR images exist. Verified with
   `docker manifest inspect` (anonymous) before ranking; no image was pulled or
   run.

This leaves **173 eligible cases**, all Java 11.

Ranking is **SHA-256 of `breakingCommit` (hex, ascending)**. A hash of the
commit id is deterministic, reproducible, and unrelated to analyzer behavior.

Diversity rule applied in rank order: a candidate is skipped if its updated
dependency `groupID:artifactID` or its `projectOrganisation` already appears in
the chosen set. This avoids five variants of the same upgrade and keeps the
pooled sample from being one project's edge case.

Result: the first five eligible, diverse, image-backed cases in hash order,
plus two pre-registered backups (ranks 6–7) used **only** if a primary case is
environment-unusable. Backups are never substituted for analyzer results.

### Primary cases (run in this order)

| # | Rank (SHA-256 prefix) | Breaking commit | Project | Updated library | Version | Type |
|---|---|---|---|---|---|---|
| 1 | `011211b24c8b` | `8502e85f9ee2ff90ce96b47b5904f011e81e8bb8` | nem | `org.flywaydb:flyway-core` | 3.2.1 → 9.20.1 | major |
| 2 | `01dd0d9ba45c` | `249c3b394540fde4fcb72f66172af5e02b9c637e` | polyglot-maven | `org.yaml:snakeyaml` | 1.17 → 1.31 | minor |
| 3 | `050c2288d3c5` | `115827c6675f532a4d33751d1a0c0ba394bbd304` | dropwizard-pac4j | `jakarta.servlet:jakarta.servlet-api` | 4.0.4 → 6.0.0 | major |
| 4 | `055f6c4dc43e` | `c7c9590a206d4fb77dd05b9df391d888e6181667` | scoverage-maven-plugin | `org.apache.maven.doxia:doxia-site-renderer` | 1.0 → 1.11.1 | minor |
| 5 | `085878f53326` | `8e1f0f08eef839903067c7c11432117c4897d0cd` | jooq-meta-postgres-flyway | `org.jooq:jooq-meta` | 3.16.6 → 3.17.0 | minor |

### Pre-registered backups (environment failure only)

| # | Rank (SHA-256 prefix) | Breaking commit | Project | Updated library | Version | Type |
|---|---|---|---|---|---|---|
| 6 | `0898250ebb83` | `5b90c67ef2d2ebb296534ea2ce8d8955cf6854c7` | LPVS | `org.springframework:spring-core` | 5.3.27 → 6.0.10 | major |
| 7 | `097c4319572b` | `abe29340c60b0bfe93b13b638838163cf355eb03` | IDS-Messaging-Services | `org.springframework.boot:spring-boot-starter` | 2.7.5 → 3.0.6 | major |

The list above is frozen. It will not be reordered, extended or filtered after
results are seen.

## 3. Metrics (defined before running)

Run command per case: `python scripts/analyze.py <sha> --rebuild`, after
pulling the two images for that case. Record wall-clock time and exit code.

### 3.1 Compiler-error coverage (primary)

From the `-breaking` compiler log, take the unique compiler errors (the same
`uniqueErrors` set the report already cross-checks). An error counts as
**covered** when the report has at least one affected use in the error's file
and on the error's line.

Report per case: `covered / uniqueErrors`, plus every miss with file:line and a
classification chosen from: resolver gap, linking/override gap, extraction gap,
or other. Also report the micro-average `Σcovered / ΣuniqueErrors`.

This measures recall against the compiler. It does not measure precision; that
is metric 3.

### 3.2 Unresolved count relative to total uses

The report keeps uses and unresolved symbols as disjoint outcomes of candidate
sites. Report per case:

- `usesTotal`, `unresolvedSymbolsTotal`;
- `unresolvedRate = unresolvedSymbolsTotal / (usesTotal + unresolvedSymbolsTotal)`.

Also report the pooled rate `Σunresolved / (Σuses + Σunresolved)` across the five
cases. Unresolved entries are never dropped, so this is a lower-bound-visible
measure of blind spots. List unresolved entries grouped by cause.

### 3.3 Manual verdict sample (precision)

Population: all `uses` in the five reports, split by `status`
(`affected` / `unaffected`).

Sampling: **stratified by status within each case**, up to **10 affected and
10 unaffected per case**; if a case has at most 10 in a stratum, take all of
them. Draw with a single Python `random.Random(20261214)`, processing cases in
the fixed order of section 2 and, within a case, uses in report order. Record
the seed, the drawn ids (`U###`), and the actual sample size per stratum.

Adjudication, using `javap` on the extracted old and new jars plus the source
line:

- **affected is correct** iff the use targets a member/type that is absent from
  the new jar, or whose old signature is not source-compatible with the new one.
- **unaffected is correct** iff the use targets a member/type still present and
  source-compatible in the new jar.
- Anything ambiguous or unverifiable counts as **incorrect** (conservative).

Report correct/total per status per case, pooled per status, and a Wilson 95%
confidence interval for each pooled proportion. Report the actual sample size;
do not silently top up a short stratum.

### 3.4 Secondary, descriptive only

Uses, affected, unaffected, API-change count, unresolved-by-cause, schema
validation, and runtime per case. No pass/fail threshold is set in advance;
results are reported descriptively and any threshold would be post hoc.

## 4. Run protocol

1. Confirm `git rev-parse 5609f82:analyzer/src` equals
   `f9ec4b2d29cd8477baef689ad412ee67ff082bd5`.
2. `docker pull` both images for case 1, run it, then repeat for cases 2–5.
3. No analyzer edit, rebuild flag change, or scope/tuning change during the
   run. `--rebuild` only rebuilds the frozen jar.
4. If a case cannot be extracted or its `-pre` build cannot produce a classpath
   offline (environment cause), mark it **not evaluable**, record the evidence,
   and move to the next pre-registered backup. Never substitute because of an
   analyzer result.
5. Record every failure as a result. Do not fix anything until the run is
   complete and reported.
6. Commit reports, logs and a results section here after the run.

## 5. What is verified vs assumed

Verified now: the frozen commit and trees; the 173-case eligibility count; the
five primary and two backup image pairs exist; the five primaries have no prior
reference outside `data/benchmark/`; all five are Java 11
`COMPILATION_FAILURE` JAR bumps.

Assumed: the GHCR images are pullable and their offline `-pre` builds behave
like the ones already used; the benchmark metadata accurately describes each
case. These are tested by the run itself and recorded if they fail.

---

# Results (run completed 2026-12-15)

Sections 1–5 above are unchanged pre-registration text. This section is the
outcome. No file under `analyzer/` was edited during or after the run.

## 6. Execution and evaluable set

Frozen tree check: `git rev-parse 5609f82:analyzer/src` was
`f9ec4b2d29cd8477baef689ad412ee67ff082bd5` before and after every batch.

### Deviations that happened during execution

1. **Host restart.** The server restarted while primary case 5 was running.
   That attempt produced no report. Case 5 was re-run from scratch on the same
   frozen jar.
2. **Docker daemon down after restart.** A retry before starting Docker
   Desktop returned exit 64 ("Docker not reachable") for three cases in about a
   second. Those were harness environment errors, not case results; the same
   runner was re-executed after Docker was back.
3. **`-breaking` logs did not pre-exist for the new cases.** The first static
   analyses showed `compilerCrosscheck = 0/0` because
   `logs/<sha>-breaking.log` was absent. After the static analysis finished and
   without changing the analyzer, the benchmark reproduction was run for the
   four evaluable cases:
   `python scripts/run_case.py run <sha> --no-pull --no-note`.
   All four reported `REPRODUCED_COMPILE_FAILURE`. The reports were then
   regenerated with `python scripts/analyze.py <sha> --rebuild` so the
   crosscheck could read the logs. Snapshot comparison showed that only
   `generatedAt` and `compilerCrosscheck` changed; `uses`, `unresolved`,
   `apiChanges` and `summary` were byte-identical.
4. **Only 4 of the planned cases were evaluable.** Three failed for reasons
   unrelated to analyzer verdicts. The pre-registered backup `5b90` filled the
   fourth slot; no other substitution was made.

| Slot | Breaking commit | Project | Status | Reason if not evaluable |
|---|---|---|---|---|
| Primary 1 | `8502e85f…` | nem | **not evaluable** | `docker cp /nem` failed: `symlinkat _symbol/jenkins source\jenkins: A required privilege is not held by the client` (Windows symlink privilege) |
| Primary 2 | `249c3b39…` | polyglot-maven | **not evaluable** | Offline Maven could not build the classpath: `No plugin found for prefix 'dependency'`; no usable classpath jars |
| Primary 3 | `115827c6…` | dropwizard-pac4j | evaluated | |
| Primary 4 | `c7c9590a…` | scoverage-maven-plugin | evaluated | |
| Primary 5 | `8e1f0f08…` | jooq-meta-postgres-flyway | evaluated | |
| Backup 6 | `5b90c67e…` | LPVS | evaluated | |
| Backup 7 | `abe29340…` | IDS-Messaging-Services | **not evaluable** | `no package names in spring-boot-starter jars; cannot scope the scan` (the updated artifact is an empty starter jar) |

Both failing primaries are environment/eligibility failures, not evidence about
analyzer precision or recall. Backup 7 failed because the updated artifact has
no packages to diff, also not a verdict result.

## 7. Metric 1 — compiler-error coverage

### Summary

| Case | Project | API changes | Unique errors | Covered | Missed | Coverage | Analyzer run |
|---|---|---:|---:|---:|---:|---:|---:|
| `115827c6…` | dropwizard-pac4j | 162 | 6 | 3 | 3 | 50.0% | 87 s |
| `c7c9590a…` | scoverage-maven-plugin | 57 | 3 | 0 | 3 | 0.0% | 59 s |
| `8e1f0f08…` | jooq-meta-postgres-flyway | 193 | 30 | 0 | 30 | 0.0% | 33 s |
| `5b90c67e…` | LPVS | 282 | 4 | 0 | 4 | 0.0% | 93 s |
| **Pooled (micro)** | | **694** | **43** | **3** | **40** | **6.98%** | |

`115827` covered lines are 5, 6 and 76 (affected `U001`, `U002`, `U003`).

### Every missed error with classification

Classification uses the pre-registered buckets: resolver gap, linking/override
gap, extraction gap, other.

**`115827c6675f` — dropwizard-pac4j (3 misses)**

| File:line | Compiler error | Classification |
|---|---|---|
| `J2EHelper.java:37` | `cannot access javax.servlet.Filter` | **other** — indirect supertype error through a non-library dependency (`pac4j`); the line itself has no removed-library syntax node |
| `J2EHelper.java:77` | `no suitable method found for addFilter(String, AbstractConfigFilter)` | **other** — overload mismatch at Dropwizard's own `addFilter`; no direct updated-library symbol on the line |
| `J2EHelper.java:80` | `cannot find symbol` (`DispatcherType.REQUEST`) | **linking gap** — reference to a removed enum type at this line produced no use; only the import at line 5 is recorded |

**`c7c9590a206d` — scoverage-maven-plugin (3 misses)**

| File:line | Compiler error | Classification |
|---|---|---|
| `SCoverageReportMojo.java:32` | `package org.apache.maven.doxia.module.xhtml.decoration.render does not exist` | **other** — transitive package from another doxia artifact, not a package in the old or new `doxia-site-renderer` jar |
| `SCoverageReportMojo.java:385` (col 13) | `cannot find symbol` (`RenderingContext`) | **other** — same out-of-scope transitive package |
| `SCoverageReportMojo.java:385` (col 44) | `cannot find symbol` (`new RenderingContext(...)`) | **other** — same out-of-scope transitive package |

**`8e1f0f08eef8` — jooq-meta-postgres-flyway (30 misses)**

All 30 have one cause: the new `jooq` jars are compiled for Java 17 (class file
major 61) while the project compiles with Java 11 (major 55). The compiler
reports `cannot access … bad class file … wrong version 61.0, should be 55.0`,
plus knock-on `cannot find symbol`, `static import only from classes and
interfaces` and `method does not override` diagnostics. The referenced types
and methods are unchanged at signature level. Classification for all 30:
**other (JDK/class-file version incompatibility, outside the API-diff model)**.

File `PostgresDDLDatabase.java`, every missed diagnostic line:
`12` (DSLContext), `13` (SQLDialect), `14` (DataAccessException),
`15` (DSL), `16` (PostgresDatabase), `17` (JooqLogger),
`18` (JDBCUtils), `23` ×2 (`StringUtils`, `static import only`),
`38` (`cannot find symbol`), `40` ×2 (`cannot find symbol`),
`48` (`method does not override`), `49` (`cannot find symbol`),
`50` ×2 (`cannot find symbol`), `59`, `61`, `78`, `79`, `84`, `88`, `89`,
`97`, `98`, `109`, `112`, `118` (`method does not override`), `120`, `126`.

**`5b90c67ef2d2` — LPVS (4 misses)**

All 4 have the same Java 17 vs Java 11 class-file cause as above
(`spring-core 6.0.10` is class major 61). Classification for all 4:
**other (JDK/class-file version incompatibility)**.

| File:line | Compiler error |
|---|---|
| `LPVSFileUtil.java:15` | `cannot access org.springframework.util.FileSystemUtils` |
| `LicensePreValidationSystem.java:15` | `cannot access org.springframework.core.task.TaskExecutor` |
| `GitHubWebhooksController.java:27` | `cannot access org.springframework.util.StringUtils` |
| `LicensePreValidationSystem.java:37` | `cannot find symbol` (knock-on from the bad `TaskExecutor` class file) |

## 8. Metric 2 — unresolved relative to uses

`unresolvedRate = unresolvedSymbolsTotal / (usesTotal + unresolvedSymbolsTotal)`.

| Case | Uses | Affected | Unaffected | Unresolved | Rate |
|---|---:|---:|---:|---:|---:|
| `115827c6…` | 5 | 4 | 1 | 10 | 66.67% |
| `c7c9590a…` | 4 | 1 | 3 | 5 | 55.56% |
| `8e1f0f08…` | 10 | 0 | 10 | 1 | 9.09% |
| `5b90c67e…` | 9 | 0 | 9 | 953 | 99.06% |
| **Pooled** | **28** | **5** | **23** | **969** | **97.19%** |

Unresolved entries by cause:

- `115827` (10): 6 `field_access` on annotation values
  (`@JsonTypeInfo` enums in `Pac4jMixins.java` lines 20/40; `Response.Status`
  in two tests) and 4 test `method_call` (`assertThat`/`hasSize` chains), all
  `UnsolvedSymbolException`; 0 flagged `inLibraryScope`.
- `c7c959` (5): 3 unresolved types (`scala.collection.Set` on
  `SCoverageCheckMojo:162` and `SCoverageReportMojo:429,462`; the latter two are
  flagged `inLibraryScope`) and 2 field accesses
  (`scoverage.domain.DoubleFormat`, `java.io.File`).
- `8e1f` (1): type `org.postgresql.Driver` on `PostgresDDLDatabase.java:76`,
  flagged `inLibraryScope`.
- `5b90` (953): 921 `method_call`, 32 `constructor_call`; 950
  `UnsolvedSymbolException`, 3 `UnsupportedOperationException`; 35 flagged
  `inLibraryScope`. Of the 953, 202 are `log.*(...)` calls on the
  Lombok-generated `@Slf4j` field, 539 report an unresolved method declaration,
  and most of the rest are Lombok-generated getters/setters absent from the
  `-pre` source scan. This is why the pooled unresolved rate is dominated by
  this single case.

## 9. Metric 3 — manual verdict sample

Seed `20261214`, stratified up to 10 affected + 10 unaffected per case in
pre-registered order. Because every stratum had at most 10 entries, the draw
selected the entire population (28 of 28 uses); the seed selected all members
of each stratum. Adjudication used `javap` on the extracted old and new jars
plus the source line. Verdicts and evidence are in
`reports/heldout-verdicts.json`.

| Case | Affected correct | Unaffected correct |
|---|---:|---:|
| `115827` (sampled 4 + 1) | 4/4 | 0/1 |
| `c7c959` (sampled 1 + 3) | 1/1 | 3/3 |
| `8e1f` (sampled 0 + 10) | — | 10/10 |
| `5b90` (sampled 0 + 9) | — | 9/9 |
| **Pooled** | **5/5** | **22/23** |

| Status | Correct / n | Rate | Wilson 95% CI |
|---|---:|---:|---|
| affected | 5/5 | 100% | [56.6%, 100%] |
| unaffected | 22/23 | 95.7% | [79.0%, 99.2%] |
| pooled | 27/28 | 96.4% | [82.3%, 99.4%] |

Confirmed incorrect verdict:

- **`115827` `U004`** (`J2EHelper.java:76`, type reference
  `javax.servlet.FilterRegistration.Dynamic`) is marked **unaffected** with
  reason "type still exists in the new jar". `javap`/`jar tf` show the new jar
  has only `jakarta/servlet/FilterRegistration$Dynamic.class`; the `javax`
  nested class is absent. The diff even contains `C089 class_removed
  javax.servlet.FilterRegistration$Dynamic`, but the use was not linked to it
  (nested-class name form `Outer.Inner` vs `Outer$Inner`). On the same line
  `U003` (outer `FilterRegistration`) is correctly affected, so line coverage
  is not lost.

Note on `8e1f` and `5b90`: every sampled type/member exists with the same
signature in both jars (`javap` verified `PostgresDatabase`, `AbstractDatabase`
methods, `TaskExecutor`, `StringUtils.hasText(String)`,
`FileSystemUtils.deleteRecursively(File)`). The compile failures are Java 17
class-file version errors. Under the schema's definition of `affected` (linked
to an API change, not a compile guarantee) those `unaffected` verdicts are
counted correct; they do, however, mean the analyzer reports zero affected uses
on both upgrades.

## 10. Findings and limits of this run

- Held-out compiler-error coverage is **3/43 (7.0%)**, far below the
  development/tuning numbers. The dominant causes are outside the diff model:
  34 of 40 misses are Java 17 class-file version upgrades in two cases, and 3
  are an out-of-scope transitive package in one case.
- Two cases (`8e1f`, `5b90`) have **0 affected uses** and every use unchanged
  at signature level; the analyzer cannot flag a JDK-minimum-version break.
- `115827` exposed one concrete linking false negative: nested-class removal
  `Outer.Inner` is not linked to `Outer$Inner` in `apiChanges`.
- The pooled unresolved rate is **97.2%**, driven by `5b90` (953 unresolved,
  mostly Lombok-generated members). Even excluding `5b90`, three of four cases
  have 9–67% unresolved.
- No analyzer fixes were made in response to these results. All findings above
  are recorded as outcomes only.

Artifacts:

- Per-case reports: `reports/<sha>-analysis.json` and
  `reports/<sha>.json` (reproduction).
- Metric outputs: `reports/heldout-metrics.json`,
  `reports/heldout-sample.txt`, `reports/heldout-verdicts.json`,
  `reports/heldout-score.txt`.
- Run logs are under `logs/heldout/` and `logs/<sha>-*.log` (gitignored, kept
  locally).
- Metric script: `scripts/heldout_metrics.py`.

Verified after the run: frozen tree hash unchanged; all four reports schema
`ok`; only `generatedAt`/`compilerCrosscheck` changed when ground-truth logs
were supplied; all four benchmark reproductions were
`REPRODUCED_COMPILE_FAILURE`. Assumed: `javap` interpretation above is the
manual ground truth; the benchmark reproduction logs are the compiler-error
ground truth.

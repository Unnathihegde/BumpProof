# Held-out evaluation — pre-registration

Status: **proposed, not run.** This document fixes the analyzer version, the
cases, and the metrics *before* any held-out case is analyzed. Nothing here was
written after seeing held-out analyzer output.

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
10 unaffected per case**; if a case has fewer than 10 in a stratum, take all of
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

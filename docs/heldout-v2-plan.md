# Held-out evaluation v2 — pre-registration

Status: **pre-registered and frozen, not run.** This document fixes the
analyzer version rule, the cases, the eligibility screening, and the metrics
*before* any v2 case is analyzed. No analyzer was run on any selected v2 case
while writing this plan; only case metadata, image pulls, and extraction checks
were used. **Run completed 2026-12-15; results are in section 6.**

## 1. Frozen analyzer version

The frozen analyzer is the commit on `main` after **Sessions 2 and 3 merge**
(the `v2/nested-class` and `v2/classfile-version` changes are both merged). No
v2 held-out run may start before that merge is complete. The freeze is recorded
before any v2 case is analyzed:

| Freeze record | Value |
|---|---|
| Tag | `v2-merged` |
| Commit | `e84d6e69f01b8a486a70ed8f93470955156e163a` |
| `analyzer/src` tree | `8610ef99e7f755c0e709846592d46f2e69217650` |

That commit is the plan's freeze record and must precede the first v2 case run.
It may contain only the recorded hashes and other documentation, never
analyzer changes.

Freeze rule: from the start of the v2 run, no file under `analyzer/` may
change. Documentation, notes, reports and logs may still be committed. If
`git rev-parse HEAD:analyzer/src` differs from
`8610ef99e7f755c0e709846592d46f2e69217650`, the run is invalid and must be
restarted on the frozen tree. Fixes made after seeing held-out results —
including the `v2/nested-class` and class-file version work — are development
results, not v2 held-out evidence.

## 2. Case selection rule

Cases come from the BUMP case files in `data/benchmark/`. **No analyzer output,
compiler log, unresolved list, or known limitation was consulted for
selection.**

Eligibility, fixed before ranking:

1. `failureCategory == "COMPILATION_FAILURE"` — the analyzer targets compile
   breaks.
2. `updatedDependency.updatedFileType == "JAR"` — the analyzer diffs jars.
3. `updatedDependency.versionUpdateType` is `major`, `minor`, or `patch` — a
   real version bump, not `other`.
4. The commit is neither of the seven earlier opened cases nor one of the seven
   v1 held-out cases:

   Earlier (7):
   `ea03f6488449fcfe8cd0a678b4c64891e1427a32`,
   `0e8625f492854a78c0e1ceff67b2abd7e081d42b`,
   `38c9915f0cfdf0c1a2b17c3c6f283c23a0aac0cf`,
   `2dfaa41bfb97674d11f09a5885011f19808548a3`,
   `4aab2869639226035c999c282f31efba15648ea3`,
   `b5b64613a1a650a5784ff39386b4e00e05e5c21c`,
   `f714a41f0ffe9720939d4980da5119d1f45bd770`.

   V1 held-out (7):
   `8502e85f9ee2ff90ce96b47b5904f011e81e8bb8`,
   `249c3b394540fde4fcb72f66172af5e02b9c637e`,
   `115827c6675f532a4d33751d1a0c0ba394bbd304`,
   `c7c9590a206d4fb77dd05b9df391d888e6181667`,
   `8e1f0f08eef839903067c7c11432117c4897d0cd`,
   `5b90c67ef2d2ebb296534ea2ce8d8955cf6854c7`,
   `abe29340c60b0bfe93b13b638838163cf355eb03`.

5. **New environment filter:** the `-pre` and `-breaking` images are both
   pullable, **and** the extraction phase works on this machine. Extraction is
   checked on a symlink-capable filesystem (WSL or a Linux runner — Windows
   `docker cp` cannot extract the symlinked source trees in some cases). For
   this pre-registration, images were pulled with
   `docker pull --platform linux/amd64`, directories were streamed with
   `docker run --entrypoint tar` and extracted with the WSL `tar` (so symlinks
   do not need Windows symlink privilege), and the rest of the extraction ran
   through `scripts/analyze.py`'s extraction phase (source, m2, old/new jar,
   offline Maven classpath, library packages). It does **not** run the
   analyzer and writes no report. A case is ineligible if either image fails
   to pull or any extraction step fails; the failure is recorded.

Applying filters 1–4 leaves **166 metadata-eligible cases** (all Java 11):
the v1 metadata-eligible pool of 173 minus the seven v1 held-out cases. Filter
5 was then applied in hash order until the primaries and backups below were
filled; cases ranked later were not screened and are not claimed to be
eligible.

Ranking is **SHA-256 of `breakingCommit` (hex, ascending)**, the same
deterministic rule as v1.

Diversity rule applied in rank order: a candidate is skipped if its updated
dependency `groupID:artifactID` or its `projectOrganisation` already appears in
the chosen set. During screening, the next diverse candidate in hash order
(overall rank 9), `4b4c08d502d98d240855013ab76008f5e0243435` (nem,
`org.flywaydb:flyway-core`), pulled both images but failed extraction on this
machine (WSL tar extraction of the source tree returned exit 1), so it was
screened out before selection. No analyzer was run on it.

### Primary cases (run in this order)

| # | Rank (SHA-256 prefix) | Breaking commit | Project | Organisation | Updated library | Version | Type |
|---|---|---|---|---|---|---|---|
| 1 | `0a61ce2dadaa` | `f5a34301592bb62474489de79069d7873ffe070e` | IDS-Messaging-Services | International-Data-Spaces-Association | `org.springframework:spring-webmvc` | 5.3.24 → 6.0.4 | major |
| 2 | `0a8d7ba00a30` | `17778ff224c38fe03999cac8caa1814b68fd0ef2` | camunda-platform-7-mockito | camunda-community-hub | `org.springframework:spring-context` | 5.3.23 → 6.0.7 | major |
| 3 | `0ed5b50067a6` | `b1a941400d68445d76056ab8833cd6d2e3455954` | fluxtion | v12technology | `org.yaml:snakeyaml` | 1.33 → 2.0 | major |
| 4 | `15a227d8badb` | `5fcd0c3ad7727850c47602b17530dc355e5bd097` | pitest-mutation-testing-elements-plugin | Wmaarts | `org.pitest:pitest-entry` | 1.9.11 → 1.10.0 | minor |
| 5 | `16c11055f0d4` | `d54b56b91c11f21b97d4903143b04b7c1f10c255` | java-pubsub-group-kafka-connector | googleapis | `com.google.cloud:google-cloud-pubsublite` | 0.6.0 → 0.18.0 | minor |

### Pre-registered backups (environment failure only)

| # | Rank (SHA-256 prefix) | Breaking commit | Project | Organisation | Updated library | Version | Type |
|---|---|---|---|---|---|---|---|
| 6 | `22df83e26b71` | `88c1f903cede03ff371059cdaf009dab12007043` | allure-maven | allure-framework | `net.lingala.zip4j:zip4j` | 1.3.2 → 2.11.0 | major |
| 7 | `241711882822` | `3572a1ecc0154c61e05505aed56055b9c5e539a6` | singer | pinterest | `org.apache.thrift:libthrift` | 0.12.0 → 0.16.0 | minor |

Backups are used **only** if a primary case is environment-unusable. They are
never substituted for an analyzer result. The list above is frozen: it will not
be reordered, extended or filtered after results are seen.

### Extraction-check evidence recorded during selection

| Slot | Commit | Images pulled | Main + test files | Classpath jars | Library packages | Extraction |
|---|---|---|---:|---:|---:|---|
| 1 | `f5a34301…` | both | 143 + 25 | 124 | 28 | ok |
| 2 | `17778ff2…` | both | 95 + 37 | 48 | 65 | ok |
| 3 | `b1a94140…` | both | 231 + 202 | 48 | 23 | ok |
| 4 | `5fcd0c3a…` | both | 16 + 11 | 19 | 39 | ok |
| 5 | `d54b56b9…` | both | 26 + 10 | 85 | 8 | ok |
| 6 | `88c1f903…` | both | 10 + 1 | 90 | 17 | ok |
| 7 | `3572a1ec…` | both | 134 + 48 | 92 | 12 | ok |

## 3. Metrics (defined before running)

Run command per case on the symlink-capable Linux/WSL runner:
`python scripts/analyze.py <sha> --rebuild`, after pulling the two images for
that case. Record wall-clock time and exit code.

### 3.1 Compiler-error coverage (primary)

Reuses v1 section 3.1. From the `-breaking` compiler log, take the unique
compiler errors (the same `uniqueErrors` set the report cross-checks). An error
counts as **covered** when the report has at least one affected use in the
error's file and on the error's line.

Report per case: `covered / uniqueErrors`, plus every miss with file:line and a
classification chosen from: resolver gap, linking/override gap, extraction gap,
or other. Also report the micro-average `Σcovered / ΣuniqueErrors`.

This measures recall against the compiler. It does not measure precision; that
is metric 3.3.

### 3.2 Unresolved count relative to total uses

Reuses v1 section 3.2. The report keeps uses and unresolved symbols as disjoint
outcomes of candidate sites. Report per case:

- `usesTotal`, `unresolvedSymbolsTotal`;
- `unresolvedRate = unresolvedSymbolsTotal / (usesTotal + unresolvedSymbolsTotal)`.

Also report the pooled rate `Σunresolved / (Σuses + Σunresolved)` across the
five primary cases. Unresolved entries are never dropped, so this is a
lower-bound-visible measure of blind spots. List unresolved entries grouped by
cause.

### 3.3 Manual verdict sample (precision)

Reuses v1 section 3.3. Population: all `uses` in the five primary reports, split
by `status` (`affected` / `unaffected`).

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

### 3.4 Unresolved-in-library-scope count (new, separate metric)

Count entries in the report's `unresolved` list whose `inLibraryScope` field is
`true`. This is separate from metric 3.2 and is never merged into or subtracted
from `unresolvedSymbolsTotal`.

Report per case and pooled:

- `unresolvedSymbolsTotal` (for context, from 3.2);
- `unresolvedInLibraryScope` count (the primary value of this metric);
- `libraryScopeShare = unresolvedInLibraryScope / unresolvedSymbolsTotal`
  (0 when the denominator is 0);
- `libraryScopeRate = unresolvedInLibraryScope / (usesTotal + unresolvedSymbolsTotal)`
  (0 when the denominator is 0).

Also list the in-library-scope unresolved entries by case (file:line, kind,
reason) so the count is auditable. No pass/fail threshold is set in advance.

### 3.5 Secondary, descriptive only

Uses, affected, unaffected, API-change count, unresolved-by-cause, in-library
vs out-of-library unresolved breakdown, schema validation, and runtime per
case. No pass/fail threshold is set in advance; results are reported
descriptively and any threshold would be post hoc.

## 4. Run protocol

1. Confirm the freeze commit and `analyzer/src` tree hash recorded in section 1
   before and after every batch.
2. Use the symlink-capable Linux/WSL runner where filter 5 was checked (on
   this Windows machine, run through WSL or the same tar/WSL extraction path,
   since plain Windows `docker cp` can fail on symlinked source trees).
   `docker pull` both images for case 1, run it, then repeat for cases 2–5.
3. No analyzer edit, rebuild flag change, or scope/tuning change during the
   run. `--rebuild` only rebuilds the frozen jar.
4. If a case cannot be extracted, cannot build its classpath offline, or its
   updated jar has no package names (environment/eligibility cause), mark it
   **not evaluable**, record the evidence, and move to the next pre-registered
   backup. Never substitute because of an analyzer result.
5. Record every failure as a result. Do not fix anything until the run is
   complete and reported.
6. Commit reports, logs and a results section here after the run. Results from
   any earlier or post-freeze development runs stay labelled development
   results, not v2 held-out results.

## 5. What is verified vs assumed

Verified now: the 14 excluded commit ids are not in the selected set; filters
1–4 leave 166 Java 11 metadata-eligible cases; the selected cases' two images
were pulled and the extraction check passed on this machine via the
symlink-safe WSL/Linux path; no analyzer run was made on any selected case.

Assumed: the GHCR images are pullable on the run runner and their offline
`-pre` builds behave like the extraction check; the benchmark metadata
accurately describes each case. These are tested by the run itself and recorded
if they fail.

## 6. v2 held-out results

Run date: **2026-12-15** (Asia/Kolkata). Branch `results/v2-heldout`, created
from `main` at `2e97c2f6a05264d95e8a57a9a2c6a62ae7161442`. Freeze record
unchanged: tag `v2-merged`, commit
`e84d6e69f01b8a486a70ed8f93470955156e163a`, `analyzer/src` tree
`8610ef99e7f755c0e709846592d46f2e69217650`.

### 6.1 Run validity and environment

- `git rev-parse HEAD:analyzer/src` was checked before and after every case and
  always returned `8610ef99e7f755c0e709846592d46f2e69217650`. No file under
  `analyzer/` was edited; `scripts/` was not edited either.
- Docker Desktop Linux engine 29.7.2, `linux/amd64` images. All ten primary
  image pulls (`-pre` and `-breaking` for cases 1–5) exited 0. The two backup
  pairs were also pulled, exited 0, and were not used.
- Extraction used the pre-registered symlink-safe path: a repo-external
  `docker.exe` shim routed `docker cp` through
  `docker run --entrypoint tar | wsl -d docker-desktop tar`. The shim wrote one
  intercepted call per case. All five source trees contain 0 symlinks; a test
  copy through the shim matched a plain `docker cp` copy byte-for-byte (675
  files, 0 content differences).
- **Case 1 rerun (environment correction, not a result change):** the first
  case 1 analysis (exit 0, 113.2 s) and first report regeneration (exit 0,
  274.4 s) used plain Windows `docker cp`, before the shim was working. Those
  outputs were discarded. Case 1 was re-analyzed with `--refresh --rebuild`
  under the shim (exit 0, 1576.9 s), and that report is the final one; its
  `inputs.images` containers are `bp-extract-*`. The reproduction run
  (exit 0, 253.4 s) and its `-breaking` compiler log were not rerun. No
  analyzer result was used to change code or scope.
- No backup was used: all five primary cases were environment-usable.

### 6.2 Per-case runs

All commands were run in the registered order. `analyze` is the final report
generation; `run_case` is `python scripts/run_case.py run <sha> --no-pull
--no-note`; `regen` is the report regeneration after reproduction. All exit
codes are 0.

| # | Case | Pull (both) | Analyze s | run_case s | Regen s | Pre build | Breaking build | Classification | Errors raw / unique |
|---|---|---|---:|---:|---:|---|---|---|---|
| 1 | IDS-Messaging-Services | 0 | 1576.9 | 253.4 | see 6.1 | SUCCESS | FAILURE | `REPRODUCED_COMPILE_FAILURE` | 50 / 25 |
| 2 | camunda-platform-7-mockito | 0 | 118.3 | 214.1 | 29.3 | SUCCESS | FAILURE | `REPRODUCED_COMPILE_FAILURE` | 16 / 8 |
| 3 | fluxtion | 0 | 394.7 | 118.1 | 41.3 | SUCCESS | FAILURE | `REPRODUCED_COMPILE_FAILURE` | 4 / 2 |
| 4 | pitest-mutation-testing-elements-plugin | 0 | 48.8 | 14.2 | 18.7 | SUCCESS | FAILURE | `REPRODUCED_COMPILE_FAILURE` | 2 / 1 |
| 5 | java-pubsub-group-kafka-connector | 0 | 75.8 | 20.2 | 26.7 | SUCCESS | FAILURE | `REPRODUCED_COMPILE_FAILURE` | 14 / 7 |

For case 1, the final 1576.9 s analysis both re-extracted the inputs and
regenerated the report; the earlier 274.4 s regeneration was superseded. Pull
times were not separately recorded, only exit codes. Reproduction wall-clock
for cases 1–5: `-pre` build 184.0 / 204.5 / 86.6 / 7.7 / 11.5 s and
`-breaking` build 68.1 / 8.4 / 30.3 / 5.3 / 7.5 s. All five reports validate
against the report schema (`schema ok`), and all five offline classpath builds
exited 0.

### 6.3 Compiler-error coverage (primary)

Coverage is the pre-registered line-level rule: an error is covered when the
report has at least one **affected** use in the same file and on the same line.
The compiler-error set is the unique set in each `-breaking` log.

| # | Case | Covered / unique | Rate | Misses |
|---|---|---:|---:|---:|
| 1 | IDS-Messaging-Services | 5 / 25 | 20.0% | 20 |
| 2 | camunda-platform-7-mockito | 7 / 8 | 87.5% | 1 |
| 3 | fluxtion | 2 / 2 | 100.0% | 0 |
| 4 | pitest-mutation-testing-elements-plugin | 1 / 1 | 100.0% | 0 |
| 5 | java-pubsub-group-kafka-connector | 6 / 7 | 85.7% | 1 |
| **Pooled** | **micro-average** | **21 / 43** | **48.8%** | **22** |

Cause-class totals across the 22 misses: **resolver gap 0, linking/override gap
0, extraction gap 0, other 22**. The "other" group has three concrete
sub-causes: out-of-scope transitive dependency plus its cascades (20), a
cascade/overload-ambiguity error (1), and line attribution inside a multi-line
chain (1).

Every miss:

**Case 1 — 20 misses, all `other`: out-of-scope transitive spring-context
class-version failure or its cascade.** The analyzer diffs only
`spring-webmvc`, but the same Spring 6 bump also brings `spring-context` 6.0.4,
whose classes are also major 61. The six `cannot access` errors and the
annotation/field errors below therefore have no spring-webmvc use at the line.

- `messaging/src/main/java/ids/messaging/protocol/MessageService.java:39,46`
  — `Service` import and `@Service`.
- `messaging/src/main/java/ids/messaging/endpoint/MessageController.java:53,61`
  — `Controller` import and `@Controller`.
- `messaging/src/main/java/ids/messaging/dispatcher/MessageDispatcherProvider.java:28,29,35,49`
  — `Bean`/`Component` imports and annotations.
- `messaging/src/main/java/ids/messaging/util/SerializerProvider.java:25,31,40`
  — `Configuration` import, `@Configuration`, `@Bean`.
- `messaging/src/main/java/ids/messaging/handler/request/RequestMessageHandlerService.java:31,38,44,52`
  — `ApplicationContext` import, `@Service`, field, constructor parameter.
- `messaging/src/main/java/ids/messaging/requests/RequestTemplateProvider.java:58`
  — `@Service`.
- `messaging/src/main/java/ids/messaging/requests/NotificationTemplateProvider.java:73`
  — `@Service`.
- `messaging/src/main/java/ids/messaging/protocol/http/IdsHttpService.java:64`
  — `@Service`.
- `messaging/src/main/java/ids/messaging/endpoint/EndpointService.java:36`
  — `@Service`.
- `messaging/src/main/java/ids/messaging/requests/builder/IdsRequestBuilderService.java:33`
  — `@Service`.

The five spring-webmvc errors at `EndpointService.java:29,30,47,57,109` were
covered by affected uses `U001`, `U002`, `U003`, `U004`, `U007`.

**Case 2 — 1 miss, `other`: cascade/overload ambiguity.**

- `src/main/java/org/camunda/community/mockito/process/CallActivityMockForSpringContext.java:41`
  — `this(processId, null, springBeanRegistry)` becomes ambiguous because the
  unresolved `ApplicationContext` type makes the `SingletonBeanRegistry` and
  `ApplicationContext` overloads both match. The underlying class-version
  errors at lines 5, 6, 33, 48, 52, 53, 56 are covered by affected uses.

**Case 5 — 1 miss, `other`: multi-line line attribution.**

- `src/main/java/com/google/pubsublite/kafka/sink/PublisherFactoryImpl.java:53`
  — compiler reports `setContext(...)` at line 53; the analyzer recorded the
  affected use `U050` at line 50, the start of the
  `SinglePartitionPublisherBuilder.newBuilder()...setContext(...).build()`
  expression. The break itself was detected; only the line differs.

No miss was caused by an extraction failure. The case 1 scope misses are a
limitation of diffing only the updated artifact, not of parsing the compiler
log.

### 6.4 Unresolved count relative to total uses

`unresolvedRate = unresolvedSymbolsTotal / (usesTotal + unresolvedSymbolsTotal)`.

| # | Case | Uses | Unresolved | Rate |
|---|---|---:|---:|---:|
| 1 | IDS-Messaging-Services | 23 | 610 | 0.9637 |
| 2 | camunda-platform-7-mockito | 24 | 73 | 0.7526 |
| 3 | fluxtion | 45 | 1576 | 0.9722 |
| 4 | pitest-mutation-testing-elements-plugin | 157 | 4 | 0.0248 |
| 5 | java-pubsub-group-kafka-connector | 226 | 111 | 0.3294 |
| **Pooled** | | **475** | **2374** | **0.8333** |

Unresolved entries grouped by cause (all 2,374 entries are counted; nothing was
dropped):

| Cause group | 1 | 2 | 3 | 4 | 5 | Total |
|---|---:|---:|---:|---:|---:|---:|
| Method declaration not found | 84 | 7 | 372 | 0 | 11 | 474 |
| Chained-call receiver/context unresolved | 96 | 1 | 341 | 0 | 4 | 442 |
| Constructor declaration not found | 56 | 0 | 304 | 0 | 0 | 360 |
| Expression receiver unresolved | 53 | 24 | 241 | 2 | 10 | 330 |
| Lombok-generated logger (`log`) unresolved | 291 | 0 | 37 | 0 | 0 | 328 |
| Package/type symbol unresolved | 9 | 40 | 154 | 0 | 10 | 213 |
| Parser: unsupported node | 0 | 0 | 84 | 2 | 2 | 88 |
| Field/value declaration not found | 3 | 0 | 12 | 0 | 44 | 59 |
| Mockito stubbing/verification unresolved | 18 | 1 | 0 | 0 | 28 | 47 |
| Parser: ambiguous method | 0 | 0 | 29 | 0 | 2 | 31 |
| Analyzer error (`IllegalStateException: null`) | 0 | 0 | 2 | 0 | 0 | 2 |
| **Total** | **610** | **73** | **1576** | **4** | **111** | **2374** |

The largest single cause is the unresolved-member group (method, constructor,
field and chained-call categories), followed by Lombok-generated loggers in
case 1 and javaparser's inability to resolve generic/test-builder expressions
in case 3.

### 6.5 Unresolved in library scope (new, separate metric)

`inLibraryScope` is the analyzer's file/expression heuristic: the enclosing
file imports a library prefix, or the unresolved expression mentions one. It
is not a manual claim that the unresolved symbol is a library API member. The
count is reported separately and is **not** subtracted from
`unresolvedSymbolsTotal`.

| # | Case | Unresolved total | In library scope | Share | Rate |
|---|---|---:|---:|---:|---:|
| 1 | IDS-Messaging-Services | 610 | 12 | 0.0197 | 0.0190 |
| 2 | camunda-platform-7-mockito | 73 | 0 | 0.0000 | 0.0000 |
| 3 | fluxtion | 1576 | 28 | 0.0178 | 0.0173 |
| 4 | pitest-mutation-testing-elements-plugin | 4 | 2 | 0.5000 | 0.0124 |
| 5 | java-pubsub-group-kafka-connector | 111 | 23 | 0.2072 | 0.0682 |
| **Pooled** | | **2374** | **65** | **0.0274** | **0.0228** |

The 65 in-library-scope entries, by case (file:line, kind, reason):

**Case 1 — 12**

- `messaging/src/main/java/ids/messaging/endpoint/EndpointService.java:61,62,75,76,87,88,101,102`
  — method_call — receiver `log` unresolved (Lombok-generated logger).
- `messaging/src/test/java/ids/messaging/endpoint/MessageControllerTest.java:113`
  (2 entries) and `:154` (2 entries) — method_call — Mockito `when(...)`
  receiver and the `configurationContainer.getConfigurationModel()` /
  `messageDispatcher.process(...)` declarations not found.

**Case 2 — 0**

**Case 3 — 28**

- `compiler/src/main/java/com/fluxtion/compiler/Fluxtion.java:55,56,57,58,71,80,81,127,133`
  — method_call — `UnsupportedOperationException: type declaration cannot be
  found on constraint T`.
- `.../Fluxtion.java:126` (3 entries), `:132` (2 entries) — method_call —
  receiver `rootNode.getRootClass()` / method `getName()` unresolved.
- `.../Fluxtion.java:179`, `:180` (2 entries) — method_call —
  `rootInjectedConfig.getCompilerConfig()` unresolved / declaration not found.
- `.../Fluxtion.java:228` (2 entries) — method_call — ambiguous
  `getName`/receiver `c`.
- `.../Fluxtion.java:230`, `:231` (2 entries) — method_call/type —
  `Class.loadClass()...newInstance()` chain unresolved.
- `compiler/src/test/java/com/fluxtion/compiler/builder/factory/GraphOfInstancesTest.java:37,38,42`
  and `:118` (2 entries) — method_call/type — `aggregator.getDoubleSuppliers()`,
  `instanceHolder.getNodeList()`, `yaml.loadAs(...)`, and `c` unresolved.
- `compiler/src/test/java/com/fluxtion/compiler/validation/ValidateSinkTest.java:60`
  — method_call — `EventFlow.subscribe(...)` chain unresolved.

**Case 4 — 2**

- `src/main/java/org/pitest/elements/utils/JsonParser.java:121` (2 entries)
  — method_call — `a.getName().asJavaName()` receiver unresolved and type
  declaration on constraint `T`.

**Case 5 — 23**

- `src/test/java/com/google/pubsub/kafka/source/AckBatchingSubscriberTest.java:38`
  (2 entries), `:41`, `:63`, `:96` — method_call — Mockito `when`/`verify`
  declarations, `args`, and `f` unresolved.
- `src/test/java/com/google/pubsub/kafka/source/StreamingPullSubscriberTest.java:52`
  (2 entries), `:55`, `:58`, `:70`, `:71`, `:103` — method_call —
  Mockito stubbing/verification declarations and `future` unresolved.
- `src/test/java/com/google/pubsublite/kafka/sink/PubSubLiteSinkTaskTest.java:151`
  — method_call — `verify(publisher, times(8)).publish(any())` declaration not
  found.
- `src/test/java/com/google/pubsublite/kafka/source/PollerImplTest.java:126,129,137`
  (3 entries), `:138` (2 entries), `:139` (3 entries) — method_call/field_access
  — `Schema.Type` value declaration, `header.key()`/`value()`, and
  `header.schema()` chain unresolved.

### 6.6 Manual verdict sample (precision)

Sampling followed section 3.3 exactly: one `random.Random(20261214)`, cases in
the registered order, within a case the report order, affected then unaffected,
up to 10 per stratum, all uses when a stratum is smaller. Actual sample:
**63 uses** (33 affected, 30 unaffected).

| # | Case | Affected population / drawn | Unaffected population / drawn |
|---|---|---:|---:|
| 1 | IDS-Messaging-Services | 23 / 10 | 0 / 0 |
| 2 | camunda-platform-7-mockito | 24 / 10 | 0 / 0 |
| 3 | fluxtion | 2 / 2 | 43 / 10 |
| 4 | pitest-mutation-testing-elements-plugin | 2 / 2 | 155 / 10 |
| 5 | java-pubsub-group-kafka-connector | 9 / 9 | 217 / 10 |

Drawn ids, in draw order:

- Case 1 affected: U003, U010, U011, U023, U002, U008, U006, U020, U005, U014.
- Case 2 affected: U018, U002, U021, U024, U001, U004, U019, U023, U014, U003.
- Case 3 affected: U016, U029; unaffected: U007, U012, U002, U036, U004, U014,
  U013, U008, U022, U031.
- Case 4 affected: U021, U090; unaffected: U077, U014, U079, U099, U055, U088,
  U046, U053, U133, U106.
- Case 5 affected: U005, U021, U032, U128, U015, U110, U018, U002, U050;
  unaffected: U194, U187, U147, U094, U052, U100, U176, U029, U054, U003.

**Adjudication statement.** The adjudication was performed by an AI agent (the
assistant), using `javap` on the extracted old and new jars and the source line
at each use. There was no human second adjudicator. No sampled item was left
ambiguous or unverifiable; **uncertain items: none**. The class-file-version
items are treated as correct under the plan's source-compatibility rule because
the new class file cannot be read by the project's registered Java 11 toolchain;
the compiler log confirms the exact `61.0 / 55.0` failure. A strict
signature-only sensitivity is given after the table.

Verdicts and evidence for every sampled use:

| Case | ID | Status | Use | Evidence | Verdict |
|---|---|---|---|---|---|
| 1 | U003 | affected | EndpointService.java:47 RequestMappingHandlerMapping | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 1 | U010 | affected | EndpointService.java:110 RequestMappingInfo.Builder#consumes | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 1 | U011 | affected | EndpointService.java:110 Builder#methods | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 1 | U023 | affected | MessageControllerTest.java:111 RequestMappingHandlerMapping#registerMapping | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 1 | U002 | affected | EndpointService.java:30 RequestMappingHandlerMapping import | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 1 | U008 | affected | EndpointService.java:110 RequestMappingInfo#paths | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 1 | U006 | affected | EndpointService.java:106 AbstractHandlerMethodMapping#unregisterMapping | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 1 | U020 | affected | MessageControllerTest.java:105 Builder#consumes | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 1 | U005 | affected | EndpointService.java:82 RequestMappingHandlerMapping#registerMapping | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 1 | U014 | affected | EndpointServiceTest.java:45 RequestMappingHandlerMapping | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 2 | U018 | affected | NameForExpressionTypeTest.java:88 Service | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 2 | U002 | affected | CallActivityMockForSpringContext.java:6 ConfigurableApplicationContext | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 2 | U021 | affected | SpringListeners.java:17 Component | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 2 | U024 | affected | SpringListeners.java:26 Service | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 2 | U001 | affected | CallActivityMockForSpringContext.java:5 ApplicationContext | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 2 | U004 | affected | CallActivityMockForSpringContext.java:48 ApplicationContext | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 2 | U019 | affected | SpringListeners.java:7 Component | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 2 | U023 | affected | SpringListeners.java:23 Service | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 2 | U014 | affected | NameForExpressionTypeTest.java:39 Service | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 2 | U003 | affected | CallActivityMockForSpringContext.java:33 ApplicationContext | new class file 61 > target 55; compiler 61.0/55.0 | correct |
| 3 | U016 | affected | GraphOfInstancesTest.java:78 Constructor#<init>() | no-arg constructor absent; compiler: no suitable constructor | correct |
| 3 | U029 | affected | GraphOfInstancesTest.java:114 Constructor#<init>() | no-arg constructor absent; compiler: no suitable constructor | correct |
| 3 | U007 | unaffected | YamlLogRecordListener.java:39 Yaml | type present in old and new jar | correct |
| 3 | U012 | unaffected | GraphOfInstancesTest.java:11 TypeDescription import | type present in old and new jar | correct |
| 3 | U002 | unaffected | Fluxtion.java:177 Yaml | type present in old and new jar | correct |
| 3 | U036 | unaffected | GraphOfInstancesTest.java:116 TypeDescription | type present in old and new jar | correct |
| 3 | U004 | unaffected | Fluxtion.java:177 Yaml | type present in old and new jar | correct |
| 3 | U014 | unaffected | GraphOfInstancesTest.java:13 Constructor import | type present in old and new jar | correct |
| 3 | U013 | unaffected | GraphOfInstancesTest.java:12 Yaml import | type present in old and new jar | correct |
| 3 | U008 | unaffected | YamlLogRecordListener.java:46 `new Yaml()` | `Yaml()` present in old and new jar | correct |
| 3 | U022 | unaffected | GraphOfInstancesTest.java:80 `new TypeDescription(Class,String)` | constructor present in old and new jar | correct |
| 3 | U031 | unaffected | GraphOfInstancesTest.java:115 `addTypeDescription(TypeDescription)` | method present in old and new jar | correct |
| 4 | U021 | affected | MutationReportListener.java:105 ReportCoverage#getClassInfo | member absent from new jar; compiler cannot find symbol | correct |
| 4 | U090 | affected | MutationHtmlReportListenerTest.java:47 ReportCoverage#getClassInfo | member absent from new jar; compiler cannot find symbol | correct |
| 4 | U077 | unaffected | MockClassInfoBuilder.java:5 ClassInfoBuilder#<init>() | present in old core and new jar; package-private, same package | correct |
| 4 | U014 | unaffected | MutationReportListener.java:67 ResultOutputStrategy#createWriterForFile | same signature in old and new jar | correct |
| 4 | U079 | unaffected | MutationHtmlReportListenerTest.java:7 ClassName import | type present in old core and new jar | correct |
| 4 | U099 | unaffected | MutationTestSummaryDataTest.java:41 MutationResult#<init> | constructor present in old and new jar | correct |
| 4 | U055 | unaffected | JsonParser.java:22 SourceLocator | type present in old and new jar | correct |
| 4 | U088 | unaffected | MutationHtmlReportListenerTest.java:46 ClassInfo#getName | method present in old core and new jar | correct |
| 4 | U046 | unaffected | MutationTestSummaryData.java:26 ClassName#asJavaName | method present in old and new core jar | correct |
| 4 | U053 | unaffected | JsonParser.java:13 SourceLocator import | type present in old and new jar | correct |
| 4 | U133 | unaffected | MutationResultBuilder.java:29 MutationStatusTestPair | type present in old core and new jar | correct |
| 4 | U106 | unaffected | MutationTestSummaryDataTest.java:59 ClassInfo | type present in old core and new jar | correct |
| 5 | U005 | affected | PubSubLiteSinkTask.java:43 PublishMetadata | class absent from new jar; compiler cannot find symbol | correct |
| 5 | U021 | affected | PublisherFactoryImpl.java:20 PublishMetadata import | class absent from new jar; compiler cannot find symbol | correct |
| 5 | U032 | affected | PublisherFactoryImpl.java:36 PublishMetadata | class absent from new jar; compiler cannot find symbol | correct |
| 5 | U128 | affected | PubSubLiteSinkTaskTest.java:107 PublishMetadata | class absent from new jar; compiler cannot find symbol | correct |
| 5 | U015 | affected | PublisherFactory.java:18 PublishMetadata import | class absent from new jar; compiler cannot find symbol | correct |
| 5 | U110 | affected | PubSubLiteSinkTaskTest.java:27 PublishMetadata import | class absent from new jar; compiler cannot find symbol | correct |
| 5 | U018 | affected | PublisherFactory.java:24 PublishMetadata | class absent from new jar; compiler cannot find symbol | correct |
| 5 | U002 | affected | PubSubLiteSinkTask.java:22 PublishMetadata import | class absent from new jar; compiler cannot find symbol | correct |
| 5 | U050 | affected | PublisherFactoryImpl.java:50 Builder#setContext | member absent from new jar; compiler cannot find symbol | correct |
| 5 | U194 | unaffected | PollerImplTest.java:93 Offset#value | same signature in old and new jar | correct |
| 5 | U187 | unaffected | PollerImplTest.java:11 TopicPath import | type present in old and new jar | correct |
| 5 | U147 | unaffected | PubSubLiteSinkTaskTest.java:268 Message.Builder#build | same signature in old and new jar | correct |
| 5 | U094 | unaffected | StreamingPullSubscriberTest.java:97 CheckedApiException#<init>(Code) | constructor present in old and new jar | correct |
| 5 | U052 | unaffected | PublisherFactoryImpl.java:50 Builder#setTopic | same signature in old and new jar | correct |
| 5 | U100 | unaffected | StreamingPullSubscriberTest.java:138 CheckedApiException#<init>(Code) | constructor present in old and new jar | correct |
| 5 | U176 | unaffected | PubSubLiteSinkTaskTest.java:360 Message#builder | same signature in old and new jar | correct |
| 5 | U029 | unaffected | PublisherFactoryImpl.java:33 PubsubContext.Framework | type present in old and new jar | correct |
| 5 | U054 | unaffected | PublisherFactoryImpl.java:55 RoutingPublisherBuilder.Builder#build | same signature in old and new jar | correct |
| 5 | U003 | unaffected | PubSubLiteSinkTask.java:23 Publisher import | type present in old and new jar | correct |

Correct / total, per status per case:

| # | Case | Affected | Unaffected |
|---|---|---:|---:|
| 1 | IDS-Messaging-Services | 10 / 10 | — |
| 2 | camunda-platform-7-mockito | 10 / 10 | — |
| 3 | fluxtion | 2 / 2 | 10 / 10 |
| 4 | pitest-mutation-testing-elements-plugin | 2 / 2 | 10 / 10 |
| 5 | java-pubsub-group-kafka-connector | 9 / 9 | 10 / 10 |
| **Pooled** | | **33 / 33** | **30 / 30** |

Wilson 95% confidence intervals (pooled):

- Affected: 33/33 = 1.000, 95% CI **[0.8957, 1.0000]**.
- Unaffected: 30/30 = 1.000, 95% CI **[0.8865, 1.0000]**.
- All sampled uses: 63/63 = 1.000, 95% CI **[0.9425, 1.0000]**.

**Class-file-version sensitivity.** Under the primary adjudication, the 20
sampled class-version-only affected uses (case 1: 10; case 2: 10) are correct
because the registered Java 11 toolchain cannot read the new classes. If the
plan's wording is instead read as a strict signature-only rule, those 20 would
count as incorrect: affected would become 13/33 = 39.4% (95% CI
[0.2468, 0.5632]) and the all-sample precision 43/63 = 68.3% (95% CI
[0.5600, 0.7841]). Both readings are reported; the primary one matches the
compiler evidence and the v2 class-file-version feature.

### 6.7 Class-file-version check (separate)

47 of the 475 uses (9.9%) were flagged only because a class in the new jar has
a class-file version above the registered target (55 = Java 11):

| Case | Flagged uses | Classes (uses) | New-jar major | Target | Multi-release entries | Verdict |
|---|---:|---|---:|---:|---:|---|
| 1 | 23 | `RequestMappingHandlerMapping` (9), `RequestMappingInfo` (5), `RequestMappingInfo.Builder` (8), `AbstractHandlerMethodMapping` (1) | 61 | 55 | 0 | true positives |
| 2 | 24 | `ApplicationContext` (4), `ConfigurableApplicationContext` (4), `Component` (8), `Service` (8) | 61 | 55 | 0 | true positives |
| 3 | 0 | — | 51 | 55 (metadata) / 52 (POM 1.8) | — | no flag |
| 4 | 0 | — | 52 | 55 (metadata) / 52 (POM 1.8) | — | no flag |
| 5 | 0 | — | 52 | 55 (metadata) / 52 (POM 1.8) | — | no flag |

Case 1 and case 2 POMs target Java 11 (`maven.compiler.source/target` = 11 and
`version.java` = 11 respectively), and the `-breaking` logs confirm the failure
directly:

```
bad class file: .../spring-context/6.0.4/spring-context-6.0.4.jar(.../Service.class)
  class file has wrong version 61.0, should be 55.0
```

The new Spring jars contain no `META-INF/versions/` entries for these classes;
the base entries themselves are major 61, so a Java 11 runtime cannot select a
lower version. Cases 3–5 have no flags: their new class files are major 51 or
52, compatible with both the metadata Java 11 target and the projects' Java 8
POM targets. **False positives where the project's target Java is actually
compatible: none in these five cases.** The class-version audit therefore adds
no false positives, but it does account for 47 of the 60 affected verdicts, so
the affected/precision results for cases 1–2 are driven by toolchain
incompatibility rather than by signature removal.

### 6.8 Interpretation and limitations

- **No comparison to the 37% development figure.** The earlier 16/43 (37.2%)
  number came from a tuned development population and is not the same
  population as this pre-registered five-case held-out set. No comparison is
  made here.
- Coverage is **21/43 = 48.8%** at the pre-registered line-level rule. The
  dominant loss is case 1's 20 misses, all caused by the analyzer diffing only
  `spring-webmvc` while the same bump also upgrades `spring-context`; the
  compiler fails on both. This is a scope limitation of the "updated artifact"
  design, not an extraction failure. Case 2 and case 5 each lose one error to
  cascade/line-attribution effects; cases 3 and 4 cover every unique error.
- Unresolved symbols are high in cases 1 and 3 (0.9637 and 0.9722) and low in
  case 4 (0.0248). The pooled rate 0.8333 is dominated by the large unresolved
  counts in cases 1 and 3. The in-library-scope count (65, 2.7% of unresolved
  entries, 2.3% of all candidate sites) is much smaller, but the heuristic is
  file/expression-based and includes non-library symbols such as Lombok `log`
  and Mockito stubs; it is not a precision estimate for library-API misses.
- The manual sample found no incorrect verdicts among 63 uses, but the sample
  is small, concentrated in two class-version cases, and adjudicated by one AI
  agent. The Wilson intervals are wide (lower bounds about 0.89 for each
  status).
- All five primary cases were evaluable; no backup was needed. Results are
  reported for every primary case, with no case dropped or substituted.

### 6.9 Artifacts, verification, and assumptions

Reports committed on `results/v2-heldout` (SHA-256, full file):

| File | SHA-256 |
|---|---|
| `reports/f5a34301592bb62474489de79069d7873ffe070e-analysis.json` | `6740ced67b2a9aec288437f808866d523ddea3b5b7b02f09a9ebe5060e34b60a` |
| `reports/f5a34301592bb62474489de79069d7873ffe070e.json` | `1a7c9ca02f4d900e6b90aaa1a4f542ebcc50c50185e7aaa8152c5544403fb4d7` |
| `reports/17778ff224c38fe03999cac8caa1814b68fd0ef2-analysis.json` | `4eb86d8aee507f949fd506be60dba8971b05add75fdb730feb9765a867db7434` |
| `reports/17778ff224c38fe03999cac8caa1814b68fd0ef2.json` | `c7d0614d35e874427a66b9acfce856de5c4f8a319e6dc187601723736eb3dc85` |
| `reports/b1a941400d68445d76056ab8833cd6d2e3455954-analysis.json` | `13d6dc1d2e85cf78a7e305c225c8253f927fd7892a2f2c57afa920bb49f17644` |
| `reports/b1a941400d68445d76056ab8833cd6d2e3455954.json` | `d13c246f2c70b291a8ff90cbce7030475f5b84847d9fbc86dc8fd806d70972eb` |
| `reports/5fcd0c3ad7727850c47602b17530dc355e5bd097-analysis.json` | `b505c29fb91d5a0b5442ce831a42e37f28d500ca580991b73aa319edbbfe51f0` |
| `reports/5fcd0c3ad7727850c47602b17530dc355e5bd097.json` | `c3d13b00dd5b1fa2e8087f93a4294a877d2b493fe4db4b3f4c114b0dcde40735` |
| `reports/d54b56b91c11f21b97d4903143b04b7c1f10c255-analysis.json` | `2cc2e5ca2aa7e0c517d1bdb822b6764cc50e63aeb6929df84cfbf9622a82c0b4` |
| `reports/d54b56b91c11f21b97d4903143b04b7c1f10c255.json` | `3cdf010575b46720bf253ab468270c489d2b280a4b2b21e67b92470f2d29152e` |

The final analysis-console and `-breaking` logs are copied to
`reports/v2-heldout-logs/` so they are committed without changing the
repository's `logs/` ignore rule (the originals remain in `logs/` and `work/`,
which are gitignored). The copied logs are byte-identical to the originals;
their SHA-256 values are:

| Log | SHA-256 |
|---|---|
| `f5a34301592bb62474489de79069d7873ffe070e-v2-analyze-3.log` | `4e412698dfe2c4457a8a44119af53b584b23a2512cf0f60ddc752c378802a96a` |
| `17778ff224c38fe03999cac8caa1814b68fd0ef2-v2-analyze-2.log` | `046104eee45d6b42d89ebdb6574386103f8bba01dc22bb958ec1f3403ff18c8c` |
| `b1a941400d68445d76056ab8833cd6d2e3455954-v2-analyze-2.log` | `2dbfe264dbf72ec75729cd69a51b34fad45da47b330dcb9aa437e723ff583e0e` |
| `5fcd0c3ad7727850c47602b17530dc355e5bd097-v2-analyze-2.log` | `02ccd8622a0c6d739b2edcb54002e789eb6d3215ca242ed65e3d62edeef35360` |
| `d54b56b91c11f21b97d4903143b04b7c1f10c255-v2-analyze-2.log` | `9468baaf0759c142225fae29028e8a7093e4e832e6c46d516d104769722d33f7` |
| `f5a34301592bb62474489de79069d7873ffe070e-breaking.log` | `dfc36b347f9a307f87966deebcb4ed82de4c5a98bb8f60ba5524349886904180` |
| `17778ff224c38fe03999cac8caa1814b68fd0ef2-breaking.log` | `25161dd5de70f2b518a049c53eecfc07cd23c1b0d15606b4a9f37a918ccb22be` |
| `b1a941400d68445d76056ab8833cd6d2e3455954-breaking.log` | `ce9a8ff4cc0449f730ad5266f69bb3d1d01b731134f5ceb042582d1443e1e6f4` |
| `5fcd0c3ad7727850c47602b17530dc355e5bd097-breaking.log` | `ea9c23aa3783dbe46e0b4e2c41f4c38df68328caa978614c4de13240d14269e1` |
| `d54b56b91c11f21b97d4903143b04b7c1f10c255-breaking.log` | `d6516e9291ce61b1ba8cc3dea8ef13b6a02bb58b81cd2908f17387da70c59ed8` |

**Verified:** the frozen `analyzer/src` hash before and after every case; no
`analyzer/` or `scripts/` edits; all ten primary pulls and all five
reproduction runs exited 0; every `-pre` build succeeded and every `-breaking`
build failed; all five final reports were extracted through the shim
(`bp-extract-*` containers), have 0-symlink source trees, an offline classpath
exit 0, and schema `ok`; the metrics above were computed directly from those
reports; the manual sample was drawn with seed 20261214 and adjudicated with
`javap` on the extracted jars; the report and log hashes above.

**Assumed:** the benchmark metadata's project, library, version and Java fields
are accurate (they were not independently re-verified field by field); the
WSL/tar shim copies bytes faithfully (tested once, 675 files, 0 content
differences) and does not alter analyzer inputs; the pre-registered selection
and ranking are taken as given; `inLibraryScope` is the analyzer's heuristic,
not a manual classification; the manual adjudication is by one AI agent, not a
human or a second adjudicator; and class-file-version incompatibility with the
registered Java 11 toolchain is treated as a real source-compatibility break,
with the strict signature-only sensitivity reported in section 6.6.

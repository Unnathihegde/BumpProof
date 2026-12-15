# Held-out evaluation v2 — pre-registration

Status: **pre-registered, not run.** This document fixes the analyzer version
rule, the cases, the eligibility screening, and the metrics *before* any v2
case is analyzed. No analyzer was run on any selected v2 case while writing
this plan; only case metadata, image pulls, and extraction checks were used.

## 1. Frozen analyzer version

The frozen analyzer is the commit on `main` after **Sessions 2 and 3 merge**
(the `v2/nested-class` and `v2/classfile-version` changes are both merged). No
v2 held-out run may start before that merge is complete.

At freeze time, before the first v2 case is analyzed, record and commit in
this document:

- the full freeze commit SHA (`git rev-parse HEAD`);
- `git rev-parse <freeze>:analyzer` (tree hash);
- `git rev-parse <freeze>:analyzer/src` (tree hash);
- blob hashes of every file under `analyzer/src/main/java/` and
  `analyzer/src/test/java/`.

That commit is the plan's freeze record and must precede the first v2 case run.
It may contain only the recorded hashes and other documentation, never
analyzer changes.

Freeze rule: from the start of the v2 run, no file under `analyzer/` may
change. Documentation, notes, reports and logs may still be committed. If the
`analyzer/src` tree at run time differs from the recorded freeze tree hash, the
run is invalid and must be restarted on the frozen tree. Fixes made after
seeing held-out results — including the `v2/nested-class` and class-file
version work — are development results, not v2 held-out evidence.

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

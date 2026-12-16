# Held-out evaluation v3 — pre-registration

Status: **pre-registered, not run.** This document fixes the analyzer version
rule, the cases, the eligibility screening, and the metrics *before* any v3
case is analyzed. No analyzer was run on any selected v3 case while writing
this plan; only case metadata was read. The nine v2/v1 cases re-run on
`v3/transitive-diff` are **development cases**, not v3 held-out evidence, and
every one of them is excluded below.

## 1. Frozen analyzer version

The frozen analyzer is the commit on `main` after the **`v3/transitive-diff`
merge** (transitive multi-artifact diffing). No v3 held-out run may start
before that merge is complete. The freeze is recorded before any v3 case is
analyzed:

| Freeze record | Value |
|---|---|
| Commit | `5941bf7f2ad03efb07f63b30929f13e8ab6274df` |
| `analyzer/src` tree | `cbeca2dbffa6ba6d81d3867a14bd34c4ae4b7a11` |
| Tag | `v3-merged` |

These are `git rev-parse HEAD` and `git rev-parse HEAD:analyzer/src` on the
`v3/transitive-diff` merge commit on `main`, which is tagged `v3-merged`. They
were recorded **before** the first v3 case is run; no v3 case was analyzed
while preparing this freeze.

Freeze rule: from the start of the v3 run, no file under `analyzer/` may change.
Documentation, notes, reports and logs may still be committed. If
`git rev-parse HEAD:analyzer/src` differs from the recorded tree, the run is
invalid and must be restarted on the frozen tree. Any fix made after seeing v3
results is a development result, not v3 held-out evidence.

The frozen analyzer is expected to carry the development-snapshot limitations
recorded in `docs/design-transitive.md` (static-import artifact attribution,
`@Override` declarations, and chained-call line attribution). Cross-artifact
class moves are handled: a class present in another changed artifact's new jar
is reported as `class_moved` and its uses are unaffected, except that a class
which is also `final` in its new artifact keeps its `extends` uses affected
through a `class_now_final` change. Limitations are not excluded from any
metric: if they cause wrong verdicts on a v3 case, metric 3.3 records them as
errors.

## 2. Case selection rule

Cases come from the BUMP case files in `data/benchmark/`. **No analyzer output,
compiler log, unresolved list, report, or known limitation was consulted for
selection.**

Eligibility, fixed before ranking:

1. `failureCategory == "COMPILATION_FAILURE"` — the analyzer targets compile
   breaks.
2. `updatedDependency.updatedFileType == "JAR"` — the analyzer diffs jars.
3. `updatedDependency.versionUpdateType` is `major`, `minor`, or `patch` — a
   real version bump, not `other`.
4. The commit is **not** any earlier case. Every prior case is excluded:

   Earlier development (7):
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

   V2 held-out, primary (5):
   `f5a34301592bb62474489de79069d7873ffe070e`,
   `17778ff224c38fe03999cac8caa1814b68fd0ef2`,
   `b1a941400d68445d76056ab8833cd6d2e3455954`,
   `5fcd0c3ad7727850c47602b17530dc355e5bd097`,
   `d54b56b91c11f21b97d4903143b04b7c1f10c255`.

   V2 held-out, pre-registered backups (2):
   `88c1f903cede03ff371059cdaf009dab12007043`,
   `3572a1ecc0154c61e05505aed56055b9c5e539a6`.

   V2 screening attempt, never selected (1):
   `4b4c08d502d98d240855013ab76008f5e0243435`.

   The five v2 primaries and the four v1 cases re-run on `v3/transitive-diff`
   (recorded under the post-v2 heading in `docs/evaluation-log.md`) are all in
   the lists above, so no development re-run can become a v3 held-out case.

5. **Environment filter:** the `-pre` and `-breaking` images are both pullable,
   and extraction works on this machine. This filter was applied in v2 during
   selection. For v3, screening has **not** been done yet: it is applied at run
   time in hash order, and a case that fails it is recorded as **not
   evaluable** and replaced from the frozen backup list. Screening is never
   allowed to depend on an analyzer result.

Applying filters 1–4 leaves **64 metadata-eligible cases** (all Java 11) from
the benchmark, of which 35 distinct projects and 41 distinct updated
`group:artifact` coordinates remain.

Ranking is **SHA-256 of `breakingCommit` (hex, ascending)**, the same
deterministic rule as v1 and v2.

Diversity rule applied in rank order: a candidate is skipped if its updated
dependency `groupID:artifactID` or its `projectOrganisation` already appears in
the chosen set. This also excludes organizations and coordinates that appeared
in any prior case.

### Primary cases (run in this order)

| # | Rank (SHA-256 prefix) | Breaking commit | Project | Organisation | Updated library | Version | Type |
|---|---|---|---|---|---|---|---|
| 1 | `263fbf7b4e99` | `40feecdd9c649644668d7c84bb87b73a2b2723ca` | CoursesPortlet | uPortal-Project | `joda-time:joda-time` | 2.1 → 2.12.5 | minor |
| 2 | `27b47cc9f6f2` | `dbdc7d2c4a28a8d65edcd0cdece91c0bc357b869` | ci-sauce | saucelabs | `org.codehaus.plexus:plexus-archiver` | 4.2.7 → 4.4.0 | minor |
| 3 | `28e36ea7628a` | `3f30dfff617fd652412260ecf648a25769a27101` | cdi-test | guhilling | `jakarta.interceptor:jakarta.interceptor-api` | 1.2.5 → 2.0.0 | major |
| 4 | `30351e9ebb46` | `1cc7071371953a7880c2c2c3a5a32c36af7f88f9` | assertj-vavr | assertj | `org.assertj:assertj-core` | 3.22.0 → 3.23.0 | minor |
| 5 | `367b5971d801` | `2f01c46b96a8edf437edf20e6dbd848edcb27085` | depclean | ASSERT-KTH | `org.codehaus.plexus:plexus-utils` | 3.5.1 → 4.0.0 | major |

### Pre-registered backups (environment failure only)

| # | Rank (SHA-256 prefix) | Breaking commit | Project | Organisation | Updated library | Version | Type |
|---|---|---|---|---|---|---|---|
| 6 | `3d9417942fd4` | `0abf7148300f40a1da0538ab060552bca4a2f1d8` | biapi | xdev-software | `net.sf.jasperreports:jasperreports` | 6.18.1 → 6.19.1 | minor |
| 7 | `4377a4835fe8` | `3b4a91979f0d93ca4cbb79e6cfa5029a6b8eaf01` | jtcop | volodya-lombrozo | `org.apache.opennlp:opennlp-tools` | 2.2.0 → 2.3.0 | minor |

Backups are used **only** if a primary case is environment-unusable. They are
never substituted for an analyzer result. The list above is frozen: it will not
be reordered, extended or filtered after results are seen. If more than two
primaries are unusable, the next diverse candidates in hash order
(`45ce4595d850`, `4dc6a0fd177b`, `520c936c123d`, …) are used as further
backups, still in rank order.

## 3. Metrics (defined before running)

Run command per case: `python scripts/analyze.py <sha> --rebuild`, after pulling
the two images for that case. Record wall-clock time and exit code. The report
must be written to `reports/v3-heldout/`.

A case is **multi-artifact** when its report's `inputs.artifacts` list has more
than one entry, and **single-artifact** when that field is absent. The class is
recorded per case before any metric is computed, from the report's provenance
only.

### 3.1 Compiler-error coverage (primary)

From the `-breaking` compiler log, take the unique compiler errors (the same
`uniqueErrors` set the report cross-checks). An error counts as **covered**
when the report has at least one affected use in the error's file and on the
error's line.

Report per case: `covered / uniqueErrors`, plus every miss with file:line and a
classification chosen from: resolver gap, linking/override gap, extraction gap,
out-of-scope artifact, or other. Also report the micro-average
`Σcovered / ΣuniqueErrors`.

**Coverage is reported separately for single-artifact and multi-artifact
cases.** For each class report the per-case table and the micro-average; if a
class is empty in the selected set, say so explicitly rather than pooling it
away. For a multi-artifact case, also record which artifacts changed
(`inputs.artifacts[*].coordinate`, old → new) so the coverage can be read
against the analyzer's actual scope. The overall pooled figure is reported too,
but it never replaces the two class figures.

This measures recall against the compiler. It does not measure precision; that
is metric 3.3.

### 3.2 Unresolved count relative to total uses

The report keeps uses and unresolved symbols as disjoint outcomes of candidate
sites. Report per case:

- `usesTotal`, `unresolvedSymbolsTotal`;
- `unresolvedRate = unresolvedSymbolsTotal / (usesTotal + unresolvedSymbolsTotal)`.

Also report the pooled rate `Σunresolved / (Σuses + Σunresolved)` across the
five primary cases. Unresolved entries are never dropped, so this is a
lower-bound-visible measure of blind spots. List unresolved entries grouped by
cause, and give the same single-artifact / multi-artifact split as metric 3.1.

### 3.3 Manual verdict sample (precision)

Population: all `uses` in the five primary reports, split by `status`
(`affected` / `unaffected`).

Sampling: **stratified by status within each case**, up to **10 affected and
10 unaffected per case**; if a case has fewer than 10 in a stratum, take all of
them. Draw with a single Python `random.Random(20261216)`, processing cases in
the fixed order of section 2 and, within a case, uses in report order. Record
the seed, the drawn ids (`U###`), and the actual sample size per stratum.

Adjudication, using `javap` on the extracted old and new jars plus the source
line:

- **affected is correct** iff the use targets a member/type that is absent from
  the new classpath of the changed artifacts, or whose old signature is not
  source-compatible with it. Presence is judged on the union of all changed
  artifacts' new jars, so a class that merely moved from one changed artifact
  to another still counts as present.
- Consequently, a multi-artifact use tagged with artifact A whose type is
  absent from A's new jar but present in another changed artifact's new jar is
  **incorrect**: the class is on the new classpath and the break is an artefact
  of per-artifact scoping.
- **unaffected is correct** iff the use targets a member/type still present and
  source-compatible on that union.
- A multi-artifact use that was linked to a change from a different artifact is
  **incorrect** by definition, because artifact scoping is part of the v3
  contract.
- Anything ambiguous or unverifiable counts as **incorrect** (conservative).

Report correct/total per status per case, pooled per status, and a Wilson 95%
confidence interval for each pooled proportion. Report the actual sample size;
do not silently top up a short stratum.

### 3.4 Unresolved-in-library-scope count (separate metric)

Count entries in the report's `unresolved` list whose `inLibraryScope` field is
`true`. This is separate from metric 3.2 and is never merged into or subtracted
from `unresolvedSymbolsTotal`. In a multi-artifact report, the library scope is
the union of every changed artifact's packages, so the count naturally covers
the transitive artifacts too.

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

Uses, affected, unaffected, API-change count, artifact count per case,
unresolved-by-cause, in-library vs out-of-library unresolved breakdown, schema
validation, and runtime per case. No pass/fail threshold is set in advance;
results are reported descriptively and any threshold would be post hoc.

## 4. Run protocol

1. Confirm the freeze commit and `analyzer/src` tree hash recorded in section 1
   before and after every batch.
2. Pull both images for case 1, run it, then repeat for cases 2–5.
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
   results, not v3 held-out results.

## 5. What is verified vs assumed

Verified now: the 21 prior commit ids and the one v2 screening attempt are not
in the selected set; filters 1–4 leave 64 Java 11 metadata-eligible cases; the
seven selected cases are the first seven diverse candidates in SHA-256 order
with distinct updated coordinates and distinct organizations; no analyzer run
was made on any selected case, and no selected case appears in
`reports/dev-v3/`.

Assumed: the GHCR images for the seven selected cases are pullable on the run
runner and their offline `-pre` builds behave like the earlier cases; the
benchmark metadata accurately describes each case. These are tested by the run
itself and recorded if they fail. Unlike v2, v3 extraction screening has **not**
been performed before registration; it is part of the run, and only
environment failures may move a primary to a backup.

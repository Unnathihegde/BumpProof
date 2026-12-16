# Design: transitive multi-artifact diffing (v3/transitive-diff)

Status: development design. This change is **post-freeze**: it follows the frozen
v1/v2 evaluations and does not alter any committed held-out report or make a
post-freeze rerun a held-out result.

## Problem

The analyzer currently diffs only the artifact named by the benchmark's
`updatedDependency`. A single version bump can also replace transitive
artifacts (for example, the Spring 6 bump in v2 case `f5a34301` upgrades
`spring-context` alongside `spring-webmvc`). Uses of those transitive classes
are outside the diff and outside the class-file version check.

## Artifact list

The Java analyzer consumes a list of old/new jar pairs; it does not resolve
Maven coordinates itself.

- **Primary artifact**: always taken from the benchmark metadata
  (`updatedDependency.dependencyGroupID:dependencyArtifactID`, old/new
  version). This preserves the existing single-artifact input.
- **Additional artifacts**: `scripts/analyze.py` compares the resolved
  dependency lists of the `-pre` and `-breaking` builds (Maven resolution,
  test scope, JAR artifacts). A dependency present in both resolutions with a
  different version is an additional changed artifact. Only artifacts with a
  real old and new jar are added. The primary pair is never omitted or
  replaced.
- **Identifier**: each pair has an `artifact` id, normally the Maven
  `artifactId` (`spring-webmvc`, `spring-context`). If two changed artifacts
  would have the same artifactId, both use their full `group:artifact`
  coordinate instead, keeping ids unique.
- **Deterministic order**: primary first, then additional artifacts sorted by
  `group:artifact` (then version). This order controls change-id assignment and
  warnings.

### Manifest (additive)

The existing single-pair fields remain valid and unchanged:

```json
"jars": {
  "old": { "path": "...", "sha256": "...", "version": "5.3.24", "bytes": 1, "classMajor": 52 },
  "new": { "path": "...", "sha256": "...", "version": "6.0.4", "bytes": 1, "classMajor": 61 }
}
```

For a multi-artifact bump the manifest may add `jars.artifacts`:

```json
"jars": {
  "old": { "...": "primary old jar (unchanged)" },
  "new": { "...": "primary new jar (unchanged)" },
  "artifacts": [
    {
      "artifact": "spring-webmvc",
      "coordinate": "org.springframework:spring-webmvc",
      "old": { "...": "Jar" },
      "new": { "...": "Jar" }
    },
    {
      "artifact": "spring-context",
      "coordinate": "org.springframework:spring-context",
      "old": { "...": "Jar" },
      "new": { "...": "Jar" }
    }
  ]
}
```

If `jars.artifacts` is absent, or contains only the primary pair, the analyzer
uses the legacy single-artifact path. If it is present with more than one
pair, the first entry must be the primary jar pair from `jars.old`/`jars.new`.

`libraryPackages` in the manifest is the sorted union of packages read from
every changed artifact's old and new jar. The scan scope therefore includes
transitive-artifact packages, not just the primary artifact's packages.

## Analyzer behavior

### Jar diff

`JarDiff` runs the existing japicmp comparison independently for each pair.
All updated artifact old jars are excluded from japicmp's shared classpath so
that an old copy of one changed artifact cannot satisfy references in another.
Each normalized `ApiChange` is tagged with its pair's `artifact` only in the
multi-artifact path. Within a pair the existing sort/deduplication rules are
unchanged. Changes from all pairs are concatenated in artifact order and then
receive globally unique `C###` ids. Synthetic `class_file_version_too_new`
changes are appended after the diff ids, as before.

### Source use attribution

Every resolved use is attributed to the changed artifact whose old jar owns
the use's declaring class (for types: the symbol class; for members: the
resolved declaring type, falling back to the symbol owner). Ownership is read
from each changed artifact's old jar, so `spring-context` classes such as
`@Service`/`@Bean` are attributed to `spring-context` while
`DispatcherServlet`/`WebMvcConfigurer` uses stay with `spring-webmvc`.

If the same class name exists in more than one changed artifact's old jar, the
first artifact in deterministic artifact order (primary first) wins and a
warning names the duplicate class; the analyzer does not silently link it to
both. Uses whose declaring class is not owned by any changed artifact (for
example, a library use outside the added artifact list) keep no artifact tag
and are not linked to a changed artifact in the multi-artifact path.

### Linker

In the multi-artifact path, `Linker` keeps an independent change index per
artifact. A use tagged `artifact=A` can only match changes tagged `artifact=A`
and is only judged with the hierarchy probes built from the updated jars.
A removal of the same class/member signature in artifact B therefore cannot
mark a use of artifact A as affected. The single-artifact constructor remains
the unscoped global index, preserving all existing rules.

Hierarchy probes use all new jars (new probe) or all old jars (old probe) plus
the shared classpath with every updated artifact old jar removed. This allows
cross-artifact references between changed artifacts to resolve while never
falling back to an old updated jar.

### Class-file version check

In the multi-artifact path, `ClassFileVersions` is read once per changed
artifact's new jar. A use is checked against the new jar of the artifact it is
tagged with. A too-new class creates a synthetic change tagged with the same
artifact (deduplicated by artifact + class) and marks the use affected exactly
as in the single-artifact path. Untagged uses are not checked against an
unrelated artifact's jar.

### Report (additive)

- `apiChanges[*].artifact` and `uses[*].artifact`: optional strings. Present
  only in a multi-artifact report; omitted (not `null`) in a single-artifact
  report.
- `inputs.artifacts`: optional array (multi-artifact only) recording each
  `artifact`, `coordinate`, and its `old`/`new` jar info. Omitted in a
  single-artifact report.
- `inputs.jars.old`/`new` and every existing field keep their current shape.

The schema version remains `"1.0.0"`: all additions are optional, so existing
reports and single-artifact reports remain valid under the updated schema.

## Single-artifact byte-compatibility

Single-artifact manifests take the existing code path, not a one-element
multi-artifact path. No `artifact` field, `inputs.artifacts` entry, or new
warning is emitted. Field order, change/use ids, statuses, reasons, warnings,
and all existing sections are unchanged. The only difference between two runs
of the same manifest is the timestamp field `generatedAt`.

## Test plan (written before implementation)

- **T1.1** Manifest with a second artifact pair is accepted; both artifacts are
  diffed and the transitive artifact's API change appears.
- **T1.2** Multi-artifact `apiChanges` carry `artifact` tags and globally
  unique deterministic `C###` ids, with the primary artifact first.
- **T1.3** Uses of a transitive artifact are scanned and tagged with that
  artifact; uses of the primary artifact stay tagged with the primary.
- **T1.4** Linker artifact scoping: a use attributed to artifact A is not
  linked to a removal of the same signature in artifact B.
- **T1.5** Class-file version check uses each use's own artifact's new jar,
  tags the use and synthetic change with that artifact, and does not flag a
  compatible class from another artifact.
- **T1.6** Single-artifact output keeps the legacy shape (no `artifact` or
  `inputs.artifacts` fields) and preserves existing verdicts.
- **T1.7** (added before the follow-up fix) A class that exists in old `lib-a`
  and only in new `lib-b`, and that the project uses, is `unaffected` with
  reason `moved from lib-a to lib-b`, is recorded as `class_moved` owned by
  `lib-a`, and is not recorded as `class_removed`; a class with no new owner
  stays `class_removed` and its use stays `affected`.
- **T1.8** (added after the first adjudication pass, before the finality fix) A
  moved class that is `final` in its new artifact gets a `class_now_final`
  change owned by its old artifact, its `extends` use stays `affected` with
  reason `class is now final`, and its plain type use stays `unaffected`.

Task 2 gates:

- **T2.1** Full Java and Python test suites pass.
- **T2.2** Single-artifact behavior is byte-identical on the existing study
  cases apart from `generatedAt`.
- **T2.3** `ea03` stays `304 / 96 / 208 / 4`, `79/79` and `0e8625` stays
  `21 / 7 / 14 / 19`, `6/8`.
- **T2.4** Existing and new reports validate against the updated schema.

## Task 2 results (development)

Measured on 2026-12-16 in the `v3/transitive-diff` worktree with JDK 25.

- **T2.1 pass.** `mvn -B -f analyzer/pom.xml test`: 47 tests, 0 failures
  (Canon 4, ClassVersionCheck 8, CompilerCrosscheck 2, Linker 17, SourceScan
  10, TransitiveDiff 6). `python -m unittest discover -s tests`: 44 tests, OK.
- **T2.2 pass with one recorded diagnostic-text caveat.** All 11 committed
  `reports/*-analysis.json` cases were re-analyzed from their cached manifests
  with the new jar. Nine are byte-identical to the committed report apart from
  `generatedAt`. Two (`b1a94140…`, `f5a34301…`) differ **only** in
  `unresolved[].reason` for 21 and 6 entries respectively. Every one of those
  entries has the same id, file, line, column, kind, code and
  `inLibraryScope`, and the reports' uses, changes, counts and statuses are
  byte-identical. The differences live inside JavaParser's own exception text,
  which embeds default `Object.toString()` identity hashes and hashed-set
  candidate ordering and is truncated at 300 characters; masking
  `@<hex identity>` leaves 10 of the 27 strings identical, and the rest differ
  only in which candidate declaration appears first before the cut. Running the
  frozen v2 jar (built from `analyzer/src` tree `8610ef99…`) on the same
  manifest reproduces the committed `b1a94140…` report byte-for-byte, so the
  delta comes from the rebuilt analyzer's JVM hash sequence, not from a change
  in linking, scanning or verdicts. No report changes any verdict.
- **T2.3 pass.** `ea03` is unchanged at uses/affected/unaffected/unresolved
  `304 / 96 / 208 / 4` and cross-check `79/79`. `0e8625` is unchanged at
  `21 / 7 / 14 / 19` and `6/8`. Both fresh single-artifact reports omit
  `inputs.artifacts` and carry no `artifact` tag.
- **T2.4 pass.** All 11 committed analysis reports validate against the updated
  schema, as do the 11 fresh single-artifact reports and the multi-artifact
  dev report. Unit tests also reject an artifact entry with a missing
  `coordinate` and one with a missing jar fact.

Task 3 development gates:

- **T3.1** All nine requested development cases (five v2, four v1) rerun to
  reports under `reports/dev-v3/`, schema-valid, with no analyzer edits during
  the rerun.
- **T3.2** Before/after table recorded under the exact evaluation-log heading,
  including case 1 IDS-Messaging-Services compiler coverage before `5/25` and
  after, and the remaining misses with causes.
- **T3.3** Only `reports/dev-v3/` outputs are added; committed held-out
  reports, `README.md`, and `scripts/heldout_metrics.py` logic are untouched.
## Task 3 results (development)

Measured on 2026-12-16 with `python scripts/analyze.py <sha> --refresh
--reports-dir reports/dev-v3` on the implementation above; the analyzer tree
hash used for every report is
`ce39e9000f195eb86cfed90dd2c9fe60527d1739`. The full before/after table, every
remaining miss with its cause, and the scope checks are in
`docs/evaluation-log.md` under *Post-v2 changes (v3/transitive-diff); all of
these cases are now development cases, not held-out evidence*.

- **T3.1 pass.** All nine requested development cases (five v2, four v1)
  produced reports under `reports/dev-v3/`, together with `ea03` and `0e8625`
  as a regression check; all 11 validate against the updated schema. No
  analyzer source changed between or during the reruns.
- **T3.2 pass.** Case 1 IDS-Messaging-Services (`f5a34301`) goes from `5/25`
  to `25/25` compiler-error coverage: 20 of the 25 errors are on lines whose
  uses are tagged `spring-context`, a transitive artifact, and 5 on the
  primary `spring-webmvc`. Pooled over the nine cases, coverage rises from
  `37/86` to `77/86`; the 5 multi-artifact cases go `22/67 -> 62/67` while the
  4 single-artifact cases stay `15/19`. The remaining 9 missed errors are
  listed with causes in the evaluation log; none is fixed in this change.
- **T3.3 pass.** Only `reports/dev-v3/` is added. The committed
  `reports/*-analysis.json`, `README.md`, `scripts/heldout_metrics.py` logic
  and every other committed report are untouched.

Known limitations surfaced by these development runs. Item 1 is fixed in
the follow-up section; items 2-4 remain open in this development snapshot:

1. A class that **moves from one changed artifact to another** was reported as
   removed from its old artifact. In `5fcd0c3a`, `ClassInfo` moves from
   `pitest` to `pitest-entry`, producing 25 false-positive affected uses while
   coverage is unchanged. **Fixed in the follow-up below** (T1.7).
2. **Static-import uses** are not attributed to an artifact (the symbol is
   `owner.member`, not `owner#member`), so a class-file-version change on the
   owner class does not reach them (`8e1f0f08`, `U008`).
3. **`@Override` method declarations** are not uses, so a changed supertype
   method signature is not linked to the overriding method
   (`0e8625f4`, `8e1f0f08`).
4. **Chained call locations**: a use in a multi-line builder chain is
   attributed to the first line, so exact file+line coverage can miss a
   compiler error on a later line of the chain (`d54b56b9`).

## Follow-up: cross-artifact moves (development)

**T1.7, written before the fix:** a class `X` exists in old `lib-a` and only in
new `lib-b`, and the project uses `X` (a type use and a method call). Expected:
both uses `unaffected` with reason `moved from lib-a to lib-b`, a `class_moved`
change owned by `lib-a` whose `newName` is `lib-b`, and no `class_removed` for
`X`. Before the fix the test failed with `expected: <unaffected> but was:
<affected>`; after the fix it passes.

Design: after all per-artifact diffs, `JarDiff` indexes every class name in
every changed artifact's **new** jar (first artifact in report order wins). A
`class_removed` whose fully-qualified name is in that index under a different
artifact is downgraded to `class_moved` (`binaryCompatible` and
`sourceCompatible` true, `newName` = the new owning artifact id). Any other
change attributed to that class and to the old artifact is dropped, because
the class is not part of that artifact's new surface. `Linker` indexes
`class_moved` per artifact and, for type, member and field uses of a moved
class, sets `unaffected` with the moved reason instead of the removal.
Removals with no new owner keep the old `class_removed` path and stay
`affected`. Single-artifact reports take no part in this pass, so their shape
and verdicts are unchanged.

The downgrade must not hide a class-level break. If the class is `final` in
its new artifact and was not final in the old one, the diff also emits a
`class_now_final` change (owned by the old artifact, binary and source
incompatible), and the linker marks `extends` uses of that class `affected`
with reason `class is now final`. This was added after the first adjudication
pass (T1.8, written before the change): `ClassInfo` moves and also becomes
`final`, so the `extends ClassInfo` use in `5fcd0c3a` is genuinely broken and
must not be reported as a clean move.

### Follow-up results (development)

Measured on 2026-12-16 in the `v3/transitive-diff` worktree with JDK 25.

- **T1.7 pass.** Written first and shown failing with `expected: <unaffected>
  but was: <affected>`; after the downgrade it passes, including the
  true-removal half (a class present in no new artifact stays
  `class_removed` and its use stays `affected`).
- **T1.8 pass.** Also written first and shown failing with `expected:
  <affected> but was: <unaffected>`; a moved class that is `final` in its new
  artifact now gets a `class_now_final` change and its `extends` use stays
  `affected`.
- **Suites.** `mvn -B -f analyzer/pom.xml test`: 49 tests, 0 failures.
  `python -m unittest discover -s tests`: 44 tests, OK.
- **All 11 dev reports regenerated** with the final analyzer under
  `reports/dev-v3/` and schema-valid. Outside `5fcd0c3a` there are 0 verdict,
  reason or coverage changes.
- **`5fcd0c3a` before -> after:** `27 / 136 / 4` -> `3 / 160 / 4`
  (affected / unaffected / unresolved), coverage `1/1` unchanged, changes
  `70` -> `71` (5 `class_moved` + 1 `class_now_final` replace 5
  `class_removed`). The 25 former false positives are 24 moved-unaffected uses
  plus the one genuinely broken `extends` use.
- **Determinism.** Two runs of `5fcd0c3a` with the final analyzer produced
  identical `apiChanges` (including `C###` ids), `uses` (including `U###` ids
  and reasons), `summary`, `compilerCrosscheck` and `warnings`; only
  `generatedAt` differs.
- **Adjudication.** 24/24 moved-unaffected uses verified with `javap` and
  source (21 class references, 2 `getName()` calls, 1 constructor call), and
  the 20-use stratified sample of newly affected uses is 20/20 correct; the 20
  jackson uses are 20/20 correctly unaffected. Details are in the evaluation
  log.


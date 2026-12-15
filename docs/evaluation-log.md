# Evaluation log

This log records what the analyzer actually scored on each case, and whether that
case was seen while the linking rules were being developed. The distinction
matters: a case used to tune the rules cannot later be cited as independent
evidence that the rules generalize.

The linking rules in `analyzer/src/main/java/bumpproof/analyzer/Linker.java`
were frozen after the `ea03` work. They were not changed for the `0e8625` run.
One later, post-result correction to constructor linking is recorded under
"Fixes made after seeing results" below.

## First runs

| Case | Project / library | Compiler errors | Covered | Misses | Independent? |
|---|---|---:|---:|---:|---|
| `0e8625f492854a78c0e1ceff67b2abd7e081d42b` | jadler / `org.eclipse.jetty:jetty-server` 8.1.11.v20130520 → 11.0.10 | 8 | 6 | 2 | **Yes** — first analyzer run on this case, no rule tuning |
| `ea03f6488449fcfe8cd0a678b4c64891e1427a32` | JRedisGraph / `redis.clients:jedis` 3.9.0 → 4.3.2 | 79 | 79 | 0 | **No** — rules and expectations were tuned against this case |

### `0e8625` — unseen case

Command: `python scripts/analyze.py 0e8625f49285 --rebuild`

Report: `reports/0e8625f492854a78c0e1ceff67b2abd7e081d42b-analysis.json`

- 1,142 API changes.
- 20 uses: 7 affected, 13 unaffected.
- 95 unresolved symbols, all retained in the report.
- 8 unique compiler errors from `logs/0e8625f492854a78c0e1ceff67b2abd7e081d42b-breaking.log`.
- 6 covered; 2 errors had no affected use on their line:
  - `JadlerHandler.java:25` — `AbstractHandler` survives, but its `handle` method
    became abstract with a changed servlet type. No frozen rule links a new
    abstract method on a surviving superclass to the subclass declaration.
  - `JadlerHandler.java:39` — the `@Override` resolves to the project's own
    method only, so no library-declared super-method is emitted as an `override`
    use.

**6/8 is the only independent error-coverage result recorded so far.**

### `ea03` — tuned case

Report: `reports/ea03f6488449fcfe8cd0a678b4c64891e1427a32-analysis.json`

- 2,949 API changes.
- 299 uses: 95 affected, 204 unaffected.
- 4 unresolved symbols.
- 79 unique compiler errors, 79 covered, 0 missed.

`79/79` is **not** independent: the rules (including receiver-type-removed and
inherited-implementation handling) and the expectation file were developed
against this case's compiler errors. It shows the rules fit the tuning set; it
does not show they generalize.

A rerun on the generalized extraction/scope code produced the same analysis:
same 2,949 changes, 299 uses, 95 affected, 204 unaffected, 4 unresolved, and
79/79 errors covered, with every use record identical. Only provenance changed
(`pre/source` project root, `mainDirs`/`testDirs`, and `jedisJar` →
`libraryJar`).

## Fixes made after seeing results

### `ea03`: `new JedisPool()` was a constructor false positive

The first `ea03` report marked `InstantiationTest.java:33` (`new JedisPool()`)
affected. `javap` shows `JedisPool()` still exists in jedis 4.3.2. The linker
only matched it to the removed `redis.clients.jedis.util.Pool#<init>()` through
the old subtype relation. Constructors are not inherited, so that match was
invalid.

Fix: a `constructor_call` is now matched only against a removed constructor
declared on the class being constructed. The scanner also emits explicit and
implicit `super(...)` calls as `constructor_call` uses against the direct
parent, so a removed parent constructor is still reported while a removed
grandparent constructor is not attributed to the child.

This was found and fixed **after** the first `ea03` and `0e8625` results, so
`ea03` remains a tuned case, not independent evidence.

| Case | Uses | Affected | Unaffected | Compiler errors covered |
|---|---:|---:|---:|---:|
| `ea03` before | 299 | 95 | 204 | 79/79 |
| `ea03` after | 304 | 96 | 208 | 79/79 |
| `0e8625` before | 20 | 7 | 13 | 6/8 |
| `0e8625` after | 21 | 7 | 14 | 6/8 |

Concrete changes:

- `ea03`, `InstantiationTest.java:33` (`new JedisPool()`): affected ->
  unaffected; the removed `Pool#<init>()` no longer matches.
- `ea03`, five new `constructor_call` uses from super calls:
  - `RedisGraphPipeline.java:26` (implicit `Pipeline()`) -> affected,
    `Pipeline#<init>()`.
  - `RedisGraphTransaction.java:28` (`super(client)`) -> affected,
    `Transaction#<init>(Client)`.
  - `JRedisGraphException.java:13`, `:17`, `:21` -> unaffected, the
    `JedisDataException` constructors still exist.
- `0e8625`, one new `constructor_call` use:
  `JadlerHandler.java:33` (implicit `AbstractHandler()`) -> unaffected.
  Affected and covered counts did not change.

### Follow-up: varargs implicit super and unresolved parents

Two further issues were raised after reviewing that fix, both fixed after seeing
the results:

- An implicit `super()` on a parent whose only applicable constructor is
  variadic is now recorded with the constructor the compiler actually selects,
  e.g. `Parent(String...)` -> `Parent#<init>(String[])`, not `Parent#<init>()`.
- If the direct parent type of an implicit `super()` cannot be resolved, the
  scanner now records an unresolved `constructor_call` instead of silently
  skipping the class. A parent that resolves successfully but is outside the
  library is still skipped as before.

Rerunning both cases produced no analysis changes:

| Case | Uses | Affected | Unaffected | Unresolved symbols | Compiler errors covered |
|---|---:|---:|---:|---:|---:|
| `ea03` | 304 | 96 | 208 | 4 | 79/79 |
| `0e8625` | 21 | 7 | 14 | 95 | 6/8 |

The reports were regenerated, but every use, status, unresolved symbol and
compiler-crosscheck result is identical to the previous run.

A removed constructor is still treated as a signature-level match: the analyzer
does not simulate overload resolution to decide whether a different constructor
could accept the same call. That is the same limitation as method calls, so
"affected" means the exact old signature is gone or unreachable, not that javac
will certainly reject the line.

### Follow-up: ambiguous varargs implicit super

An implicit `super()` with no zero-argument constructor and more than one
applicable variadic parent constructor used to take the first match (whichever
constructor the solver returned first). It now records an unresolved
`constructor_call` with an `ambiguous implicit super()` reason instead of
choosing one.

Regression test: `Parent(Object...)` and `Parent(String...)`, with
`class Child extends Parent {}`. Before the fix the scan produced a
`Parent#<init>(Object[])` use; now it produces no constructor use and one
unresolved entry.

Rerunning both cases produced no analysis changes:

| Case | Uses | Affected | Unaffected | Unresolved symbols | Compiler errors covered |
|---|---:|---:|---:|---:|---:|
| `ea03` | 304 | 96 | 208 | 4 | 79/79 |
| `0e8625` | 21 | 7 | 14 | 95 | 6/8 |

The regenerated reports contain the same uses, statuses, unresolved symbols and
compiler-crosscheck results as the run before this fix.

### Follow-up: resolve JDK `com.sun.net.httpserver` in the scan (Group A)

The 76 `jadler-jdk` unresolved entries were caused by the default
`ReflectionTypeSolver`, which is JRE-only and accepts only `java.` / `javax.`
names. The fix adds a package-narrow solver for the JDK's
`com.sun.net.httpserver` package. It deliberately does **not** use
`ReflectionTypeSolver(false)`: a non-JDK class that exists only on the
analyzer's own classpath must stay unresolved. That is guarded by
`analyzerClasspathTypesStayUnresolved`; `jdkHttpServerTypesResolve` failed
before the fix and passes after it.

Reruns:

| Case | Uses | Affected | Unaffected | Unresolved | Compiler errors covered |
|---|---:|---:|---:|---:|---:|
| `ea03` | 304 | 96 | 208 | 4 | 79/79 |
| `0e8625` before | 21 | 7 | 14 | 95 | 6/8 |
| `0e8625` after | 21 | 7 | 14 | 19 | 6/8 |

`ea03` did not change at all. In `0e8625`:

- 76 Group A unresolved entries disappeared.
- No use was added or removed, and no verdict changed. Affected stays 7 and
  unaffected stays 14.
- The remaining 19 unresolved entries are exactly the three other groups:
  3 fully-qualified-name failures, 8 Hamcrest generic-equivalence failures,
  and 8 fluent-chain failures. None mentions Jetty.
- The 8 generic-equivalence entries remain at the same lines and kinds, but
  their exception text changed from an `Iterable`-first list to an
  `Object`-first list. This is a message/order change in the same JavaParser
  failure, not a new unresolved node.
- Coverage is unchanged at 6/8. The two misses are the Jetty
  override/class-level gaps, not resolver gaps.

Known limitations, deliberately not fixed: Groups B, C and D above, and the
two coverage misses at `JadlerHandler.java:25` and `:39`.

## Frozen version for held-out evaluation

The analyzer is frozen at commit
**`5609f820ff12e32b07eecd98cf58dcc104e71a95`** (`5609f82`). The
`analyzer/src` tree at that commit is
`f9ec4b2d29cd8477baef689ad412ee67ff082bd5`. The case list, selection rule and
metrics were fixed before any held-out run in
[`docs/heldout-evaluation.md`](heldout-evaluation.md); nothing under
`analyzer/` changes once that run starts.

### Held-out run result (2026-12-15)

Four of the seven pre-registered cases were evaluable; three failed for
environment/eligibility reasons (symlink privilege, offline Maven classpath,
empty `spring-boot-starter` jar), and the pre-registered backup `5b90` filled
the fourth slot. Frozen tree unchanged before/after.

| Case | Project | Uses | Affected | Unaffected | Unresolved | Errors covered |
|---|---|---:|---:|---:|---:|---:|
| `115827c6` | dropwizard-pac4j | 5 | 4 | 1 | 10 | 3/6 |
| `c7c9590a` | scoverage-maven-plugin | 4 | 1 | 3 | 5 | 0/3 |
| `8e1f0f08` | jooq-meta-postgres-flyway | 10 | 0 | 10 | 1 | 0/30 |
| `5b90c67e` | LPVS | 9 | 0 | 9 | 953 | 0/4 |
| **Pooled** | | **28** | **5** | **23** | **969** | **3/43 (7.0%)** |

Manual verdict sample (seed `20261214`; all 28 uses fell in the strata):
affected 5/5 correct, unaffected 22/23 correct (one confirmed false negative:
`115827` `U004`, `javax.servlet.FilterRegistration.Dynamic` marked unaffected
although the new jar has only `jakarta.servlet.FilterRegistration$Dynamic`).
The 34 misses in `8e1f` and `5b90` are Java 17 class-file version failures;
3 misses in `c7c959` are an out-of-scope transitive doxia package; 3 misses in
`115827` are indirect/overload/enum-reference gaps. Details, every missed line,
unresolved breakdown and Wilson intervals are in
[`docs/heldout-evaluation.md`](heldout-evaluation.md). No analyzer changes were
made while the held-out run was in progress; the later post-freeze development
fix below is not part of the held-out result.

### Post-freeze development result: nested-class names (`v2/nested-class`)

**Development results, not held-out evidence.** These reruns were made after
seeing the held-out evaluation and after changing `Canon`/`Linker` name
matching. The four held-out reports and `ea03`/`0e8625` were regenerated with
`python scripts/analyze.py <sha> --rebuild` on the post-freeze branch.

Fix: a source use reports nested classes with the dotted source name
`Outer.Inner`, while japicmp reports the binary name `Outer$Inner`. `Canon`
now maps `$` to `.` for class-name matching (exact top-level names are
unchanged), and `Linker` normalizes removed-class/interface/field and member
signature owners before matching. A regression test for
`javax.servlet.FilterRegistration.Dynamic` vs removed
`javax.servlet.FilterRegistration$Dynamic` failed before the fix and passes
after; tests also pin that the enclosing top-level class and a different
nested class are not flagged by a nested-class removal.

| Case | Uses before → after | Affected before → after | Unaffected before → after | Unresolved | Compiler errors covered |
|---|---:|---:|---:|---:|---:|
| `115827c6` (dropwizard-pac4j) | 5 → 5 | 4 → 5 | 1 → 0 | 10 → 10 | 3/6 → 3/6 |
| `c7c9590a` (scoverage-maven-plugin) | 4 → 4 | 1 → 1 | 3 → 3 | 5 → 5 | 0/3 → 0/3 |
| `8e1f0f08` (jooq-meta-postgres-flyway) | 10 → 10 | 0 → 0 | 10 → 10 | 1 → 1 | 0/30 → 0/30 |
| `5b90c67e` (LPVS) | 9 → 9 | 0 → 0 | 9 → 9 | 953 → 953 | 0/4 → 0/4 |
| `ea03f648` (JRedisGraph) | 304 → 304 | 96 → 96 | 208 → 208 | 4 → 4 | 79/79 → 79/79 |
| `0e8625f4` (jadler) | 21 → 21 | 7 → 7 | 14 → 14 | 19 → 19 | 6/8 → 6/8 |

Every changed verdict (one across all six cases):

- **`115827` `U004`** (`J2EHelper.java:76`,
  `javax.servlet.FilterRegistration.Dynamic`): **unaffected → affected**,
  now linked to `C089` (`class_removed
  javax.servlet.FilterRegistration$Dynamic`). Reason changed from "type still
  exists in the new jar" to "type javax.servlet.FilterRegistration.Dynamic no
  longer exists in the new jar". No other use, status, unresolved entry,
  API-change count, or compiler-crosscheck result changed on any of the six
  cases. `apiChanges` and `unresolved` were byte-identical in all six reports.

## Caveats

- Error coverage measures recall against the compiler, not precision. The 14
  `ea03` affected uses with no compiler error on their line were audited
  separately: 11 have a surviving member or constructor in the new hierarchy
  and look like false positives, while 3 (`U093`, `U094`, `U138`) are genuinely
  broken by removed types/members.
- Unresolved symbols are never dropped. After the Group A fix, `0e8625` has 19:
  3 fully-qualified-name failures, 8 Hamcrest generic-equivalence failures, and
  8 fluent-chain failures. None can hide a Jetty use.

## Post-freeze v2 changes; held-out cases are now development cases, not held-out evidence

Branch `v2/classfile-version` adds an additive post-link check for uses of
library classes whose class-file major in the **new** jar is higher than the
project's target Java version. The target comes from `case.javaVersion`
(`"11"` maps to major `55`). `ClassFileVersions` reads the 8-byte `CAFEBABE`
header of each class entry in the new jar, resolves nested classes through
their `Outer$Inner` binary name, and selects multi-release
`META-INF/versions/N` entries for the target Java feature. `ClassVersionCheck`
runs after the existing `Linker` rules: existing API-change verdicts win, a
too-new class marks the use `affected` with reason
`class file version 61 > target 55` and a synthetic
`class_file_version_too_new` API change appended after existing diff ids, and
compatible classes keep their status, reason and changes. Each use also gains
the additive `classFileVersion` field (major as a string, `"unknown"` for an
unreadable header with a warning, or `null` when absent/not checked). See
[`docs/analysis-schema.md`](analysis-schema.md).

The four previously held-out cases are now **development cases used to tune
this change**. The before/after numbers below are tuned development results and
are **not held-out evidence**. The original frozen run remains recorded above.

### Reruns: tuned development cases and study cases

| Case | Stage | Uses | Affected | Unaffected | Unresolved | Compiler errors covered |
|---|---|---:|---:|---:|---:|---:|
| `115827` | before | 5 | 4 | 1 | 10 | 3/6 |
| `115827` | after | 5 | 4 | 1 | 10 | 3/6 |
| `c7c959` | before | 4 | 1 | 3 | 5 | 0/3 |
| `c7c959` | after | 4 | 1 | 3 | 5 | 0/3 |
| `8e1f` | before | 10 | 0 | 10 | 1 | 0/30 |
| `8e1f` | after | 10 | 10 | 0 | 1 | 9/30 |
| `5b90` | before | 9 | 0 | 9 | 953 | 0/4 |
| `5b90` | after | 9 | 9 | 0 | 953 | 4/4 |
| **Pooled development cases** | **before** | **28** | **5** | **23** | **969** | **3/43 (7.0%)** |
| **Pooled development cases** | **after** | **28** | **24** | **4** | **969** | **16/43 (37.2%)** |
| `ea03` | before | 304 | 96 | 208 | 4 | 79/79 |
| `ea03` | after | 304 | 96 | 208 | 4 | 79/79 |
| `0e8625` | before | 21 | 7 | 14 | 19 | 6/8 |
| `0e8625` | after | 21 | 7 | 14 | 19 | 6/8 |

Resolved uses, unresolved counts, API-change ids, and compiler coverage were
otherwise unchanged. `ea03` and `0e8625` had no verdict, reason, change-list,
API-change, unresolved or compiler-crosscheck changes; their uses only gained
`classFileVersion` values where the class was found in the new jar. `115827`
and `c7c959` also had no verdict/reason/change changes (`c7c959` now records
`classFileVersion: "51"` on all 4 uses, which is compatible with target 55;
`115827`'s `javax.servlet` classes are absent from the new `jakarta.servlet`
jar, so the existing API diff remains authoritative and the field is `null`).

Every changed verdict in the two affected cases:

- **`8e1f` (10 unaffected -> affected), new jar major 61 vs target 55:**
  - `U001` import `org.jooq.meta.postgres.PostgresDatabase` at
    `PostgresDDLDatabase.java:16`, `U002` constructor
    `PostgresDatabase#<init>()` and `U003` `extends PostgresDatabase` at
    line 38 -> `affected`, reason `class file version 61 > target 55`, linked to
    synthetic change `C194` (`oldName=org.jooq.meta.postgres.PostgresDatabase`).
  - `U004` and `U005` (`AbstractDatabase#getProperties()` at lines 59 and 78),
    `U006` (`getBasedir()` line 84), `U007` (`getProperties()` line 88),
    `U008` (`getProperties()` line 97), `U009`
    (`setConnection(Connection)` line 109), `U010` (`close()` line 126) ->
    `affected` with the same reason, linked to `C195`
    (`oldName=org.jooq.meta.AbstractDatabase`).
  - Coverage rose 0/30 -> 9/30 because the 10 uses are on 9 distinct compiler
    error lines; the remaining 21 compiler errors are not uses of the flagged
    library classes.
- **`5b90` (9 unaffected -> affected), new jar major 61 vs target 55:**
  - `U001` import `org.springframework.core.task.TaskExecutor`
    (`LicensePreValidationSystem.java:15`), `U002` type reference at line 37,
    `U008` import (`LicensePreValidationSystemTest.java:14`) and `U009` type
    reference at line 32 -> `affected`, reason
    `class file version 61 > target 55`, linked to `C283`.
  - `U003` import `org.springframework.util.StringUtils`
    (`GitHubWebhooksController.java:27`), `U004` and `U005`
    `StringUtils#hasText(String)` at lines 95 and 104 -> `affected` with the
    same reason, linked to `C284`.
  - `U006` import `org.springframework.util.FileSystemUtils`
    (`LPVSFileUtil.java:15`) and `U007`
    `FileSystemUtils#deleteRecursively(File)` at line 119 -> `affected` with
    the same reason, linked to `C285`.
  - Coverage rose 0/4 -> 4/4; all 4 compiler errors now have affected uses.

All 28 pooled uses in the four development cases now have final statuses
(24 affected, 4 unaffected); unresolved symbols stay at 969 and were not
dropped or reclassified. Tests run after the change: Java `mvn test` 37/37 and
Python `unittest discover` 38/38, both passing. This table describes the
`v2/classfile-version` branch on its own; the combined `main` after merging both
v2 branches is recorded below.

### Integration on main (`v2/classfile-version` + `v2/nested-class`)

After merging both v2 branches into `main`, the same six development reports
were regenerated with the combined analyzer using `python scripts/analyze.py
<sha> --rebuild` for the first case and the rebuilt jar for the rest. Both
post-freeze fixes now apply together: `115827` gains the nested-class verdict
change (`U004` unaffected -> affected), while `8e1f` and `5b90` gain the
class-file version verdicts. Pooled four development cases: 28 uses, 25
affected, 3 unaffected, 969 unresolved; compiler-error coverage is 16/43
(37.2%) (`115827` 3/6, `c7c959` 0/3, `8e1f` 9/30, `5b90` 4/4). `ea03` and
`0e8625` keep their affected/unaffected counts and unresolved/coverage counts;
their uses only carry the additive `classFileVersion` field. These remain
development results on the four former held-out cases, not held-out evidence.
Tests after the merge: Java `mvn test` 41/41 and Python `unittest discover`
38/38, both passing.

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

## Caveats

- Error coverage measures recall against the compiler, not precision. The 14
  `ea03` affected uses with no compiler error on their line were audited
  separately: 11 have a surviving member or constructor in the new hierarchy
  and look like false positives, while 3 (`U093`, `U094`, `U138`) are genuinely
  broken by removed types/members.
- Unresolved symbols are never dropped. On `0e8625` they are almost entirely
  JDK `com.sun.net.httpserver` types, project DSL/types, and Hamcrest generics;
  none can hide a Jetty use.

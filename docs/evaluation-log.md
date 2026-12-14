# Evaluation log

This log records what the analyzer actually scored on each case, and whether that
case was seen while the linking rules were being developed. The distinction
matters: a case used to tune the rules cannot later be cited as independent
evidence that the rules generalize.

The linking rules in `analyzer/src/main/java/bumpproof/analyzer/Linker.java`
were frozen after the `ea03` work. They were not changed for the `0e8625` run.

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

## Caveats

- Error coverage measures recall against the compiler, not precision. The 14
  `ea03` affected uses with no compiler error on their line were audited
  separately: 11 have a surviving member or constructor in the new hierarchy
  and look like false positives, while 3 (`U093`, `U094`, `U138`) are genuinely
  broken by removed types/members.
- Unresolved symbols are never dropped. On `0e8625` they are almost entirely
  JDK `com.sun.net.httpserver` types, project DSL/types, and Hamcrest generics;
  none can hide a Jetty use.

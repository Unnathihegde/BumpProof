# Limitations

This document records known limitations of BumpProof's static analyzer.
Historical snapshot counts and evaluation tables are in [docs/history.md](history.md).

## `affected` means signature removed or changed, not "will fail to compile"

`affected` is a signature-level relation between a source use and a normalized
API change. It means the referenced old type or signature was removed or
changed under the linking rules; it does **not** mean `javac` will certainly
reject the line (`docs/analysis-schema.md:88-96`). A surviving overload or
constructor can still accept the same call, so an affected use may have no
compiler error on its line. Conversely, a compiler error can occur on a line
with no affected use; that is a coverage miss, not a contradiction
(`docs/analysis-schema.md:88-96`; `docs/analysis-schema.md:158-168`).

The rules in `docs/analysis-schema.md:118-144` and
`analyzer/src/main/java/bumpproof/analyzer/Linker.java:81-182` mark a use
affected when, for example, its declaring type, receiver type, field, interface,
or method signature was removed, or when a return/parameter type changed. The
compiler cross-check is deliberately one-directional recall coverage: an error
is covered when at least one affected use is on the same file and line, not when
every affected use is a compiler error
(`docs/analysis-schema.md:153-174`;
`analyzer/src/main/java/bumpproof/analyzer/CompilerCrosscheck.java:27-107`).

Two related normalization details also limit precision:

- Parameter types are erased to simple names, so two overloads that differ only
  by parameter package collide in signature comparison
  (`docs/analysis-schema.md:61-64`).
- Renames are not inferred; a disappearing type and an appearing type are
  separate API-change records (`docs/analysis-schema.md:66-67`).

## Unresolved entries and groups A–D

Every node that fails symbol resolution is recorded in the report's
`unresolved` array rather than dropped, with `file`, `line`, `column`, `kind`,
`code`, exception `reason`, and `inLibraryScope`. A report may legally contain
zero unresolved symbols; the normal failure path is the `unresolved` array, not
an `unresolved` use status (`docs/analysis-schema.md:146-151`;
`docs/analysis-schema.md:95-96`). The scanner records failed resolutions for
types, calls, constructors, fields, annotations, and implicit super calls rather
than silently skipping them
(`analyzer/src/main/java/bumpproof/analyzer/SourceScan.java:112-158`;
`docs/evaluation-log.md:101-112`).

The `0e8625` diagnosis ([docs/history.md](history.md)) groups unresolved entries by cause:

| Group | Cause | Status |
|---|---|---|
| A | JDK `com.sun.net.httpserver` types were rejected by the default `ReflectionTypeSolver`, which is JRE-only (`java.` / `javax.`) | **Fixed.** A package-narrow `ClassLoaderTypeSolver` for `com.sun.net.httpserver` was added (`JdkHttpServerTypeSolver.java`; `ScanSolver.java:20-22`), while keeping analyzer-classpath types unresolved (`SourceScanTest.analyzerClasspathTypesStayUnresolved`). |
| B | JavaParser fails to resolve a fully qualified type or field name because its qualified-name path tries to resolve the package prefix as a type and gives up | **Known limitation, not fixed.** |
| C | JavaParser generic type-equivalence failure (`IllegalStateException`) around nested wildcard `Matcher<? super ...>` shapes | **Known limitation, not fixed.** |
| D | JavaParser failure on long generic/fluent call chains mixing a project DSL with Hamcrest matchers | **Known limitation, not fixed.** |

## Coverage misses at `@Override` and abstract-method parameter-package changes

The two `0e8625` compiler errors not covered by an affected use are at
`JadlerHandler.java:25` and `JadlerHandler.java:39` (neither is an unresolved-symbol gap):

- **`JadlerHandler.java:25`:** `JadlerHandler` fails to override `AbstractHandler.handle(...)` because the new `AbstractHandler` declares `handle` with `jakarta.servlet` parameters instead of `javax.servlet`. Signature canonicalization erases parameter packages, and no rule links a new abstract method on a surviving superclass to the subclass declaration.
- **`JadlerHandler.java:39`:** `@Override` fails because the old-library declaration is gone, but the `@Override` scan resolves only to the project's own method and emits no `override` use.

## Constructor-overload limitation

Constructors are not inherited. A `new C(...)` call is judged only against
constructors declared on `C`, and an explicit or implicit `super(...)` call is
judged only against constructors declared on the direct parent
(`docs/analysis-schema.md`; `Linker.java:134-145`).

A removed constructor is still treated as a **signature-level** match: the
analyzer does not simulate overload resolution to decide whether a different
constructor could accept the same call (`docs/analysis-schema.md`).

Related constructor handling:

- Explicit and implicit `super(...)` calls are emitted as `constructor_call`
  uses against the direct parent (`SourceScanTest.java:68-102`).
- An implicit `super()` on a parent whose only applicable constructor is
  variadic records the array signature (`Parent(String...)` -> `Parent#<init>(String[])`)
  (`SourceScanTest.java:129-156`).
- If there is no zero-argument constructor and more than one variadic parent
  constructor is applicable, the implicit `super()` is recorded as an
  unresolved `constructor_call` (`SourceScanTest.java:158-186`).
- If the direct parent of an implicit `super()` cannot be resolved, the scanner
  records an unresolved `constructor_call` (`SourceScanTest.java:224-240`).

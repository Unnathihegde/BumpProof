# Limitations

This document records known limitations of BumpProof and its frozen analyzer
(`5609f82`; `docs/heldout-evaluation.md:7-25`). It is based on the existing
documentation and code; where the existing diagnosis gives snapshot counts,
those are left in `docs/0e8625-unresolved-diagnosis.md` rather than repeated
here.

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

The `0e8625` diagnosis groups the unresolved entries by cause
(`docs/0e8625-unresolved-diagnosis.md:16-26`):

| Group | Cause | Status |
|---|---|---|
| A | JDK `com.sun.net.httpserver` types were rejected by the default `ReflectionTypeSolver`, which is JRE-only (`java.` / `javax.`) | **Fixed.** A package-narrow `ClassLoaderTypeSolver` for the JDK HTTP server package was added to the scan solver (`analyzer/src/main/java/bumpproof/analyzer/JdkHttpServerTypeSolver.java`; `analyzer/src/main/java/bumpproof/analyzer/ScanSolver.java:20-22`). It deliberately does not use `ReflectionTypeSolver(false)`, so types that exist only on the analyzer's own classpath stay unresolved; that is guarded by the `analyzerClasspathTypesStayUnresolved` test (`analyzer/src/test/java/bumpproof/analyzer/SourceScanTest.java:188-222`; `docs/evaluation-log.md:153-162`). |
| B | JavaParser fails to resolve a fully qualified type or field name because its qualified-name path tries to resolve the package prefix as a type and gives up (e.g. `net.jadler.Request` or `java.util.concurrent.TimeUnit.MILLISECONDS`) | **Known limitation, not fixed.** A fallback only on the exception path is proposed in the diagnosis (`docs/0e8625-unresolved-diagnosis.md:54-70`; `docs/0e8625-unresolved-diagnosis.md:134-139`). |
| C | JavaParser generic type-equivalence failure (`IllegalStateException`) around Hamcrest `Matcher<? super Iterable<? extends String>>` shapes in project code | **Known limitation, not fixed** (`docs/0e8625-unresolved-diagnosis.md:72-87`; `docs/0e8625-unresolved-diagnosis.md:140-142`). |
| D | JavaParser failure on long generic/fluent call chains mixing the project DSL with Hamcrest matchers | **Known limitation, not fixed** (`docs/0e8625-unresolved-diagnosis.md:89-101`; `docs/0e8625-unresolved-diagnosis.md:140-142`). |

After the Group A fix, the existing evaluation log records that the remaining
unresolved entries in `0e8625` are Groups B, C, and D, with no use added or
removed and no verdict changed; the exact snapshot counts are in
`docs/0e8625-unresolved-diagnosis.md` and `docs/evaluation-log.md`. Groups B, C,
and D and the two coverage misses below are deliberately not fixed
(`docs/evaluation-log.md:172-188`).

## The two coverage misses

The two compiler errors not covered by an affected use are at
`JadlerHandler.java:25` and `JadlerHandler.java:39`. Neither is an
unresolved-symbol gap
(`docs/0e8625-unresolved-diagnosis.md:103-124`;
`docs/evaluation-log.md:30-36`).

- **`JadlerHandler.java:25`.** The compiler reports that `JadlerHandler` is not
  abstract and does not override the abstract `handle(...)` method in
  `AbstractHandler`. On that line the `extends AbstractHandler` use and the
  implicit `AbstractHandler#<init>()` super-constructor use are both
  `unaffected`; there is no unresolved entry at that line. The Jetty 11
  `Handler`/servlet-package change removes
  `org.eclipse.jetty.server.Handler#handle(String,Request,HttpServletRequest,HttpServletResponse)`
  while the new `AbstractHandler` declares `handle` with `jakarta.servlet`
  parameter types. Signature canonicalization erases the `javax`/`jakarta`
  package, so the diff records the new declaration as an added method rather
  than a matching change. No frozen rule links a new abstract method on a
  surviving superclass to the subclass declaration/class-level error
  (`docs/0e8625-unresolved-diagnosis.md:103-124`;
  `docs/evaluation-log.md:30-36`).
- **`JadlerHandler.java:39`.** The compiler reports that the method does not
  override or implement a method from a supertype, but the line has no use and
  no unresolved entry. The `@Override` scan finds no old-library declaration for
  the project method (it resolves only to the project's own method), so it emits
  no `override` use (`docs/evaluation-log.md:30-36`;
  `docs/0e8625-unresolved-diagnosis.md:112-124`).

Both misses are a linking/coverage gap in the Jetty path, not a resolver gap.
Covering them would require an `override`/class-level rule for a removed
supertype method whose replacement changed parameter packages, not a resolver
change (`docs/0e8625-unresolved-diagnosis.md:143-145`;
`docs/evaluation-log.md:184-188`).

## Constructor-overload limitation

Constructors are not inherited. A `new C(...)` call is judged only against
constructors declared on `C`, and an explicit or implicit `super(...)` call is
judged only against constructors declared on the direct parent
(`docs/analysis-schema.md:107-116`;
`analyzer/src/main/java/bumpproof/analyzer/Linker.java:134-145`). This fixed the
earlier `new JedisPool()` false positive, where a removed constructor on the
superclass `Pool` had been matched to a call constructing `JedisPool`
(`docs/evaluation-log.md:62-76`;
`analyzer/src/test/java/bumpproof/analyzer/LinkerTest.java:156-177`).

A removed constructor is still treated as a **signature-level** match: the
analyzer does not simulate overload resolution to decide whether a different
constructor could accept the same call. Thus "affected" means the exact old
signature is gone or unreachable, not that `javac` will certainly reject the
line (`docs/evaluation-log.md:124-128`;
`docs/analysis-schema.md:134-140`).

Related constructor handling:

- Explicit and implicit `super(...)` calls are emitted as `constructor_call`
  uses against the direct parent, so a removed parent constructor is reported
  while a removed grandparent constructor is not attributed to the child
  (`docs/evaluation-log.md:70-74`;
  `analyzer/src/test/java/bumpproof/analyzer/SourceScanTest.java:68-102`).
- An implicit `super()` on a parent whose only applicable constructor is
  variadic records the constructor the compiler selects, with the array
  signature (`Parent(String...)` -> `Parent#<init>(String[])`)
  (`docs/analysis-schema.md:110-116`;
  `analyzer/src/test/java/bumpproof/analyzer/SourceScanTest.java:129-156`).
- If there is no zero-argument constructor and more than one variadic parent
  constructor is applicable, the implicit `super()` is ambiguous and is recorded
  as an unresolved `constructor_call` instead of picking one
  (`docs/evaluation-log.md:130-141`;
  `analyzer/src/test/java/bumpproof/analyzer/SourceScanTest.java:158-186`).
- If the direct parent of an implicit `super()` cannot be resolved, the scanner
  records an unresolved `constructor_call` instead of silently skipping the
  class (`docs/evaluation-log.md:101-112`;
  `analyzer/src/test/java/bumpproof/analyzer/SourceScanTest.java:224-240`).

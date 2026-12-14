# `0e8625` unresolved-symbol diagnosis

Snapshot: `reports/0e8625f492854a78c0e1ceff67b2abd7e081d42b-analysis.json`
after commit `bb13122`.

- 21 uses: 7 affected, 14 unaffected.
- 95 unresolved entries.
- Target library: `org.eclipse.jetty:jetty-server`
  8.1.11.v20130520 -> 11.0.10.

Each entry was grouped from the actual exception and the source node that
failed. "Imports the target library" means the file imports an
`org.eclipse.jetty` package. "Could hide a Jetty use" means the unresolved node
or its line could be a reference to a changed or removed Jetty type/member.

## Groups

| Group | Root cause | Count | Example | Files import Jetty? | Could hide a changed/removed Jetty API use? |
|---|---|---:|---|---|---|
| A | JDK `com.sun.net.httpserver` types are filtered out by `ReflectionTypeSolver` | 76 | `jadler-jdk/.../JdkHandler.java:32` | No | No |
| B | JavaParser fails to resolve a fully qualified type/field name | 3 | `jadler-all/.../StubbingIntegrationTest.java:546` | One file (`JadlerHandler.java`), but the node is `net.jadler.Request` | No |
| C | JavaParser generic type-equivalence failure (`IllegalStateException`) | 8 | `jadler-core/.../HeaderRequestMatcherTest.java:47` | No | No |
| D | JavaParser failure on long generic/fluent call chains | 8 | `jadler-all/.../StubbingIntegrationTest.java:255` | No | No |
| | **Total** | **95** | | | |

No unresolved entry's `code` or `reason` mentions `jetty` or `org.eclipse`.

## A. JDK `com.sun.net.httpserver` — 76

All entries are in the five `jadler-jdk` files. Every exception names
`HttpExchange`, `HttpServer`, `Headers`, or `HttpHandler`, or names a receiver
whose type depends on one of them:

- `jadler-jdk/src/main/java/net/jadler/stubbing/server/jdk/JdkHandler.java` (7)
- `jadler-jdk/src/main/java/net/jadler/stubbing/server/jdk/JdkStubHttpServer.java` (6)
- `jadler-jdk/src/main/java/net/jadler/stubbing/server/jdk/RequestUtils.java` (15)
- `jadler-jdk/src/test/java/net/jadler/stubbing/server/jdk/JdkHandlerTest.java` (33)
- `jadler-jdk/src/test/java/net/jadler/stubbing/server/jdk/RequestUtilsTest.java` (15)

Example: `JdkHandler.java:32`, `public void handle(final HttpExchange httpExchange)`,
`UnsolvedSymbolException: Unsolved symbol : HttpExchange`.

Cause: `AnalyzerMain` uses `new ReflectionTypeSolver()`, whose default
`jreOnly=true` only accepts names starting with `java.` or `javax.`
(verified with `javap` against JavaParser 3.26.4). `com.sun.net.httpserver` is
in the `jdk.httpserver` module, so the solver rejects it before the jar source
solvers are tried. `Class.forName("com.sun.net.httpserver.HttpExchange")` works
on the analyzer JVM, so this is the solver filter, not a missing JDK class.

These files do not import Jetty. They use the JDK HTTP server as an alternative
server implementation (`jadler-jdk`), plus project types, Mockito, Hamcrest and
commons-io. None of the 76 nodes is a Jetty use.

## B. Fully qualified names JavaParser cannot resolve — 3

- `StubbingIntegrationTest.java:546` and `JadlerHandler.java:43`:
  `net.jadler.Request`, reported as `Unsolved symbol : net.jadler`.
- `jadler-core/src/main/java/net/jadler/stubbing/Stubbing.java:202`:
  `java.util.concurrent.TimeUnit.MILLISECONDS`, reported as
  `Unsolved symbol in java.util.concurrent.TimeUnit : java.util.concurrent`.

The symbols exist (project source / JDK), and unqualified uses of the same
symbols resolve elsewhere. The failure is in JavaParser's qualified-name path:
it tries to resolve the package prefix (`net.jadler`, `java.util.concurrent`)
as a type and gives up before the actual type. This is a parser/solver
limitation, not a missing classpath jar.

`JadlerHandler.java` does import Jetty, but this node is `net.jadler.Request`.
Its line also uses the project class `RequestUtils`. It is not a Jetty use.
The other two files do not import Jetty.

## C. Generic type equivalence — 8

Four entries each in:

- `jadler-core/src/test/java/net/jadler/matchers/HeaderRequestMatcherTest.java`
- `jadler-core/src/test/java/net/jadler/matchers/ParameterRequestMatcherTest.java`

Example: `HeaderRequestMatcherTest.java:47`,
`assertThat(requestHeader(HEADER_NAME, mockMatcher).retrieveValue(req), ...)`,
`IllegalStateException: Equivalent types are: [ReferenceType{java.lang.Iterable,
...`.

JavaParser cannot prove equivalence for the Hamcrest
`Matcher<? super Iterable<? extends String>>` shapes around the project's
`retrieveValue` result. The files do not import Jetty, and the unresolved nodes
are project/Hamcrest calls.

## D. Long generic/fluent call chains — 8

- `jadler-all/src/test/java/net/jadler/StubbingIntegrationTest.java` (4)
- `jadler-all/src/test/java/net/jadler/VerificationIntegrationTest.java` (4)

Example: `StubbingIntegrationTest.java:255`, the chain starting at
`onRequest().havingHeader(...)...`, with
`UnsolvedSymbolException: Unsolved symbol in onRequest().//hdr1 ...` (and, on
the same lines, `UnsupportedOperationException: null`).

JavaParser fails to resolve the outer calls of the project DSL mixed with
Hamcrest matchers. The files do not import Jetty, and the chain calls
`net.jadler` methods, not Jetty methods.

## Coverage misses at `JadlerHandler.java:25` and `:39`

These two compiler errors do **not** correspond to any unresolved group.

- Line 25: `error: JadlerHandler is not abstract and does not override abstract
  method handle(String,Request,HttpServletRequest,HttpServletResponse) in
  AbstractHandler`. The line has `U003 extends org.eclipse.jetty.server.handler.AbstractHandler`
  (unaffected) and `U004 AbstractHandler#<init>()` (unaffected). There is no
  unresolved entry on line 25.
- Line 39: `error: method does not override or implement a method from a
  supertype`. The line has no use and no unresolved entry.

Both are the Jetty 11 `Handler`/servlet-package change:
`org.eclipse.jetty.server.Handler#handle(String,Request,HttpServletRequest,HttpServletResponse)`
is removed (`C921`), while the new `AbstractHandler` declares a `handle` with
`jakarta.servlet` parameter types (`C578`). The signature canonicalization
erases the `javax`/`jakarta` package, so the diff records the new declaration
as an added method. The analyzer's `@Override` scan finds no old-library
declaration for the project method and emits no `override` use; the implicit
super constructor still exists, so the class-level abstract-method error has no
affected use. This is a linking/coverage gap in the Jetty path, not an
unresolved-symbol gap.

## Proposed fixes (waiting for approval)

1. **Group A (76 entries).** Add `new ReflectionTypeSolver(false)` (or a narrow
   `ClassLoaderTypeSolver` for `com.sun.*`) to the scan solver so JDK
   `jdk.httpserver` classes resolve. Expected: unresolved drops from 95 to 19;
   no new Jetty uses, because `com.sun.net.httpserver` is not in the library
   package set. Risk: `jreOnly=false` also exposes analyzer-classpath classes,
   so use a narrow solver or place it after the source/jar solvers.
2. **Group B (3 entries).** Add a fallback for qualified type/field names: on
   `resolve()` failure, retry `solver.solveType(fullName)` (types) or resolve
   the scope's type before resolving the field. Expected: 19 -> 16 unresolved;
   no affected-count change. Risk: a wrong fallback could mis-resolve a name,
   so use it only on the exception path and add regression tests.
3. **Groups C and D (16 entries).** These are JavaParser limitations in
   project/Hamcrest code, not Jetty uses. Recommended: leave them as documented
   limitations, or upgrade JavaParser and retest. No false negative is hidden
   in the Jetty scope.
4. **Coverage misses.** Separate from unresolved. Covering them needs an
   `override`/class-level rule for a removed supertype method whose replacement
   changed parameter packages, not a resolver change. Proposed only if the
   coverage gap matters more than the false-positive risk.

No analyzer code was changed for this diagnosis.

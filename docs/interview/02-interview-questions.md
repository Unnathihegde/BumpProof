# 25 likely interview questions and short model answers

> Sources: `docs/study/*`, `README.md` and `docs/limitations.md` from branch
> `docs/readme`, plus read-only code inspection. Evaluation result numbers are
> left as `TODO`. `[Inferred]` marks reasoning not directly read in code/docs.

## Design

**1. What is BumpProof in one sentence?**
BumpProof is a static analyzer for a BUMP benchmark case that, given a Java
project whose build fails after a library version bump, reports which places in
the `-pre` source use the old library and which normalized API change in the new
JAR can break each use.

**2. Walk me through the end-to-end pipeline.**
`scripts/analyze.py` extracts source, the Maven repository, and old/new JARs from
the benchmark images and obtains the real test classpath offline. Then
`AnalyzerMain.run` calls `JarDiff.compare` for `ApiChange` records,
`ScanSolver.create` + `SourceScan.scan` for `Use` and `unresolved` records,
`Linker.link` to classify uses, and `CompilerCrosscheck.run` to match the real
`-breaking` compiler log. Finally it writes the JSON report, which `analyze.py`
validates against `analyzer/schema/analysis.schema.json`.

**3. Why doesn't it run the project under analysis, and how does it get the classpath?**
The goal is static evidence about source/API compatibility, not dynamic testing.
`scripts/analyze.py` uses Docker only for extraction (`docker create` / `docker
cp`) and runs Maven offline inside a `--network none` container to ask for the
real classpath (`mvn -o -B -X test-compile`, with a
`dependency:build-classpath` fallback). Missing classpath mappings are recorded
as warnings. Separately, `scripts/run_case.py` can reproduce the benchmark break,
but that is not part of the analyzer's own reasoning.

**4. What is in the report, and how is it made reliable?**
`AnalysisReport` contains `schemaVersion`, `case`, `inputs` provenance, `apiChanges`,
`uses`, `unresolved`, `compilerCrosscheck`, `summary`, and `warnings`.
`AnalyzerMain` sorts uses/unresolved and assigns stable `U###` / `X###` IDs, while
`JarDiff` assigns `C###` change IDs. `scripts/analyze.py` validates reports with
`jsonschema` before returning a success exit code, and optionally checks required
uses in `tests/analysis/<sha>-expected.json`.

**5. How do you decide what source code is in scope?**
`scripts/analyze.py` builds `libraryPackages` from the entries of the old and new
library JARs. `SourceScan.inLibrary` accepts a fully-qualified name only when it
matches a package exactly or starts with that package plus a dot. So scope is the
updated library's packages, not the Maven group ID; project, JDK, and unrelated
dependency types stay out of scope.

**6. How is the API diff produced and normalized?**
`JarDiff.compare` uses japicmp, excluding the updated library's own JARs from the
comparison classpath so the old JAR cannot satisfy references while analyzing the
new side. It normalizes class, interface, method, constructor, field, return-type,
parameter-type, and compatibility changes into `ApiChange` records. Renames are
not inferred: a removed class and an added class are separate records.

**7. What does `Canon` do, and what risk does that create?**
`Canon.type` erases generics, turns varargs into arrays, removes whitespace,
normalizes `$` to `.`, and strips packages to simple names. `Canon.signature`
builds `Owner#name(params)`. This lets bytecode and JavaParser signatures match,
but two overloads that differ only by parameter package can collide; that is a
documented limitation.

## Static analysis

**8. What is a `Use`, and what kinds exist?**
A `Use` (`Use.java`) is a resolved source location that touches the old library,
with file, line, column, kind, code, symbol, `declaringType`, `receiverType`,
`returnType`, status, changes, and reason. Kinds are `import`, `type_reference`,
`extends`, `implements`, `annotation`, `method_call`, `constructor_call`,
`field_access`, `override`, and `inherited_implementation`.

**9. How does `SourceScan` find uses in the AST?**
`SourceScan.scanFile` walks the JavaParser compilation unit: imports are checked
by name; `ClassOrInterfaceType.resolve()` handles type uses; `MethodCallExpr.resolve()`
finds method calls; `ObjectCreationExpr.resolve()` finds constructor calls;
`FieldAccessExpr.resolve()` finds field accesses; `AnnotationExpr.resolve()` finds
annotations. It also calls `addSuperConstructorUses`, `addOverrideUses`, and
`addInheritedImplementations` for cases that are not ordinary expressions.
`addUse` deduplicates by file, line, column, kind, and symbol.

**10. Explain `override` and `inherited_implementation` scanning.**
`addOverrideUses` looks only at methods annotated `@Override` (simple or
qualified). It resolves the project method and checks inherited methods via
`getAllMethods()`; when it finds a matching inherited name/parameter list whose
declaring type is in the library, it emits an `override` use. `addInheritedImplementations`
handles a concrete, non-abstract class that implements a project interface method
by inheriting the implementation from a library supertype; `inheritedImplementation`
walks the extended parents' methods and records a use anchored at the `extends`
clause (or class name). Removing that inherited method makes the class stop
compiling even though no source line names the library method.

**11. What happens when JavaParser cannot resolve a node?**
`SourceScan` catches the failure and calls `addUnresolved`, creating an
`Unresolved` entry in a separate `unresolved` array with file, line, column, kind,
code, reason, and `inLibraryScope`. Entries are deduplicated by error class and
never dropped. `inLibraryScope` is a heuristic: `importsLibrary` checks import
lines for the library prefix, and `mentionsLibrary` checks whether the code text
contains the prefix. It is not a semantic proof.

**12. Why do both `declaringType` and `receiverType` matter?**
`declaringType` is where the resolved member is actually declared; for example a
method called on `Jedis` may really be declared on `BinaryJedis`. `receiverType`
is the static type of the receiver expression when it can be resolved. `Linker`
checks whether either type was removed, and uses the receiver/declaring type as
`probeType` when asking the old/new hierarchy whether a method is a subtype or
still reachable.

**13. Explain the main matching rules in `Linker`.**
`Linker.link` dispatches by kind. Type uses check `classRemoved` and, for
`implements`, `interfaceRemoved`. Field uses check receiver type removal and
`fieldRemoved`. Member uses check declaring/receiver type removal, exact canonical
signature against `removedBySignature`, then for non-constructors
`inheritedRemoval` using the old hierarchy (`oldApi.isSubtypeOf`). If a removed
method is still reachable in the new hierarchy (`newApi.find`), it is unaffected
unless the return type differs; otherwise return-type/parameter-type changes are
affected. `override` and `inherited_implementation` have their own checks.

**14. Why are constructors treated specially?**
Java constructors are not inherited. A `new C(...)` call can only be satisfied by
a constructor declared on `C`, and `super(...)` only by one declared on the
direct parent. `Linker.linkMember` therefore skips the `inheritedRemoval` fallback
for `<init>` and marks a use affected immediately when that exact constructor
signature was removed, without checking a supertype hierarchy. This fixed the
`new JedisPool()` false positive where a removed `Pool#<init>()` had been matched
through the old subtype relation.

**15. How is explicit and implicit `super()` handled?**
`addSuperConstructorUses` skips `this(...)` calls because they target the same
class; explicit `super(...)` is resolved and emitted as a `constructor_call` on
the direct parent. For classes with a parent, it skips constructors whose first
statement is an explicit constructor invocation; the rest get an implicit
`super()` via `addImplicitSuperUse`. Classes with no declared constructor also get
one for the compiler-inserted default constructor. `implicitSuperConstructor`
chooses a zero-argument constructor first, otherwise exactly one applicable
variadic constructor; multiple applicable variadics throw an "ambiguous implicit
super()" error and become an `unresolved` entry instead of guessing. A variadic
constructor is recorded with its array signature, e.g. `Parent(String...)` becomes
`Parent#<init>(String[])`.

**16. How do the old and new hierarchy probes differ?**
`AnalyzerMain` builds separate solvers for the old and new JARs and passes
`JavaParserHierarchyProbe` instances for both into `Linker`. `oldApi.isSubtypeOf`
in `inheritedRemoval` checks whether a removal declared on a type applies to the
receiver/declaring type in the old hierarchy. `newApi.find` checks whether a
removed method is still reachable in the new hierarchy and what its return type is
there. `find` returns the declaring owner and return type; `isSubtypeOf` walks
ancestors recursively and returns false if a type cannot be solved.

**17. Why have a separate `ScanSolver` and `JdkHttpServerTypeSolver`?**
`ScanSolver.create` combines the reflection solver, project source roots, and
classpath JARs. The default `ReflectionTypeSolver` is JRE-only and rejects
`com.sun.net.httpserver`, so `JdkHttpServerTypeSolver` extends `ClassLoaderTypeSolver`
and filters only `com.sun.net.httpserver.`. It deliberately does not open the whole
analyzer classloader, so types that exist only on the analyzer's own classpath stay
unresolved; `SourceScanTest` has regression tests for both behaviors.

**18. What static-analysis limitations should you admit?**
Beyond individual linking rules: parameter package erasure can collide overloads;
renames are not inferred; `addOverrideUses` only sees methods carrying an
`@Override` annotation; unresolved nodes may hide uses; failures in
`addInheritedImplementations` go to `warnings`, not `unresolved`; and
`JavaParserHierarchyProbe` catches `Throwable` and returns null/false, so solver
failure can look like absence or non-subtyping. `[Inferred]` Because the scan is
AST-based over resolved symbols, reflective or string-based lookups are not
modeled; I did not see a test for that explicitly.

## Evaluation

**19. Why is the analyzer frozen for the held-out run?**
`docs/heldout-evaluation.md` fixes the analyzer at commit `5609f82` (with the
`analyzer/src` tree hash recorded there) and forbids edits under `analyzer/` once
the run starts. If the tree differs, the run is invalid. Freezing prevents tuning
rules after seeing held-out failures and makes the evaluation measure one
reproducible version instead of a moving target.

**20. Why held-out cases, and how were they selected?**
Cases were selected from BUMP metadata and image availability without consulting
analyzer output, compiler logs, unresolved lists, or known limitations. Eligibility
requires a `COMPILATION_FAILURE`, a JAR dependency update, a major/minor/patch bump,
exclusion of previously opened cases, and existing images; cases are ranked by
SHA-256 of the breaking commit with a diversity rule over dependency coordinates
and project organisation. Pre-registered backups are used only for environment
failure, never because of an analyzer result. `ea03` was a tuned case, while
`0e8625` was a first unseen case; recorded scores are `TODO`.

**21. Why is compiler-error coverage one-directional?**
`CompilerCrosscheck.run` starts from each unique `[ERROR] file:[line,col]` in the
`-breaking` log and marks it covered only if an `affected` use exists on the same
file and line. It does not check the reverse (whether every affected use is a
compiler error). That makes it a recall/coverage check, not precision: an affected
use may have no error because a surviving overload still accepts the call, and an
error may have no affected use (reported with `missReason` as unresolved-only,
uses-but-none-affected, or no library-resolved use).

**22. How do you measure precision, and why is the manual sample conservative?**
`scripts/heldout_metrics.py` samples affected and unaffected uses per case in fixed
order with a fixed seed, up to a pre-registered cap per stratum. Each sampled use
is checked with `javap` on the old/new JARs plus the source line: affected is
correct only if the target is absent or the old signature is not source-compatible,
unaffected only if present and source-compatible, and anything ambiguous or
unverifiable counts as incorrect. It reports pooled proportions with Wilson
confidence intervals via `wilson`; result numbers are `TODO`.

**23. What is the unresolved rate and why report it?**
It is `unresolvedSymbolsTotal / (usesTotal + unresolvedSymbolsTotal)`, reported per
case and pooled (`docs/heldout-evaluation.md`). It makes solver blind spots
visible instead of silently dropping unresolved nodes. The report also groups
unresolved entries by cause. Result counts and rates are `TODO`.

**24. What are the main limitations and the two coverage misses?**
`docs/limitations.md` names: `affected` means signature removed/changed, not
"javac will fail"; parameter-package erasure and no rename inference; unresolved
groups A-D (Group A JDK HTTP server fixed, B fully-qualified names, C generic
type-equivalence, D long fluent chains remain known); the constructor-overload
signature-level limitation; and the two `JadlerHandler.java` misses at lines 25
and 39. Line 25 is an abstract-method/class-level linking gap caused by the Jetty
`javax`/`jakarta` servlet change being erased by canonicalization; line 39 is an
`@Override` linking gap where the scanner emits no library `override` use. Both
are linking/coverage gaps, not resolver gaps, and remain unfixed in the frozen
version.

## Build vs AI agent

**25. What did you build yourself, and what did the AI agent do?**
The repository does not record a per-line human/AI authorship split, so I should
not invent one `[Inferred: ownership split is not in the code/docs]`. An honest
answer is to state specifically what I designed, reviewed, and can defend (for
example the evaluation protocol, case-selection constraints, and why `Linker`
treats constructors specially) and what the agent generated or refactored, then
prove understanding by walking through real code such as `Linker.link`,
`SourceScan.scanFile`, and how I would debug a wrong verdict using the report's
`reason`/`changes`, `javap`, and a regression test in `LinkerTest` or
`SourceScanTest`. I should not claim code or results I cannot explain.

## Verified vs assumed

- **Verified from docs/code:** all class/method names and behaviors cited above,
  the frozen commit/tree rule, the one-directional `CompilerCrosscheck`, and the
  limitations from `docs/limitations.md` (read from branch `docs/readme`).
- **Not done:** did not run Docker, analyzer, tests, or metrics; did not read
  in-progress held-out result files; result numbers are `TODO`.
- **Inferred:** marked with `[Inferred]` above (for example reflective-lookup
  limits and the human/AI authorship split). The example `Parent(String...)` is
  from `SourceScanTest`, not an invented result.

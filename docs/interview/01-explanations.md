# BumpProof explanations (spoken versions)

> Sources: `docs/study/*`, `README.md` and `docs/limitations.md` from branch
> `docs/readme`, plus read-only code inspection. Evaluation result numbers are
> left as `TODO` because the frozen run is in progress. `[Inferred]` marks
> statements that are my reasoning rather than a direct code/doc quote.

## 2-minute explanation (for a 3rd-year student)

BumpProof is a static analysis tool for a special kind of software upgrade
problem. A project upgrades to a new version of a Java library, wants to compile,
and then the build fails. BumpProof tries to answer two questions without
running the project: where in the project's old source code does it use the old
library, and which change between the old JAR and the new JAR might break that
place?

The pipeline has four main parts. First, a Python driver, `scripts/analyze.py`,
extracts the `-pre` source code, the Maven repository, and the old and new library
JARs from the benchmark Docker images. It also asks Maven offline for the
project's real test classpath. Second, the Java analyzer starts in
`AnalyzerMain.run`. It calls `JarDiff.compare` to compare the two JARs with
japicmp and produces a list of normalized `ApiChange` records: a class was
removed, a method signature disappeared, a return type changed, and so on.

Third, `SourceScan` uses JavaParser and its symbol solver to parse the `-pre`
main and test source files. It looks for "uses" of the library: imports, type
references, method and constructor calls, field accesses, annotations,
overrides, and inherited implementations. If the solver cannot resolve a node,
it records it in a separate `unresolved` list instead of dropping it. Then
`Linker` matches each resolved use against the `ApiChange` records and marks it
`affected` or `unaffected`, with a reason and linked change IDs. For example,
constructors are treated specially because Java constructors are not inherited,
so `new JedisPool()` is not matched to a removed constructor on `Pool`.

Finally, `CompilerCrosscheck.run` reads the real compiler errors from the
`-breaking` build log and checks whether each error's file and line has at least
one affected use. That is a recall/coverage check, not a precision check. The
report is JSON and is validated against a schema. The evaluation design freezes
the analyzer and uses held-out cases with pre-registered metrics, because we
want an independent test rather than rules tuned to the same cases. I should be
honest about limitations: `affected` does not guarantee that javac rejects the
line, the analyzer does not do full overload resolution, and some unresolved
nodes and coverage misses are known gaps. The actual evaluation result numbers
are `TODO` while the frozen run is in progress.

## 30-second explanation

BumpProof is a static analyzer for Java library upgrades that break
compilation. It compares the old and new library JARs with `JarDiff.compare`,
scans the old source with `SourceScan` and JavaParser, and uses `Linker` to match
each source use to an API change and mark it affected or unaffected. Unresolved
nodes are kept separately, and `CompilerCrosscheck.run` checks whether real
compiler errors have an affected use on the same file and line. It is a
signature-level recall tool, not a replacement for `javac`. Evaluation results
are `TODO` while the frozen held-out run is in progress.

## Verified vs assumed

- **Verified from docs/code:** the pipeline, class and method names, the fact that
  `Linker` treats constructors specially, the separate `unresolved` array, the
  one-directional `CompilerCrosscheck`, and the pre-registered evaluation design.
- **Assumed:** the benchmark metadata and image behavior described in the docs;
  I did not run Docker, the analyzer, or the metrics script, and I did not read
  the in-progress held-out result files. Result numbers are intentionally `TODO`.
- **Inferred:** the short framing above ("recall tool, not replacement for
  javac") is a summary of the documented limitations, not a new measurement.

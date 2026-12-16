# Future work

The frozen analyzer (`5609f82`, `analyzer/src` tree
`f9ec4b2d29cd8477baef689ad412ee67ff082bd5`) and the completed held-out run
identified the gaps below. None of these changes was made during the frozen
evaluation (`docs/heldout-evaluation.md` §§6–10). The v2 held-out run
(`docs/heldout-v2-plan.md` §6) added three further gaps, marked **(v2)**; those
were likewise left out of the v2 results.

## Class-file version check

The analyzer compares API signatures, so it cannot flag a library upgrade that
only raises the class-file version. In the held-out run, 34 of the 40 missed
compiler errors were Java 17 (class-file major 61) jars compiled by projects
using Java 11 (major 55) in `8e1f` and `5b90`. A class-file version check on the
old and new jars would surface this incompatibility directly instead of leaving
the affected uses at zero.

## Nested-class linking

Sources name nested classes as `Outer.Inner`, while jar entries and API-change
records use the binary form `Outer$Inner`. The `115827` `U004` false negative
was a `javax.servlet.FilterRegistration.Dynamic` reference that was not linked
to the removed `javax.servlet.FilterRegistration$Dynamic` change. Normalize
nested-class names on both the source and diff sides when matching uses to
changes.

## Lombok-aware scanning

Lombok-generated members are absent from the `-pre` source, so references to
them become unresolved symbols. In `5b90`, 953 of the 969 pooled unresolved
entries came from LPVS, including calls to `@Slf4j` log fields and generated
getters/setters. The scan needs a Lombok-aware path (for example, processing
generated members or recognizing Lombok annotations and fields) so these sites
can be resolved and checked rather than inflating the unresolved rate.

**(v2)** The v2 run confirms this is not specific to `5b90`:
Lombok-generated `log` receivers account for 328 of the 2,374 pooled unresolved
entries (291 in case `f5a34301`, 37 in case `b1a94140`), the single largest
cause group in case `f5a34301`. This remains open.

## Diff transitive artifacts updated in the same bump **(v2)**

The analyzer diffs only the artifact named by the benchmark, but one version
bump can replace transitive artifacts too. In v2 case `f5a34301`
(IDS-Messaging-Services, `spring-webmvc` 5.3.24 → 6.0.4) the same bump also
upgraded `spring-context` to 6.0.4, whose classes are class-file major 61
against the project's Java 11 target. The compiler failed on both artifacts,
but `spring-context` is outside the diff, so 20 of that case's 25 unique
compiler errors had no affected use at their line; those 20 account for 20 of
the 22 pooled misses. Diff every artifact whose version changes in the bump
(for example, from the resolved dependency tree) and attribute each use to the
artifact that actually changed.

## Multi-line call-chain line attribution **(v2)**

Coverage is matched on `file:line`, and a break recorded at the start of a
multi-line chain does not match `javac`'s line for the failing member. In v2
case `d54b56b9` the compiler reported `setContext(...)` at
`PublisherFactoryImpl.java:53`, while the affected use `U050` was recorded at
line 50, the start of the
`SinglePartitionPublisherBuilder.newBuilder()...setContext(...).build()`
expression. The break was detected; only the line differed, which cost one of
that case's seven unique errors. Record the line (and column) of each member
select in a chain, or match coverage over the whole statement span, so one
error maps to the use that caused it.

## Constructor overload applicability

A removed constructor is currently a signature-level match: the analyzer does
not simulate overload resolution to decide whether another constructor could
accept the same call. As a result, `affected` does not necessarily mean
`javac` will reject the line (`docs/limitations.md`). Add constructor overload
applicability analysis so calls can be matched against surviving overloads and
reported precisely.

## Human-reviewed verdict sample

The completed held-out manual sample (28 of 28 uses, seed `20261214`) was
adjudicated by an AI agent using `javap` and the source line. The v2 held-out
sample (63 of 63 uses, seed `20261214`) was likewise judged by an AI agent.
Repeat the adjudication with independent human reviewers, ideally blinded to
analyzer status, to validate the 27/28 v1 precision result and the `U004`
false-negative finding, and the v2 63/63 result (43/63 under a strict
signature-only reading), without relying on AI-only ground truth.

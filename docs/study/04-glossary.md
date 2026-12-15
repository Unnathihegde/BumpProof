# 4. Glossary of terms used in BumpProof

These definitions follow the code and docs in this repository. Where a term has a common-sense meaning that differs from the project's precise meaning, that difference is called out.

## Core terms

### Use

A **use** is one place in the project's `-pre` source code that touches the old library, after symbol resolution has produced a concrete symbol.

- Model: `Use.java`.
- Produced by: `SourceScan` (`SourceScan.java:472-489`), then classified by `Linker`.
- Fields include: `id` (`U001`...), `file`, `line`, `column`, `kind`, `code`, `symbol`, `declaringType`, `receiverType`, `returnType`, `status`, `changes`, `reason`.
- `kind` is one of: `import`, `type_reference`, `extends`, `implements`, `annotation`, `method_call`, `constructor_call`, `field_access`, `override`, `inherited_implementation` (`docs/analysis-schema.md:78-80`).
- Symbol form: FQN for types; `Owner#name(paramTypes)` for members.
- Scope: only when the declaring type's package is in the updated library's package set (`SourceScan.inLibrary`, `SourceScan.java:593-608`; `scripts/analyze.py:488-505`).

**Not the same as:** every source token or every reference to anything. Project, JDK, and unrelated-dependency references are out of scope, and a node that failed resolution becomes an `unresolved` entry rather than a use.

### API change (`ApiChange`)

A normalized difference between the old and new library JARs, produced by `JarDiff` using japicmp (`JarDiff.java`; `ApiChange.java`).

- Fields: `id` (`C001`...), `kind`, `oldName`, `newName`, `description`, `binaryCompatible`, `sourceCompatible`.
- Kinds include `class_removed`, `class_added`, `interface_removed`, `interface_added`, `superclass_changed`, `method_removed`, `method_added`, `constructor_removed`, `constructor_added`, `field_removed`, `field_added`, `return_type_changed`, `parameter_type_changed`, plus lowercase japicmp compatibility kinds (`docs/analysis-schema.md:46-67`; `JarDiff.java:178-199`).
- Signatures are canonicalized by `Canon` so bytecode and source signatures can be compared.

### Affected

A use is **affected** when the Linker links it to at least one `ApiChange`.

- `status = "affected"`, `changes` contains the matching change ID(s), and `reason` explains why (`Linker.java:244-248`).
- Examples of rules: referenced type was removed; declaring type or receiver type was removed; old exact member signature was removed and is not still reachable with the same return type in the new hierarchy; return/parameter type changed; inherited implementation disappeared; overridden interface removed (`docs/analysis-schema.md:118-144`).

**Common misconception:** affected does **not** mean "javac definitely rejects this line." It is a signature-level/hierarchy-level link to an API change. A surviving overload can still accept the call, so false positives are possible (`docs/analysis-schema.md:88-93`; `docs/evaluation-log.md:202-206`).

### Unaffected

A use is **unaffected** when it was successfully resolved and the Linker found no API change affecting it.

- `status = "unaffected"`, `changes` empty, `reason` says why (`Linker.java:250-253`).
- Example reasons: "type still exists in the new jar", "field still exists in the new jar", method "still reachable on X in the new jar", "no API change affects this use".

**Not the same as:** unresolved. Unaffected means "we resolved it and our rules found no change"; unresolved means "we could not resolve it, so we don't know."

### Unresolved

An **unresolved** entry is a source node that the scanner saw but could not resolve or classify.

- Model: `Unresolved.java`; stored in a separate `unresolved` array in the report, with IDs `X001`...
- Fields: `file`, `line`, `column`, `kind`, `code`, `reason`, `inLibraryScope`.
- Causes: JavaParser symbol-resolution failures (unknown symbol, generic equivalence failure, qualified-name failure, fluent chain failure), an unresolvable direct parent of an implicit `super()`, or an ambiguous/no-applicable implicit `super()` (`SourceScan.java:260-303, 491-508`; `docs/0e8625-unresolved-diagnosis.md`).
- `inLibraryScope` is a heuristic: file imports a library package prefix or the code line contains the prefix string (`SourceScan.java:507, 511-531`). It is not a semantic guarantee.
- Never silently dropped; the unresolved rate is `unresolvedSymbolsTotal / (usesTotal + unresolvedSymbolsTotal)` (`docs/heldout-evaluation.md:100-110`).

**Important distinction:** The report has both (a) the `unresolved` array of nodes and (b) a `Use.status` value `"unresolved"` reserved in the schema for a use that could not be classified (`docs/analysis-schema.md:95-96`). In the normal pipeline, resolution failures are recorded in the separate `unresolved` array; I found no code that assigns `Use.status = "unresolved"`. So "unresolved" in the evaluation metrics means the `unresolved` array, not uses with that status.

**Unresolved is a blind spot, not a safe verdict:** it may hide a library use, which is why it is reported and not discarded.

### Coverage (compiler-error coverage)

**Compiler-error coverage** answers: of the unique real compiler errors in the `-breaking` log, how many have at least one `affected` use in the same file and line?

- Built by `CompilerCrosscheck.run` (`CompilerCrosscheck.java:27-87`).
- Unique errors collapse duplicates by `file|line|col|message`.
- A unique error is `covered` iff at least one `use` with `status == "affected"` is at the same file and line (`CompilerCrosscheck.java:59-71`). Column is parsed but not required for the match.
- Report fields: `uniqueErrors`, `covered`, `missed = uniqueErrors - covered`, plus per-error `covered`/`reason`/`useIds`.
- Miss reasons (`CompilerCrosscheck.java:89-107`):
  1. only unresolved node(s) at this line;
  2. uses exist at this line but none is affected (linking/override gap);
  3. no library-resolved use was found at this line (parser/extraction gap).
- Aggregate metric: per-case `covered / uniqueErrors` and micro-average `Σcovered / ΣuniqueErrors` (`docs/heldout-evaluation.md:86-98`).

**Coverage is one-directional and is recall, not precision.** It goes from compiler error -> affected use, not from affected use -> compiler error. An affected use may have no error on its line (surviving overload; signature-level linking), and an error may have no affected use (miss). Precision is measured separately by the manual verdict sample.

**Not to confuse with:** unresolved rate. Coverage is about compiler errors; unresolved rate is about scanner blind spots among candidate sites.

## Supporting terms you may hear in the same conversation

- **`declaringType`**: where a resolved member is actually declared, e.g. a method inherited from `BinaryJedis` when called on `Jedis` (`docs/analysis-schema.md:83-86`).
- **`receiverType`**: static type of the receiver expression when resolvable; used for receiver-removed and inheritance checks (`Use.java:19-20`; `docs/analysis-schema.md:85-87`).
- **Signature canonicalization**: `Canon` erases generics/varargs/whitespace/packages in parameter types so bytecode and source signatures can match; a documented limitation is possible collisions between overloads differing only by parameter package (`Canon.java:14-34`; `docs/analysis-schema.md:61-64`).
- **`inherited_implementation`**: a use kind for a concrete project class satisfying a project interface method by inheriting the implementation from a library supertype; removal breaks the class declaration (`docs/analysis-schema.md:100-106`; `SourceScan.java:352-432`).
- **`override`**: a use kind for a method annotated `@Override` whose matching declaration is in the old library (`SourceScan.java:311-344`; `docs/analysis-schema.md:97-99`).
- **Frozen analyzer**: the held-out run fixes the analyzer commit/tree (`5609f82`, `analyzer/src` tree `f9ec4b2d...`) and forbids edits under `analyzer/` during the run (`docs/heldout-evaluation.md:7-25`).
- **Held-out cases**: cases selected from metadata without consulting analyzer output/logs/unresolved lists/known limitations, ranked by SHA-256 of the breaking commit, with diversity filter and pre-registered environment-only backups (`docs/heldout-evaluation.md:27-79`).
- **Tuned case**: a case used while developing rules/expectations, such as `ea03`; its score is not independent evidence of generalization (`docs/evaluation-log.md:40-52`).
- **Manual verdict sample**: stratified sample of affected/unaffected uses adjudicated with `javap` on old/new JARs; ambiguous/unverifiable is counted incorrect; precision reported with Wilson 95% CI (`docs/heldout-evaluation.md:112-134`; `scripts/heldout_metrics.py`).
- **Wilson confidence interval**: binomial confidence interval formula used in `scripts/heldout_metrics.py:41-48` for pooled precision proportions.
- **Miss / linking gap / resolver gap / extraction gap**: categories for compiler errors not covered by an affected use; a miss is a real compiler error with no affected use on its file/line (`CompilerCrosscheck.java:89-107`; `docs/heldout-evaluation.md:93-95`).

## Verified vs assumed / uncertain

**Verified by reading code and docs:** definitions, fields, IDs, scope rule, Linker outcomes, unresolved fields and heuristic, compiler coverage algorithm and match granularity, sampling seed/strata, frozen commit hashes. I did not run the analyzer, tests, Docker, or the metrics script.

**Assumed / uncertain:**

- **Unsure about `interface_removed` wording.** In `JarDiff`, `interface_removed` is emitted when a class's implemented-interface entry is removed (`JarDiff.java:94-103`), while the docs sometimes sound as if it could mean a removed interface type itself. A deleted interface type may be reported as `class_removed` by japicmp; I did not test this.
- **`Use.status == "unresolved"`** is in `Use.java`'s comment/schema, but I found no assignment in the normal code path; treat it as a reserved schema value rather than the normal unresolved-reporting mechanism.
- **Held-out numbers** are intentionally not stated or checked here; the run is in progress. The design claims about 173 eligible cases and image availability come from `docs/heldout-evaluation.md` and were not independently re-verified by me.

## Interview questions and short model answers

**Q1. What is a "use" in BumpProof?**
A. A resolved place in the `-pre` source that touches the updated library: an import, type reference/extends/implements, annotation, method/constructor call, field access, override, or inherited implementation, with its file/line/symbol and declaring/receiver types. Only nodes whose declaring package is in the old/new library JAR's package set count.

**Q2. What is the difference between "unaffected" and "unresolved"?**
A. Unaffected means the symbol resolved and the Linker found no API change affecting it. Unresolved means the scanner could not resolve the node (or implicit super was ambiguous), so it is recorded as a blind spot in a separate array and may hide a real use. They must not be conflated.

**Q3. What does "affected" promise, and what does it not promise?**
A. It promises the use is linked to at least one recorded API change under the Linker's signature/hierarchy rules (removed/changed type, member, constructor, return/parameter type, lost reachability, etc.). It does not promise javac will reject the line, because the Linker does not simulate full overload resolution; surviving overloads can still accept a call.

**Q4. What is compiler-error coverage, and why is it one-directional?**
A. For each unique error in the `-breaking` compiler log, coverage checks whether at least one affected use exists at the same file and line. It is one-directional because it measures recall from compiler errors to affected uses, not precision from affected uses to compiler errors; an affected use may have no error (false positive) and an error may have no affected use (miss), so precision is measured by a separate manual `javap` sample.

**Q5. Why report an unresolved rate instead of just dropping unresolved nodes?**
A. Dropping them would make the analyzer look cleaner than it is and hide scanner blind spots. Reporting `unresolved / (uses + unresolved)` keeps the failure visible as a lower-bound-style quality indicator, while the unresolved list and cause grouping explain where resolution failed (JDK solver, JavaParser generics/chains, ambiguous super, etc.).

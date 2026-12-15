# 10 hard follow-up questions (weak spots)

> Sources: `docs/study/*`, `README.md` and `docs/limitations.md` from branch
> `docs/readme`, plus read-only code inspection. Result numbers are `TODO`;
> `[Inferred]` marks reasoning beyond what is directly written in the code/docs.

**1. Where can false negatives still hide?**
Several places. An unresolved node could be a real library use but never enters
`Linker`. Linking rules do not model every compiler failure: for example, a new
abstract method on a surviving superclass is not linked to a subclass's
class-level error, and `addOverrideUses` only considers annotated methods and
needs a matching inherited library declaration. Parser/scan failures can also be
missed: `SourceScan.addInheritedImplementations` records its failure as a
`warnings` entry, not an `unresolved` entry, and `JavaParserHierarchyProbe.isSubtypeOf`
returns false when it catches a solver error, which could skip an
`inheritedRemoval` match `[Inferred from the catch block]`. The AST scan also does
not model reflective or string-based lookups `[Inferred]`. Compiler cross-check
misses are reported, but the analyzer is not complete.

**2. Unresolved entries could hide a real break; how do you know they don't?**
Honestly, in general we do not know. That is why unresolved entries are kept in a
separate array, never dropped, and reported with a rate and cause grouping. The
`inLibraryScope` flag is only a heuristic from `SourceScan.importsLibrary` and
`mentionsLibrary` (import-prefix or text-prefix checks), so `false` does not prove
a node is irrelevant. The `0e8625` diagnosis manually grouped the known
unresolved entries into groups A-D and argued that the remaining ones did not hide
a Jetty use; that is case-specific evidence, not a universal guarantee. Result
counts and unresolved rate are `TODO`.

**3. Why not just mark every unresolved node as affected to avoid false negatives?**
That would trade recall for precision in the wrong way. `unresolved` contains many
nodes unrelated to the target library (project code, Hamcrest, JDK types), and an
unresolved node has no resolved symbol to link to a specific `ApiChange` ID, so
marking it affected would break the meaning of `changed`/`reason` and inflate
false positives. Keeping it separate is the honest representation: "we could not
resolve this, so it is a blind spot." The trade-off is that unresolved-rate and
manual grouping do the explaining that affected status cannot.

**4. Explain the constructor-overload limitation with a concrete example.**
`Linker.linkMember` checks removed constructors by exact canonical signature; for
`<init>` a removal match immediately marks the use affected and does not ask
whether another overload still compiles the call. `[Inferred example]` Suppose
the old JAR declares `C#<init>(String)`, the new JAR removes it but adds
`C#<init>(Object)`, and the source says `new C("x")`. The exact old signature is
gone, so BumpProof marks the `constructor_call` affected, even though javac might
still compile the call through the new overload. The same signature-level issue
exists for methods. Fixing it would require recording actual argument types and
performing overload resolution against the new JAR `[Inferred design suggestion]`.
The analyzer intentionally does not do that, and `docs/limitations.md` states the
limitation. Also, constructors are not inherited, so the Linker must not match
`new Sub()` to a removed superclass constructor; the `JedisPool` history and
`LinkerTest.constructorCallIsNotJudgedAgainstSuperclassConstructor` guard that.

**5. Explain the two coverage misses at `JadlerHandler.java:25` and `:39`; why aren't they unresolved gaps?**
Both lines have no unresolved entry from the resolver; they are linking/coverage
gaps in the Jetty 11 path. At line 25 the compiler says the class is not abstract
and does not override abstract `handle(...)` in `AbstractHandler`. The line has
`extends AbstractHandler` and the implicit `AbstractHandler#<init>()`, both
marked `unaffected`; the old `Handler#handle(...)` with `javax.servlet` is removed,
while the new `AbstractHandler` declares `handle(...)` with `jakarta.servlet`.
Because `Canon` erases parameter packages, `JarDiff` sees the new declaration as
an added method rather than a matching changed signature, and no frozen rule links
a new abstract method on a surviving superclass to the subclass class-level error.
At line 39 the compiler says the method does not override or implement a method
from a supertype; the `@Override` scan resolves only to the project's own method
and finds no old-library declaration to emit as an `override` use. Covering these
needs an override/class-level rule for a removed supertype method whose replacement
changed parameter packages, not a resolver change. They are deliberately not fixed
in the frozen analyzer.

**6. Couldn't a lazy analyzer mark every line affected and get perfect coverage?**
Yes, in principle coverage alone can be gamed because it is one-directional: it
starts from compiler errors and only asks whether an affected use exists on the
same file and line, with no penalty for false positives elsewhere. It is also
line-level (column parsed but not required), so one affected use can cover
multiple errors on that line `[Inferred from CompilerCrosscheck.run]`. That is why
the evaluation also measures precision with the stratified manual `javap` sample,
reports unresolved rate, and lists misses by cause. Coverage is a recall check,
not a quality score on its own.

**7. Beyond the `unresolved` array, what other silent failure paths weaken trust?**
A few code-level ones: `SourceScan.addInheritedImplementations` catches `Throwable`
and adds a warning, not an unresolved entry; `JavaParserHierarchyProbe.find`
catches `Throwable` and returns null, which the caller can interpret as "not
reachable" and mark affected, while `isSubtypeOf` returns false on error, which
can hide a supertype removal `[Inferred]`; `SourceScan` only catches failures
around specific `resolve()` calls, and import uses are recorded without resolving
the symbol; `Linker.link` sends an unrecognized kind to `unaffected`, and the
Linker skips uses whose status is already non-null. The schema's
`Use.status = "unresolved"` exists as a slot, but the normal failure path is the
separate `unresolved` array. I would describe these as untested edge risks; I did
not run experiments to quantify them.

**8. An interviewer says "your affected list has false positives." How do you answer without being defensive?**
Agree with the precise definition first: `affected` means the old type/signature
was removed or changed under the linking rules, not that javac will definitely
reject the line. Sources of false positives include surviving overloads (the
Linker does not simulate overload resolution), constructor signature-level
matching, parameter-package erasure in `Canon`, and the fact that
`return_type_changed` marks uses affected generically even when the call might not
consume the result as the old type `[Inferred: Linker marks the use without
checking result usage]`. Precision is measured separately by the manual `javap`
sample, where ambiguous/unverifiable cases count as incorrect and Wilson
confidence intervals are reported. The result numbers are `TODO`; I should not
claim zero false positives.

**9. Why weren't groups B/C/D and the two misses fixed before the held-out run? What if you fixed them after seeing results?**
The held-out protocol freezes the analyzer at commit `5609f82` and forbids edits
under `analyzer/` during the run; changing rules after seeing held-out failures
would turn the held-out set into another tuning set and invalidate independence.
`docs/evaluation-log.md` already records post-result fixes on earlier cases
(notably constructor handling) and explicitly treats those cases as tuned, not
independent evidence. Group A was fixed before the freeze; groups B/C/D and the
coverage misses are deliberately left as known limitations. If I fixed them after
this run, I would have to report the change honestly and validate on a new
held-out set rather than retroactively claiming the old evaluation covers the new
rules.

**10. You used an AI agent on this project: what can you actually defend, and how would you debug a wrong verdict?**
The repository does not record the human/AI authorship split, so I should not
claim a split I cannot verify `[Inferred: authorship is not in code/docs]`.
I would say plainly which parts I designed/reviewed and which were agent-assisted,
and then demonstrate understanding with real code: `SourceScan.scanFile` and its
use kinds, `Linker.link`/`linkMember` status rules, `CompilerCrosscheck.run`'s
one-directional matching, and the evaluation protocol. To debug a wrong verdict I
would inspect the use's `status`, `changes`, and `reason`, look up the linked
`ApiChange` in `apiChanges`, read the source line, check the old/new JAR with
`javap`, and reproduce the behavior with a focused test such as those in
`LinkerTest` or `SourceScanTest`. If I cannot explain a piece, I should say so
rather than bluff.

## Verified vs assumed

- **Verified from docs/code:** the named classes/methods, Jetty miss mechanics,
  constructor/`super()` handling, unresolved array/status distinction, coverage
  algorithm, and freeze rationale.
- **Assumed / not done:** did not run Docker, analyzer, tests, or metrics; did not
  inspect in-progress held-out result files; result numbers are `TODO`.
- **Inferred:** explicitly labelled examples and likely failure modes (overload
  example, reflection blind spot, probe `catch Throwable` consequences, coverage
  gaming, AI ownership split) are reasoning from code/docs, not measured findings.

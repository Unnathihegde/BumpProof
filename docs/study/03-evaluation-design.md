# 3. Evaluation design: frozen, held-out, and one-directional coverage

## The short version

The project does not only ask "does the analyzer produce sensible-looking output on cases we already saw?" It pre-registers an evaluation in `docs/heldout-evaluation.md`:

- **frozen** analyzer version;
- **held-out** cases selected without looking at analyzer output;
- **metrics fixed before running**, including compiler-error coverage, unresolved rate, and a manual precision sample.

User context for these notes: a frozen evaluation run is currently in progress. I did not inspect its result files, run metrics, or run Docker/the analyzer.

## 1. Why the analyzer is frozen

`docs/heldout-evaluation.md:7-25` fixes the analyzer at commit `5609f820ff12e32b07eecd98cf58dcc104e71a95` (`5609f82`), with `analyzer/src` tree hash `f9ec4b2d29cd8477baef689ad412ee67ff082bd5`. The rule says: from the start of the held-out run, no file under `analyzer/` may change; if the tree differs at run time, the run is invalid and must be restarted. Docs, notes, reports, and logs may still be committed.

**Why:** if you edit linking rules while looking at held-out failures, the held-out set stops being independent and becomes another tuning set. Freezing makes the measured system a single known object, makes the run reproducible, and prevents "fix after seeing a failure" from silently inflating results. It also makes the evaluation a real test of the frozen rules rather than of a moving target.

I checked with Git (read-only):

- `git rev-parse HEAD` is `a9c859e` ("Pre-register held-out evaluation on frozen analyzer 5609f82");
- `git rev-parse HEAD:analyzer/src` and `git rev-parse 5609f82:analyzer/src` both equal `f9ec4b2d29cd8477baef689ad412ee67ff082bd5`.

So the current branch point's analyzer source tree still matches the frozen tree. My work is only in `docs/study/*.md` on branch `docs/study`.

## 2. Why the cases are held out

Held-out means the cases were chosen **before** seeing analyzer output for them and not used to develop/tune the rules. `docs/heldout-evaluation.md:27-79` documents the selection:

1. Start from 571 BUMP case files.
2. Keep only:
   - `failureCategory == "COMPILATION_FAILURE"` (analyzer targets compile breaks);
   - updated dependency file type `JAR` (analyzer diffs JARs);
   - `versionUpdateType` major/minor/patch;
   - not one of the seven already opened in the study (`ea03`, `0e8625`, `38c99`, `2dfaa`, `4aab`, `b5b646`, `f714a`);
   - both `-pre` and `-breaking` images exist.
3. That leaves 173 eligible Java 11 cases.
4. Rank by SHA-256 of `breakingCommit` (hex ascending). The hash is deterministic, reproducible, and unrelated to how the analyzer behaves.
5. Apply a diversity skip: no repeated updated dependency `groupID:artifactID` and no repeated `projectOrganisation`.
6. Take the first five diverse image-backed cases as primaries, plus two pre-registered backups used **only** if a primary is environment-unusable. Backups are never substituted because of an analyzer result.

**Why held-out matters:**

- The `ea03` case was used to tune rules and expectations. Even though it later got `79/79`, the evaluation log explicitly says that is not independent evidence (`docs/evaluation-log.md:40-52`). Similarly, constructor fixes were made after seeing `ea03`/`0e8625` results (`docs/evaluation-log.md:60-100`).
- `0e8625` was a first run on an unseen case before tuning, with `6/8` compiler errors covered (`docs/evaluation-log.md:20-38`).
- Held-out cases are the stronger test of generalization because case selection, eligibility, ranking, backups, and metrics were fixed before the run. It blocks cherry-picking easy cases, post-hoc exclusion, and changing metrics after seeing results.

**Limits to be honest about:** the five held-out cases are a small, filtered, diverse selection from one benchmark family, all Java 11 `COMPILATION_FAILURE` JAR bumps. That supports a narrow generalization claim, not "the analyzer works on all Java upgrades." The doc also records assumptions that the GHCR images are pullable and offline `-pre` builds behave like earlier ones, and that benchmark metadata is accurate (`docs/heldout-evaluation.md:157-166`).

## 3. What is measured

From `docs/heldout-evaluation.md:81-140` and `scripts/heldout_metrics.py`:

1. **Compiler-error coverage (primary):** `covered / uniqueErrors` per case and micro-average `Σcovered / ΣuniqueErrors`.
2. **Unresolved rate:** `unresolvedSymbolsTotal / (usesTotal + unresolvedSymbolsTotal)` per case and pooled; unresolved entries are listed/grouped by cause.
3. **Manual verdict sample (precision):** stratified by `affected` and `unaffected` within each case, up to 10 of each per case (all if fewer), one `random.Random(20261214)` seed, processed in fixed case order and report order. Adjudicate with `javap` on old/new JARs plus source line. `affected` correct iff target is absent from new JAR or old signature is not source-compatible; `unaffected` correct iff target is present and source-compatible; anything ambiguous/unverifiable counts as **incorrect** (conservative). Report correct/total by status and pooled, with Wilson 95% confidence intervals; do not top up short strata.
4. **Secondary descriptive only:** uses, affected, unaffected, API-change count, unresolved-by-cause, schema validation, runtime.

The unresolved rate is not a precision/recall score; it makes blind spots visible. The manual sample measures precision on uses; compiler coverage measures recall against real compiler errors.

## 4. Why compiler coverage is one-directional

### What the check actually does

`CompilerCrosscheck.run` (`CompilerCrosscheck.java:27-87`):

1. Reads `logs/<sha>-breaking.log`.
2. Extracts lines matching `[ERROR] path.java:[line,col] message`.
3. Collapses duplicates by `file|line|col|message`.
4. For each unique error, finds uses at the **same file and same line**; if at least one is `affected`, marks the error `covered=true` and records their use IDs.
5. Otherwise marks it missed and explains why (`CompilerCrosscheck.java:89-107`):
   - `only unresolved node(s) at this line: ...`;
   - `uses exist at this line but none is marked affected: ...`;
   - `no library-resolved use was found at this line`.
6. `missed = uniqueErrors - covered`.

So the direction is:

> **start from each real compiler error -> ask whether the analyzer has an affected use on that file/line.**

It does **not** check the reverse direction:

> **start from each affected use -> ask whether javac reports an error on that line.**

That is why it is called a one-directional recall/coverage check. The docs state this explicitly: "This measures recall against the compiler. It does not measure precision" (`docs/heldout-evaluation.md:97-98`), and "not a claim that 'affected' and 'fails to compile' are the same thing" (`docs/analysis-schema.md:158-161`).

### Why it has to be one-directional

- **Affected does not imply compiler error.** The Linker checks removed/changed signatures and hierarchy reachability, not full overload resolution. A surviving overload or constructor may still accept the call, so an affected use can have no compiler error on its line. The `ea03` caveat found affected uses with no error on their line; 11 looked like false positives (`docs/evaluation-log.md:202-206`).
- **Compiler error does not always imply an affected use.** The compiler may fail for a reason the analyzer has not linked yet, e.g., an abstract method added on a surviving superclass, an override gap, or a parser miss. These appear as misses with a classification; they are not hidden.
- **Coverage and precision are different questions.** Error coverage asks "did we at least flag something on every line javac rejected?" Precision asks "of the uses we marked affected/unaffected, how many are actually right?" The latter is answered by the manual `javap` sample. Reporting only coverage would let a rule that marks almost everything affected look good, so precision is measured separately; reporting only precision would hide compiler errors the analyzer failed to explain.
- **It is line-level, not column-level.** The match requires same file and line only (`CompilerCrosscheck.java:59-66`), so one affected use can cover multiple errors on that line, and the check is a coarse recall signal rather than exact diagnostic matching. This follows directly from the code.

## 5. Verified vs assumed / uncertain

**Verified by reading the code/docs and read-only Git:**

- Frozen commit/tree values and the freeze rule in `docs/heldout-evaluation.md:7-25`.
- The current `analyzer/src` tree hash equals the frozen hash.
- Case-selection rule, ranking, diversity rule, backup rule, and metric definitions in `docs/heldout-evaluation.md`.
- Compiler coverage algorithm and miss reasons in `CompilerCrosscheck.java` and its test (`CompilerCrosscheckTest.java`).
- Sampling code, seed `20261214`, strata, and Wilson interval in `scripts/heldout_metrics.py`.
- Branch/write scope: I only wrote docs under `docs/study/`.

**Assumed / uncertain (and deliberately not checked by running things):**

- I did not run Docker, the analyzer, tests, or `heldout_metrics.py`, and I did not read the in-progress held-out result JSON/text files. Statements about results are design expectations, not result claims.
- The doc header says "proposed, not run"; the user says the run is in progress. I do not know from my own inspection whether the run is complete, whether a backup was used, or what the final numbers are.
- The 173 eligible-case count, image existence, benchmark metadata accuracy, and offline `-pre` build behavior are documented claims in `heldout-evaluation.md`; I assumed they are accurate and did not re-verify them.
- **Minor unsure point:** docs say held-out cases were selected using only metadata and image availability, but `scripts/heldout_metrics.py` and the untracked report files existed/changed while I worked because the run is active. I did not inspect their contents, so I cannot verify the selection from raw benchmark files myself.

## 6. Interview questions and short model answers

**Q1. Why freeze the analyzer during the held-out run?**
A. So the evaluation measures one known, reproducible version and nobody can tune rules after seeing held-out failures. The doc fixes commit `5609f82` and the `analyzer/src` tree hash; a changed tree invalidates the run. Otherwise the held-out set would quietly become a tuning set.

**Q2. What makes a case "held out", and why is `ea03` not independent?**
A. Held-out cases were selected from metadata without consulting analyzer output/logs/known limitations, excluded cases already opened, and had metrics fixed before running. `ea03` was used to develop/tune linking rules and expectations, so its `79/79` coverage only shows the rules fit the tuning case; `0e8625` was the first unseen run (`6/8`).

**Q3. Why are backups only allowed for environment failures?**
A. Substituting a backup because of an analyzer result would bias the sample toward easy/successful cases. Environment failure (image/source extraction/offline classpath) is unrelated to analyzer behavior, so the pre-registered backup rule keeps the run feasible without cherry-picking.

**Q4. What exactly does compiler-error coverage measure, and what does it not measure?**
A. It measures recall against the real compiler: for each unique `-breaking` compiler error, is there at least one `affected` use in the same file and line? It does not measure precision, does not require column match, and does not prove every affected use is a compiler error; precision is measured by the separate stratified `javap` manual sample.

**Q5. Why can an affected use exist without a compiler error, and a compiler error without an affected use?**
A. The Linker is signature/hierarchy-level and does not simulate overload resolution, so a surviving overload can still compile an affected call (false positive). Conversely, javac can reject a line for a reason not captured by frozen linking rules (for example an added abstract method or override gap), producing a coverage miss; these are reported with a reason instead of hidden.

# Manual Verdict Review Protocol

This protocol checks a seeded sample of analyzer verdicts by hand while keeping the reviewer blind to the analyzer's answer until every judgement is locked. It is designed to make false negatives visible, because a missed breakage is costlier than an unnecessary warning.

The analyzer, case list, sampling script, seed, and existing results are frozen inputs. This protocol never edits, redraws, or reruns them. A review round uses only the sampler and blinded export from `scripts/heldout_metrics.py`, a completed copy of `REVIEW_SHEET_TEMPLATE.md`, and (if needed) a separate unblinding key.

## 1. Terms

The analyzer status names come from `docs/analysis-schema.md`:

- **`affected`**: the use is linked to at least one `apiChanges` id; the referenced old type/signature was removed or changed. This is the analyzer's break flag, not a guarantee that javac rejects the line.
- **`unaffected`**: the use is explicitly listed with no linked changes and has a `reason`.
- **`unresolved`**: the analyzer could not classify the node. The normal location is the report's `unresolved` array (the schema also permits a use status of `unresolved` on the failure path). No verdict was produced, so a breakage could hide here.

Other terms:

- **Item**: one sampled case entry: a use in the `affected` or `unaffected` stratum, or an unresolved entry in the `unresolved` stratum.
- **Question**: for every item, the same question: "Would this break on upgrade?"
- **Reviewer judgement**: one of `BREAKS`, `DOES_NOT_BREAK`, or `CANNOT_DETERMINE`.
- **Sampling strata**: `affected`, `unaffected`, and `unresolved`.
- **Miss-risk strata**: `unaffected` and `unresolved`. A false negative can hide in either: `unaffected` is a confident no-break call, and `unresolved` is an abstention where no answer was given. `unaffected` remains the higher-priority stratum; `unresolved` is mandatory and must not be skipped.
- **Flag stratum**: `affected`, where a wrong call is a false positive.

## 2. Authoritative sampler and blinded export

The sample and the exported blinded sheet must both come from `scripts/heldout_metrics.py`. Do not hand-pick items, redraw a stratum, use another sampler, or build an ad hoc blinded sheet from a different export. The script and seed are frozen inputs; do not modify them during a review round.

### What the script currently does

Checked against the current `scripts/heldout_metrics.py`:

- Its `sample` subcommand loads the fixed `CASES` list (currently four case SHAs, in script order) from `reports/<sha>-analysis.json`.
- It uses one Python RNG, `random.Random(20261214)` (`SEED = 20261214`), and a per-stratum cap `PER_STRATUM = 10`.
- For each case in `CASES` order, it splits `report["uses"]` by `u["status"]` into `affected` and `unaffected`. It processes those strata in that order and draws `k = min(10, len(population))` items with `rng.sample(population, k)` (uniformly, without replacement, sharing the same RNG stream across all cases and strata). If a stratum has fewer than 10 entries, it takes all of them and does not top up.
- It does **not** currently draw an `unresolved` stratum. Unresolved entries are only counted in `summary` totals and `unresolvedRate`; no unresolved item is added to the sample.
- Its output is not blinded. `reports/heldout-metrics.json` and `reports/heldout-sample.txt` contain case SHAs, item IDs, analyzer status, change descriptions, reasons, and automatic metrics. No blinded-sheet exporter exists in the current script.
- It does **not** currently implement an unaffected-heavy allocation: it uses equal per-case caps of up to 10 `affected` and 10 `unaffected` items.
- Its `score` subcommand reads an adjudicator verdicts JSON and reports `affected`, `unaffected`, and pooled rates with Wilson 95% intervals; it does not handle `unresolved`.

### Required contract before a review round

Because the current script lacks the `unresolved` stratum and the blinded export, output from the current version cannot satisfy this protocol. Do not patch the script inside a review round and do not hand-build a substitute. Before a round starts, the script must be updated in a separate change (with its own review and commit) so that `scripts/heldout_metrics.py`:

1. samples all three strata (`affected`, `unaffected`, `unresolved`) with the recorded seed and deterministic procedure, including unresolved entries from the report's `unresolved` array (and any `uses` entry whose status is `unresolved`);
2. exports the blinded review sheet itself, using only the allowed pack columns and keeping the `review_id -> item/status` key separate;
3. produces the sampling metadata needed below: frame count, sampled count, and inclusion probability for each stratum, plus the script commit/version and seed reference.

If the script has not been updated, stop: the round is blocked. Record this limitation rather than treating an older sample or an unblinded file as compliant. If the script changes later, update this section to describe its actual behavior.

## 3. Sampling and weighting

### Three-stratum seeded draw

1. The sampling frame is the frozen report population split into `affected`, `unaffected`, and `unresolved` entries. Do not add, remove, or replace cases or items after looking at them.
2. Let the frame sizes be `N_A`, `N_U`, and `N_R` (for affected, unaffected, unresolved) and the sampled counts be `n_A`, `n_U`, and `n_R`. Draw with the frozen seed through `scripts/heldout_metrics.py`, without replacement, and record per case and pooled:
   - inclusion probabilities `pi_h = n_h / N_h`;
   - design weights `w_h = 1 / pi_h`.
3. The intended allocation is unaffected-heavy: give `unaffected` the larger share of review capacity and, where feasible, a higher inclusion probability than `affected`. Sample `unresolved` as a mandatory miss-risk stratum with nonzero allocation, not as an optional afterthought. Record the actual allocation rather than assuming this was achieved; the current script's equal 10/10 caps do not meet this requirement.
4. Never redraw a sample, change the seed, or replace an item because it is hard or surprising.

### What "weight more heavily" means in analysis

The heavy weighting has two distinct parts; keep them separate:

1. **Sampling/attention**: sample the `unaffected` stratum more heavily than `affected` so missed breakages have a better chance of appearing in the review. Sampling `unresolved` is also required because it is a blind spot where breakages can hide.
2. **Error cost and reporting**: report `unaffected` and `unresolved` miss-risk results first. For any combined estimate, use inverse-inclusion design weights `w_h` so the enriched sample is not mistaken for deployment prevalence. For the single cost-weighted summary, give false negatives a larger weight than false positives.

Before unblinding, fix positive costs `C_FN > C_FP` and record them on the sheet. This protocol does not prescribe the ratio. If no ratio was supplied by the evaluation owner, pre-register one and also report a sensitivity table across ratios (for example 2:1, 5:1, 10:1). Do not choose the ratio after seeing the errors.

## 4. Preparing the blinded pack

The blinded pack is exported by `scripts/heldout_metrics.py`. The reviewer must not open analyzer outputs, the sampling key, or the filled post-unblinding section while reviewing.

Each pack row contains only:

- an opaque `review_id`,
- the code line under review,
- the old API signature,
- the new API signature,
- a short pre-agreed context field only if needed to interpret them (for example language and old/new package version),
- the question: "Would this break on upgrade?"

For an unresolved entry, use only the neutral fields available from the frozen inputs; if no old/new signature could be linked, show a neutral placeholder such as `not linked in supplied context`, not the analyzer's `unresolved` label, exception text, or other verdict-bearing metadata. The pack must not contain analyzer status, rationale, score or exception reason, stratum, original case ID, file path that reveals the result, or any link to the frozen results. Use opaque IDs and keep the `review_id -> case ID/analyzer status` key in a separate file held by the custodian. Shuffle pack order deterministically and record the procedure so position does not reveal stratum. Hash the final pack and record the hash on the review sheet before review begins.

If the provided context is insufficient to answer the question, that is a finding for the item: judge `CANNOT_DETERMINE` and say what is missing. Do not look up the analyzer or original result to fill the gap.

## 5. Blind review

Review every sampled item once, in pack order, working only from the pack. Do not skip items, change the sample, or compare notes with analyzer output. For each item record:

- **Judgement**: `BREAKS`, `DOES_NOT_BREAK`, or `CANNOT_DETERMINE`.
- **Evidence**: cite the visible code/signature tokens that matter and explain the compatibility mechanism in one or two sentences. For a definite judgement, name the concrete contradiction or compatibility reason (for example removed parameter, changed arity, incompatible return type, or unchanged compatible call). For `CANNOT_DETERMINE`, state exactly what is missing or ambiguous.
- **Confidence**: `High`, `Medium`, or `Low`, using the definitions below. Confidence describes certainty in the judgement, not how severe a breakage would be.

| Confidence | Meaning |
|---|---|
| `High` | The visible evidence directly forces the judgement; no plausible reading of the supplied material changes it. |
| `Medium` | The judgement is likely, but depends on a normal, conventional interpretation of the supplied code/signatures. |
| `Low` | Both outcomes are plausible from the supplied material, or important context is missing. Use `CANNOT_DETERMINE` instead of a fake definite call when the material does not support either answer. |

A low-confidence but definite call remains a definite call. Uncertainty about the item's ground truth is recorded as `CANNOT_DETERMINE`, not hidden inside the evidence field.

### Lock before unblinding

After the last item:

1. Check that every sampled item has a judgement, evidence, and confidence.
2. Sign and timestamp the lock block in UTC and record the completed sheet's SHA-256 hash.
3. Freeze the sheet. Do not edit locked judgements, evidence, or confidence after seeing any analyzer status.

If a genuine typo or transcription error is found after unblinding, leave the original row intact and add an amendment entry with the reason, time, and both values. Report results using the original locked call, with the amended version shown as a sensitivity check.

## 6. Unblinding and comparison

Only after the sheet is locked, join the key to the review sheet by `review_id` and enter the analyzer status in the post-unblinding table. Classify every item:

| Reviewer judgement | Analyzer `affected` | Analyzer `unaffected` | Analyzer `unresolved` |
|---|---|---|---|
| `BREAKS` | Agreement, true positive | **False negative (`FN`)** | **False negative (`FN`, unresolved)** |
| `DOES_NOT_BREAK` | **False positive (`FP`)** | Agreement, true negative | Confirmed non-break; unresolved abstention (not `FP`) |
| `CANNOT_DETERMINE` | **Unclear** | **Unclear** | **Unclear** |

- **False negative (`FN`)**: analyzer `unaffected`, reviewer `BREAKS`. The analyzer gave a confident no-break answer, but the item breaks.
- **False negative, unresolved (`FN`, unresolved)**: analyzer `unresolved`, reviewer `BREAKS`. The analyzer gave no answer, and a breakage was hiding in that blind spot. Report the unresolved and unaffected FN counts separately, and also combine them for the missed-breakage total.
- **False positive (`FP`)**: analyzer `affected`, reviewer `DOES_NOT_BREAK`.
- **Unclear**: reviewer `CANNOT_DETERMINE`, or the item's evidence/signatures are ambiguous or defective enough that the disagreement cannot be resolved either way. Do not force an unclear item into `FN` or `FP`.
- An `unresolved` item judged `DOES_NOT_BREAK` is not a false positive because the analyzer made no positive break claim. Record it as an unresolved abstention/confirmed non-break and do not count it as an analyzer error of either type.

All non-agreement items must be classified as `FN`, `FP`, or `unclear`. An unclear item is not an agreement and is not counted as a definite analyzer error; report it separately in every stratum. If a locked definite judgement is later found to rest on a misread item, classify using the locked judgement and move the corrected reading to the amendment/sensitivity log rather than silently rewriting history.

## 7. Reporting

Report, by stratum (`affected`, `unaffected`, `unresolved`) and overall:

- frame sizes, sample sizes, inclusion probabilities, and design weights;
- raw counts and rates of `BREAKS`, `DOES_NOT_BREAK`, and `CANNOT_DETERMINE`;
- agreement counts;
- all disagreement counts, with `FN` on `unaffected`, `FN` on `unresolved`, `FP` on `affected`, and `unclear` separated;
- **primary result: the false-negative rate among analyzer-`unaffected` items**, shown both over all sampled unaffected items and over decided (non-unclear) unaffected items, with the unclear count alongside;
- **unresolved-stratum result: the reviewed breakage rate among sampled `unresolved` items** (`FN, unresolved` divided by all sampled unresolved, and by decided unresolved), plus its unclear count; clearly label it as an unresolved blind-spot rate, not a conventional precision estimate;
- **combined missed-breakage rate** over `unaffected` plus `unresolved` (FN counts from both miss-risk strata), using the appropriate design weights and showing both strata separately as well as combined;
- the false-positive rate among analyzer-`affected` items with the same two denominators;
- design-weighted frame estimates using `w_h = 1 / pi_h`;
- the pre-registered cost-weighted loss `C_FN * (weighted FN on unaffected + weighted FN on unresolved) + C_FP * (weighted FP on affected)`, plus the cost-ratio sensitivity table;
- the limitation that a small sample, a sample that was not unaffected-heavy, or a sample missing the unresolved stratum may give wide or unrepresentative uncertainty, and that `unclear` items are not evidence that the analyzer was right.

Raw agreement on an enriched sample is not an estimate of deployment accuracy. Always show the unaffected-stratum and unresolved-stratum miss-risk results alongside any headline number.

## 8. Short guide for reviewing yourself

1. **Use the script, not a hand-made sample.** Confirm `scripts/heldout_metrics.py` has the three-stratum, seeded sampler and blinded export required in section 2. If not, stop: do not use the old output as a blinded sheet.
2. **Make the pack without looking at verdicts.** Run the script's blinded export and keep the key (`review_id` to case ID and analyzer status) in a separate file you do not open. Do not browse analyzer reports or results files first.
3. **Start with a clean sheet.** Copy `REVIEW_SHEET_TEMPLATE.md`, fill the round metadata, and record the pack hash. Fix `C_FN > C_FP` before you see any item.
4. **Go one item at a time, in order.** Read only the code line and old/new signatures, ask "Would this break on upgrade?", then write `BREAKS`, `DOES_NOT_BREAK`, or `CANNOT_DETERMINE`. Add visible-token evidence and confidence. Do not skip, replace, or reorder items, and do not peek at the key or analyzer output.
5. **Lock before you look.** Check every row is complete, sign and timestamp the lock block, and record the sheet hash. Only then open the key and fill the post-unblinding section.
6. **Classify disagreements without rewriting history.** Mark each disagreement `FN`, `FP`, or `unclear` using section 6, separating `unresolved` breakages from `unaffected` false negatives. Report the unaffected-stratum FN rate first, then the unresolved-stratum breakage rate, then the affected-stratum FP rate. Apply the pre-registered cost weights and note any limitations.

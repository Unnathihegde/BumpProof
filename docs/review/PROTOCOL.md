# Manual Verdict Review Protocol

This protocol checks a seeded sample of analyzer verdicts by hand while keeping the reviewer blind to the analyzer's answer until every judgement is locked. It is designed to make false negatives visible, because a missed breakage is costlier than an unnecessary warning.

The analyzer, case list, sampling script, seed, and existing results are frozen inputs. This protocol never edits, redraws, or reruns them. A review round uses only the sampler and blinded export from `scripts/review_export.py`, a completed copy of `REVIEW_SHEET_TEMPLATE.md`, and (if needed) a separate unblinding key.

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

The sample and the exported blinded sheet must both come from `scripts/review_export.py`, which reads the finished held-out analysis reports. Do not hand-pick items, redraw a stratum, use another sampler, or build an ad hoc blinded sheet from a different export. The script, its fixed seed, and its fixed sample sizes are recorded here; do not modify them during a review round. `scripts/heldout_metrics.py` remains the frozen evaluation-metrics script and is not changed or used to build the manual-review pack.

### What `scripts/review_export.py` does

- It reads the four finished evaluable cases listed in its `CASES` tuple, in fixed order, from `reports/<sha>-analysis.json`.
- It uses `SEED = 20261215` with one Python RNG, `random.Random(SEED)`.
- It builds three strata: `affected` and `unaffected` from `report["uses"]`, and `unresolved` from `report["unresolved"]` plus any `uses` entry whose status is `unresolved`.
- Fixed requested sample sizes are `affected: 5` and `unaffected: 15`. For those strata it draws `k = min(requested, population)` with `rng.sample` (without replacement, sharing the same RNG stream).
- `unresolved` is stratified by case with a fixed quota of `3` per case (`UNRESOLVED_PER_CASE = 3`), taking all entries if a case has fewer than 3. Within each case, in `CASES` order, it takes `inLibraryScope` entries first and fills any remaining quota from other unresolved entries, using the same RNG stream. At the finished run the unresolved populations are `115827: 10`, `c7c959: 5`, `8e1f0f: 1`, `5b90: 953`, so the unresolved sample is `3 / 3 / 1 / 3 = 10` total.
- At the finished run the population sizes are `affected: 5`, `unaffected: 23`, `unresolved: 969`, so the actual sample is `affected: 5`, `unaffected: 15`, `unresolved: 10` = 30 items. Manifest per-case details record in-scope and out-of-scope unresolved counts and how many came from each.
- It shuffles the selected items with the same RNG before assigning opaque review IDs, so the sheet order does not group by stratum.
- It writes `reports/review-export/blinded-review-sheet.csv` with only `review_id`, `code_line`, `old_api_signature`, `new_api_signature`, and the question. Analyzer status, reason, case identity, and change descriptions are omitted. Unresolved rows show `(not recorded)` in both signature fields because the frozen report has no linked signature for them.
- It writes the verdict key separately to `reports/review-export/review-key.json` and logs the seed, sizes, population counts, input hashes, and output hashes in `reports/review-export/manifest.json`.

### Case-list result

The frozen pre-registration (`docs/heldout-evaluation.md`) lists **5 primary cases plus 2 pre-registered backups** (7 listed in total; 5 are the primary plan). `scripts/heldout_metrics.py` has **4** cases in its `CASES` list, and `scripts/review_export.py` reads the same **4** finished evaluable cases. The difference is environmental/eligibility, not analyzer verdict: primary 1 (`8502`) failed symlink extraction, primary 2 (`249c`) had no offline Maven classpath, backup `5b90` filled the fourth evaluated slot, and backup 7 (`abe2`) was also not evaluable because its updated jar was empty. Primaries 3-5 remain evaluable; the result is 4 evaluable cases out of the 7 pre-registered.

If `scripts/review_export.py` changes later, update this section to describe its actual behavior and sizes.

## 3. Sampling and weighting

### Three-stratum seeded draw

1. The sampling frame is the frozen report population split into `affected`, `unaffected`, and `unresolved` entries. Do not add, remove, or replace cases or items after looking at them.
2. Let the frame sizes be `N_A`, `N_U`, and `N_R` (for affected, unaffected, unresolved) and the sampled counts be `n_A`, `n_U`, and `n_R`. Draw with the frozen seed through `scripts/review_export.py`, without replacement, and record per case and pooled:
   - inclusion probabilities `pi_h = n_h / N_h`;
   - design weights `w_h = 1 / pi_h`.
3. The allocation is unaffected-heavy: the current fixed sample is `affected: 5`, `unaffected: 15`, and `unresolved` at a fixed quota of 3 per case (`3 / 3 / 1 / 3 = 10` actual), giving `unaffected` the largest review share. Within each case, `unresolved` entries with `inLibraryScope` true are sampled before other unresolved entries, and the quota is filled from all unresolved entries when in-scope entries are fewer than 3. Record the actual allocation, per-case unresolved counts, and frame sizes from `manifest.json`; do not assume a different split.
4. Never redraw a sample, change the seed, or replace an item because it is hard or surprising.

### What "weight more heavily" means in analysis

The heavy weighting has two distinct parts; keep them separate:

1. **Sampling/attention**: sample the `unaffected` stratum more heavily than `affected` so missed breakages have a better chance of appearing in the review. Sampling `unresolved` is also required because it is a blind spot where breakages can hide.
2. **Error cost and reporting**: report `unaffected` and `unresolved` miss-risk results first. For any combined estimate, use inverse-inclusion design weights `w_h` so the enriched sample is not mistaken for deployment prevalence. For the single cost-weighted summary, give false negatives a larger weight than false positives.

Before unblinding, fix positive costs `C_FN > C_FP` and record them on the sheet. This protocol does not prescribe the ratio. If no ratio was supplied by the evaluation owner, pre-register one and also report a sensitivity table across ratios (for example 2:1, 5:1, 10:1). Do not choose the ratio after seeing the errors.

## 4. Preparing the blinded pack

The blinded pack is exported by `scripts/review_export.py`. The reviewer must not open analyzer outputs, the sampling key, or the filled post-unblinding section while reviewing.

Each pack row contains only:

- an opaque `review_id`,
- the code line under review,
- the old API signature,
- the new API signature,
- a short pre-agreed context field only if needed to interpret them (for example language and old/new package version),
- the question: "Would this break on upgrade?"

For an unresolved entry, use only the neutral fields available from the frozen inputs; if no old/new signature could be linked, show the neutral placeholder `(not recorded)`, not the analyzer's `unresolved` label, exception text, or other verdict-bearing metadata. The pack must not contain analyzer status, rationale, score or exception reason, stratum, original case ID, file path that reveals the result, or any link to the frozen results. Use opaque IDs and keep the `review_id -> case ID/analyzer status` key in a separate file held by the custodian. Shuffle pack order deterministically and record the procedure so position does not reveal stratum. Hash the final pack and record the hash on the review sheet before review begins.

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

1. **Use the script, not a hand-made sample.** Confirm `scripts/review_export.py` has the three-stratum, seeded sampler and blinded export required in section 2. If not, stop: do not use an older or unblinded output as a blinded sheet.
2. **Make the pack without looking at verdicts.** Run `scripts/review_export.py` and keep the separate key (`reports/review-export/review-key.json`) closed until lock. Do not browse analyzer reports or results files first.
3. **Start with a clean sheet.** Copy `REVIEW_SHEET_TEMPLATE.md`, fill the round metadata, and record the pack hash. Fix `C_FN > C_FP` before you see any item.
4. **Go one item at a time, in order.** Read only the code line and old/new signatures, ask "Would this break on upgrade?", then write `BREAKS`, `DOES_NOT_BREAK`, or `CANNOT_DETERMINE`. Add visible-token evidence and confidence. Do not skip, replace, or reorder items, and do not peek at the key or analyzer output.
5. **Lock before you look.** Check every row is complete, sign and timestamp the lock block, and record the sheet hash. Only then open the key and fill the post-unblinding section.
6. **Classify disagreements without rewriting history.** Mark each disagreement `FN`, `FP`, or `unclear` using section 6, separating `unresolved` breakages from `unaffected` false negatives. Report the unaffected-stratum FN rate first, then the unresolved-stratum breakage rate, then the affected-stratum FP rate. Apply the pre-registered cost weights and note any limitations.

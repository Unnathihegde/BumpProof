# Manual Verdict Review Sheet

Protocol: [`PROTOCOL.md`](PROTOCOL.md)

> Keep everything above **Post-unblinding comparison** hidden from the reviewer until the lock block is complete.

## Round metadata

- Round ID: `__________`
- Reviewer: `__________`
- Review date (UTC): `__________`
- Pack file and SHA-256: `__________`
- Protocol version/commit: `__________`
- Sampler/blinded exporter: `scripts/review_export.py` at commit/version: `__________`
- Seed and sample sizes: `seed=20261215`; `affected=5`, `unaffected=15`, `unresolved=3 per case` (10 total; verify against `manifest.json`): `__________`
- Cost weights fixed before unblinding: `C_FN = ____`, `C_FP = ____` (`C_FN > C_FP` required)
- Second/amendment reviewer (if any): `__________`

### Blinding and sampler checks (complete before starting)

- [ ] The sample and blinded sheet were exported by `scripts/review_export.py`; I did not hand-pick items or build the sheet from an unblinded output file.
- [ ] The script's sampler includes all three strata: `affected`, `unaffected`, and `unresolved`, using fixed seed `20261215`, sizes `5 / 15 / 10`, and unresolved quota `3 per case` with `inLibraryScope` entries sampled first within each case.
- [ ] Frame counts, sampled counts, and inclusion probabilities are recorded below before review.
- [ ] Pack rows contain only `review_id`, code line, old signature, new signature, agreed context (if any), and the upgrade question.
- [ ] No analyzer status (`affected` / `unaffected` / `unresolved`), rationale, score, exception reason, case ID, or results link is visible.
- [ ] Item order does not reveal stratum.
- [ ] Sampling key is stored separately and will not be opened until the lock is complete.
- [ ] Cost weights were fixed before unblinding.

If the script does not yet support the three-stratum sample and blinded export, stop and do not start the review.

## Blinded review

Question for every item: **Would this break on upgrade?**

Judgement: `BREAKS` / `DOES_NOT_BREAK` / `CANNOT_DETERMINE`  
Confidence: `High` / `Medium` / `Low` (see the protocol definitions)

Copy one row per sampled item, in pack order. Custodian pre-fills the first five columns from the blinded pack; reviewer fills the last three. For an unresolved entry with no linked signature, the pack uses a neutral placeholder, not the analyzer's `unresolved` label or exception text.

| Review ID | Code line | Old API signature | New API signature | Would this break on upgrade? | Judgement | Evidence (cite visible tokens and explain why) | Confidence |
|---|---|---|---|---|---|---|---|
| R-001 | | | | Would this break on upgrade? | | | |
| R-002 | | | | Would this break on upgrade? | | | |
| R-003 | | | | Would this break on upgrade? | | | |

## Lock (complete before unblinding)

- Items in pack: `____`
- Items with judgement, evidence, and confidence: `____`
- [ ] I completed every item using only the blinded pack and did not view any analyzer status.
- [ ] I understand that locked judgements must not be edited after unblinding; later corrections go in the amendment log.

Reviewer signature/name: `__________`  
Locked at (UTC): `__________`  
Completed sheet SHA-256: `__________`

## Post-unblinding comparison

Enter this section only after the lock block is complete and the sheet hash is recorded.

Analyzer status labels (from `docs/analysis-schema.md`): `affected` / `unaffected` / `unresolved`.

| Review ID | Locked judgement | Locked confidence | Analyzer status | Comparison | Disagreement class | Basis / unresolved issue | Amendment or notes |
|---|---|---|---|---|---|---|---|
| R-001 | | | | | | | |
| R-002 | | | | | | | |
| R-003 | | | | | | | |

Comparison: `agreement` / `disagreement` / `unresolved abstention`  
Disagreement class: `FN` / `FP` / `unclear` / `n/a`
- `FN` = analyzer `unaffected`, locked judgement `BREAKS`.
- `FN (unresolved)` = analyzer `unresolved`, locked judgement `BREAKS` (breakage hidden in a blind spot).
- `FP` = analyzer `affected`, locked judgement `DOES_NOT_BREAK`.
- `unclear` = locked judgement `CANNOT_DETERMINE`, or the disagreement cannot be resolved from the supplied material.
- `n/a` (unresolved abstention) = analyzer `unresolved`, locked judgement `DOES_NOT_BREAK`; the analyzer made no break claim, so this is not an `FP`.

### Sampling and weighting record

Record frame sizes, sample sizes, and inclusion probabilities for all three strata.

| Stratum | Frame N | Sampled n | Inclusion pi = n/N | Design weight 1/pi |
|---|---:|---:|---:|---:|
| Analyzer `affected` | | | | |
| Analyzer `unaffected` | | | | |
| Analyzer `unresolved` | | | | |
| **Total** | | | | |

Unaffected-heavy allocation? `yes / no / not implemented by current script` — notes: `__________`  
Notes on unresolved sampling or deviations: `__________`

### Locked judgement counts by analyzer status

| Analyzer status | Reviewed | `BREAKS` | `DOES_NOT_BREAK` | `CANNOT_DETERMINE` |
|---|---:|---:|---:|---:|
| `affected` | | | | |
| `unaffected` | | | | |
| `unresolved` | | | | |
| **Total** | | | | |

### Confusion counts

| Locked reviewer judgement | Analyzer `affected` | Analyzer `unaffected` | Analyzer `unresolved` | Total |
|---|---:|---:|---:|---:|
| `BREAKS` | Agreement (TP): `____` | FN: `____` | FN (unresolved): `____` | `____` |
| `DOES_NOT_BREAK` | FP: `____` | Agreement (TN): `____` | Unresolved abstention, not FP: `____` | `____` |
| `CANNOT_DETERMINE` | Unclear: `____` | Unclear: `____` | Unclear: `____` | `____` |
| **Total** | `____` | `____` | `____` | `____` |

### Rates and weighted results

| Measure | All sampled items in stratum | Decided items only (exclude `CANNOT_DETERMINE`) | Unclear count |
|---|---:|---:|---:|
| **Primary: FN rate in `unaffected` stratum** | `____ / ____ = ____%` | `____ / ____ = ____%` | `____` |
| **Unresolved blind-spot breakage rate in `unresolved` stratum** (`FN (unresolved)`) | `____ / ____ = ____%` | `____ / ____ = ____%` | `____` |
| FP rate in `affected` stratum | `____ / ____ = ____%` | `____ / ____ = ____%` | `____` |

- Unresolved per-case sample sizes from manifest (`115827 / c7c959 / 8e1f0f / 5b90`): `____ / ____ / ____ / ____`
- Unresolved sampled from `inLibraryScope` / other: `____ / ____`
- Combined missed-breakage count (FN on `unaffected` + `FN (unresolved)`): `____`
- Combined missed-breakage rate over `unaffected` + `unresolved` sampled items: `____ / ____ = ____%`
- Design-weighted FN count estimate on `unaffected` (`sum w_i` over FN items): `__________`
- Design-weighted FN count estimate on `unresolved` (`sum w_i` over FN (unresolved) items): `__________`
- Design-weighted FP count estimate on `affected` (`sum w_i` over FP items): `__________`
- Design-weighted true-negative count estimate on `unaffected` (`sum w_i` over agreement TN items): `__________`
- Design-weighted true-positive count estimate on `affected` (`sum w_i` over agreement TP items): `__________`
- Cost-weighted loss = `C_FN * (weighted FN unaffected + weighted FN unresolved) + C_FP * weighted FP affected`: `__________`
- Cost-ratio sensitivity results: `__________`
- Points/interval estimate method (if used): `__________`
- Raw sample agreement (for reference only; not deployment accuracy): `__________`
- Limitations / deviations from protocol: `__________`

## Amendment log (only if needed after lock)

| Time (UTC) | Review ID | Field | Locked value | Amended value | Reason | Who |
|---|---|---|---|---|---|---|
| | | | | | | |

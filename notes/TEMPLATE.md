# {{sha}} — {{project}}

| | |
|---|---|
| PR | {{url}} |
| Library | `{{library}}` |
| Version | `{{old_version}}` → `{{new_version}}` ({{update_type}}) |
| BUMP category | `{{expected_category}}` · Java {{java}} |
| Observed by run_case.py | `{{observed}}` |
| Log | `{{log_path}}` |

## 1. First compiler error

```
{{first_error_block}}
```

## 2. Call site(s) in the project

<!-- file:line for each place our code touches the changed API.
     This is exactly what the Java analyzer will have to find automatically. -->

## 3. Why it breaks (one sentence)

## 4. How I would fix it

<!-- Write this BEFORE opening tools/bump/fixes/.
     Reading the answer first turns this into copy-paste and kills the signal. -->

## 5. Mechanical or design decision?

- [ ] mechanical (rename / signature / import / null-check)
- [ ] needs a design decision (behaviour, config, or architecture changes)

## 6. Confidence (1–5) and time spent

## 7. Would a probe have caught this?

<!-- Build break only, or is there also a silent behaviour change that a
     compiling patch could hide? That distinction is the BumpProof thesis. -->

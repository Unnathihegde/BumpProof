# BumpProof-Real Results

Total cases: **178** | Evaluated: **10** | Infra failed: **168** | Analyzer failed: **0**

Infra failure reasons: `docker_unavailable`: 168

## Pooled Metrics (Evaluated Cases Only)

| Scope / Tool | TP | FP | FN | Precision% | Recall% | F1% | Unresolved% | Runtime (s) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `overall` / `bumpproof` | 108 | 58 | 44 | 65.06 | 71.05 | 67.92 | 78.38 | 365.90 |
| `overall` / `import_grep` | 85 | 970 | 67 | 8.06 | 55.92 | 14.08 | - | - |
| `overall` / `japicmp_names` | 104 | 2265 | 48 | 4.39 | 68.42 | 8.25 | - | - |
| `dev` / `bumpproof` | 30 | 40 | 42 | 42.86 | 41.67 | 42.25 | 96.09 | 302.72 |
| `dev` / `import_grep` | 26 | 247 | 46 | 9.52 | 36.11 | 15.07 | - | - |
| `dev` / `japicmp_names` | 24 | 783 | 48 | 2.97 | 33.33 | 5.46 | - | - |
| `test` / `bumpproof` | 78 | 18 | 2 | 81.25 | 97.50 | 88.64 | 16.67 | 63.18 |
| `test` / `import_grep` | 59 | 723 | 21 | 7.54 | 73.75 | 13.69 | - | - |
| `test` / `japicmp_names` | 80 | 1482 | 0 | 5.12 | 100.00 | 9.74 | - | - |

## Miss Cause Classification

| Cause | Count |
| --- | ---: |
| extraction gap | 47 |
| transitive | 1 |

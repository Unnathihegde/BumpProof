# BumpProof-Real Results

Total cases: **137** | Evaluated: **6** | Infra failed: **131** | Analyzer failed: **0**

Infra failure reasons: `docker_unavailable`: 131

## Pooled Metrics (Evaluated Cases Only)

| Scope / Tool | TP | FP | FN | Precision% | Recall% | F1% | Unresolved% | Runtime (s) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `overall` / `bumpproof` | 30 | 32 | 42 | 48.39 | 41.67 | 44.78 | 96.53 | 293.43 |
| `overall` / `import_grep` | 26 | 247 | 46 | 9.52 | 36.11 | 15.07 | - | - |
| `overall` / `japicmp_names` | 24 | 783 | 48 | 2.97 | 33.33 | 5.46 | - | - |
| `dev` / `bumpproof` | 30 | 32 | 42 | 48.39 | 41.67 | 44.78 | 96.53 | 293.43 |
| `dev` / `import_grep` | 26 | 247 | 46 | 9.52 | 36.11 | 15.07 | - | - |
| `dev` / `japicmp_names` | 24 | 783 | 48 | 2.97 | 33.33 | 5.46 | - | - |
| `test` / `bumpproof` | 0 | 0 | 0 | 0.00 | 0.00 | 0.00 | 0.00 | 0.00 |
| `test` / `import_grep` | 0 | 0 | 0 | 0.00 | 0.00 | 0.00 | - | - |
| `test` / `japicmp_names` | 0 | 0 | 0 | 0.00 | 0.00 | 0.00 | - | - |

## Miss Cause Classification

| Cause | Count |
| --- | ---: |
| extraction gap | 45 |

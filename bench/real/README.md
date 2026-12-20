# BumpProof-Real Benchmark

Evaluates BumpProof on all eligible BUMP benchmark cases in `data/benchmark/`.

## Eligibility

A case in `data/benchmark/*.json` is eligible when:
- `failureCategory == "COMPILATION_FAILURE"`
- `updatedDependency.updatedFileType == "JAR"`
- `updatedDependency.versionUpdateType` is in `{"major", "minor", "patch"}`

## Deterministic `dev` / `test` Split

Each eligible case is assigned deterministically from its `sha` (the 40-char commit hash):

```python
bucket = int(hashlib.sha256(sha.encode("utf-8")).hexdigest(), 16) % 10
split = "test" if bucket < 2 else "dev"
```

- **`test` (`bucket in {0, 1}`, ~20%):** held-out evaluation split. **Never use `test` cases for debugging, rule tuning, or threshold selection.**
- **`dev` (`bucket in {2..9}`, ~80%):** development split used for error analysis and fixing analyzer gaps.

## Case Statuses

Every case ends in exactly one status:
- `evaluated`: analyzer ran and produced a valid report with compiler errors in `-breaking.log`.
- `infra_failed`: environment/reproduction failure (`docker_unavailable`, `image_missing`, `maven_offline_failure`, `no_compiler_errors_in_log`, `extract_failed`). Excluded from accuracy denominators so infra failures are never counted as misses.
- `analyzer_failed`: extraction succeeded, but the Java analyzer or schema validation failed.

## Running

```text
python scripts/bench_real.py --limit 10
python scripts/bench_real.py --workers 4
```

Results are cached per case in `work/<sha>/bench_real_cache.json` and aggregated to `bench/results/real.json` and `bench/results/real.md`.

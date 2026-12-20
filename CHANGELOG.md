# Changelog

## [0.2.0] - 2026-12-20

### Added
- **Benchmarks (`BumpProof-Synth` & `BumpProof-Real`):**
  - `bench/synth/`: 67 self-contained synthetic cases (no Docker, no network) with `javac`-derived ground truth, `scripts/bench_synth.py`, `import-grep` and `japicmp-names` baselines, and a `pytest` F1 regression gate (`tests/test_bench_synth.py`).
  - `bench/real/` & `scripts/bench_real.py`: resumable, parallel runner over 178 eligible BUMP cases (`137` `dev` / `41` `test` via `sha256(sha) % 10`) with status separation (`evaluated`, `infra_failed`, `analyzer_failed`) and per-miss cause classification.
- **Java & Python test suite + coverage gates:**
  - Added `JarDiffTest`, `ArtifactOwnershipTest`, `ManifestTest`, and `AnalyzerMainTest`; converted repetitive assertions to `@ParameterizedTest`.
  - Added JaCoCo `0.8.14` HTML/XML reporting and an 82% bundle line-coverage gate in `analyzer/pom.xml` (raising coverage from `76.76%` to `82.70%+`).
  - Migrated Python tests to `pytest` (`pyproject.toml`, `ruff` linting, `pytest-cov`).
- **Docs & CI automation:**
  - Consolidated evaluation history into `docs/history.md`, added `docs/roadmap.md`, tightened `docs/analysis-schema.md` and `docs/limitations.md`, and kept a sample report in `examples/sample-analysis-report.json`.
  - Rewrote `README.md` with `scripts/render_results.py` to keep `bench/results/` tables synchronized.
  - Updated `.github/workflows/ci.yml`, `.github/workflows/docker.yml`, and added `.github/workflows/bench-real.yml`.

### Fixed
- **Static-import attribution (`SourceScan`):** resolved `import static` members and static-imported field `NameExpr`s (synthetic `static_imports` F1 `57.14%` → `100.00%`).
- **Multi-line call-chain line attribution (`SourceScan`):** anchored `MethodCallExpr` and `FieldAccessExpr` uses to the member-name line rather than the receiver-start line (synthetic `multiline_chains` F1 `0.00%` → `100.00%`, overall Synth F1 `71.43%` → `79.34%`).
- **Lombok unresolved filtering (`SourceScan`):** filtered synthetic `@Slf4j` logger and `@Getter`/`@Setter`/`@Data` accessor calls from `unresolved` (reducing `dev` unresolved rate from `96.88%` to `96.09%`).

### Removed
- Removed obsolete `docs/study/`, `docs/review/`, `notes/`, committed `reports/` artifacts, and held-out-only scripts (`scripts/review_export.py`, `scripts/final_check.py`, `scripts/verify_docs_numbers.py`).

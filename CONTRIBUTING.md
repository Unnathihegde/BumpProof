# Contributing

Thanks for considering a contribution to BumpProof. Issues and pull requests
against the `main` branch are welcome. See [docs/REPRODUCE.md](docs/REPRODUCE.md)
for exact test and reproduction commands.

## Development setup

- Python 3 with `jsonschema` (`python -m pip install jsonschema`).
- Java 11+ and Maven (the CI workflow uses Temurin 17 and Maven; locally you can
  run `python scripts/bootstrap_maven.py` to populate `tools/maven/`).
- Docker with Linux containers for the end-to-end Docker tests and the
  standalone CLI image.

## Tests and checks

Run these before opening a pull request:

```text
python -m unittest discover -s tests -v
python -m unittest tests/e2e/test_cli.py -v
mvn -B -f analyzer/pom.xml test
python scripts/verify_docs_numbers.py
python scripts/final_check.py
```

For Docker changes, also run `docker build -t bumpproof .` and run the e2e
tests with `BUMPPROOF_USE_DOCKER=1 BUMPPROOF_DOCKER_IMAGE=bumpproof`.

## Ground rules

- Do not edit files under `analyzer/` when reproducing a frozen evaluation, and
  do not change the evaluation scripts (`scripts/heldout_metrics.py`) without
  updating the pre-registered documentation and recording why.
- Do not commit local paths, credentials, secrets, review keys, or exported
  blinded review sheets. `python scripts/final_check.py` checks these.
- Keep documentation numbers tied to committed report files; update them with
  `python scripts/verify_docs_numbers.py` rather than by hand.
- Never merge your own pull request; ask for review.

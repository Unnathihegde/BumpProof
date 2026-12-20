# Roadmap

Open gaps identified during the v1/v2 evaluations and development runs:

- **[Scanner] Lombok-aware scanning** (`#1`): Resolve or model Lombok-generated members (`@Slf4j` `log` fields, getters/setters) so they do not inflate `unresolved` (328 of 2,374 v2 unresolved entries; 953 in `5b90`).
- **[Scanner] Multi-line call-chain line attribution** (`#2`): Record per-member-select line/column or match statement spans so chained calls (e.g. `PublisherFactoryImpl.java:53` vs line 50) align with `javac` diagnostics.
- **[Linker] Constructor overload applicability** (`#3`): Check whether a surviving constructor overload accepts the call instead of treating every removed constructor signature as breaking.
- **[Linker] Override & abstract-method package-erasure linking** (`#4`): Link `@Override` declarations and subclass `extends` clauses when a supertype method's parameter package changes (e.g. `javax.servlet` -> `jakarta.servlet` at `JadlerHandler.java:25,39`).
- **[Resolver] JavaParser FQN & generic-chain fallbacks** (`#5`): Add narrow fallback handling for unresolved fully qualified names (Group B), generic type-equivalence failures (Group C), and long fluent chains (Group D).
- **[Eval] Independent human-reviewed verdict sample** (`#6`): Re-adjudicate the v1 (28 uses) and v2 (63 uses) manual precision samples with blinded human reviewers rather than AI-only adjudication.

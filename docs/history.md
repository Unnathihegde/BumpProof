# Evaluation History

Summary of frozen held-out runs (v1, v2), the pre-registered v3 plan, and development runs (`v3/transitive-diff` and `0e8625` diagnosis). All numbers are copied from the pre-cleanup evaluation reports.

## 1. Held-out v1 (frozen `5609f82`, 4 evaluable cases)

Compiler-error coverage (`covered / uniqueErrors`):

| Case | Project | API changes | Unique errors | Covered | Missed | Coverage | Analyzer run |
|---|---|---:|---:|---:|---:|---:|---:|
| `115827c6…` | dropwizard-pac4j | 162 | 6 | 3 | 3 | 50.0% | 87 s |
| `c7c9590a…` | scoverage-maven-plugin | 57 | 3 | 0 | 3 | 0.0% | 59 s |
| `8e1f0f08…` | jooq-meta-postgres-flyway | 193 | 30 | 0 | 30 | 0.0% | 33 s |
| `5b90c67e…` | LPVS | 282 | 4 | 0 | 4 | 0.0% | 93 s |
| **Pooled (micro)** | | **694** | **43** | **3** | **40** | **6.98%** | |

Unresolved rate (`unresolvedSymbolsTotal / (usesTotal + unresolvedSymbolsTotal)`):

| Case | Uses | Affected | Unaffected | Unresolved | Rate |
|---|---:|---:|---:|---:|---:|
| `115827c6…` | 5 | 4 | 1 | 10 | 66.67% |
| `c7c9590a…` | 4 | 1 | 3 | 5 | 55.56% |
| `8e1f0f08…` | 10 | 0 | 10 | 1 | 9.09% |
| `5b90c67e…` | 9 | 0 | 9 | 953 | 99.06% |
| **Pooled** | **28** | **5** | **23** | **969** | **97.19%** |

Manual verdict sample (28/28 uses, seed `20261214`, AI-adjudicated):

| Status | Correct / n | Rate | Wilson 95% CI |
|---|---:|---:|---|
| affected | 5/5 | 100% | [56.6%, 100%] |
| unaffected | 22/23 | 95.7% | [79.0%, 99.2%] |
| pooled | 27/28 | 96.4% | [82.3%, 99.4%] |

**What was learned (v1):** 34/40 misses were Java 17 class-file major 61 jars compiled under Java 11 (`8e1f`, `5b90`); 3/40 were out-of-scope transitive dependencies (`c7c9`); `115827` `U004` (`FilterRegistration.Dynamic`) was a nested-class `Outer.Inner` vs `Outer$Inner` linking miss; `5b90` Lombok `@Slf4j`/getters caused 953 unresolved entries.

## 2. Held-out v2 (frozen `v2-merged`, 5 primary cases, 2026-12-15)

After adding class-file version checking and nested-class linking:

| # | Case | Covered / unique | Rate | Misses | Uses | Unresolved | Unresolved rate | In library scope |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| 1 | IDS-Messaging-Services | 5 / 25 | 20.0% | 20 | 23 | 610 | 0.9637 | 12 |
| 2 | camunda-platform-7-mockito | 7 / 8 | 87.5% | 1 | 24 | 73 | 0.7526 | 0 |
| 3 | fluxtion | 2 / 2 | 100.0% | 0 | 45 | 1576 | 0.9722 | 28 |
| 4 | pitest-mutation-testing-elements-plugin | 1 / 1 | 100.0% | 0 | 157 | 4 | 0.0248 | 2 |
| 5 | java-pubsub-group-kafka-connector | 6 / 7 | 85.7% | 1 | 226 | 111 | 0.3294 | 23 |
| **Pooled** | **micro-average** | **21 / 43** | **48.8%** | **22** | **475** | **2374** | **0.8333** | **65** |

Manual verdict sample (63 uses, seed `20261214`, AI-adjudicated): affected `33/33` (95% CI `[0.8957, 1.0000]`), unaffected `30/30` (95% CI `[0.8865, 1.0000]`), pooled `63/63` (95% CI `[0.9425, 1.0000]`).

**What was learned (v2):** 20/22 misses were in Case 1 from an out-of-scope transitive dependency (`spring-context` 6.0.4 alongside `spring-webmvc`); 1 miss was overload ambiguity (`CallActivityMockForSpringContext.java:41`); 1 miss was multi-line chain line attribution (`PublisherFactoryImpl.java:53` vs use at line 50). Unresolved `inLibraryScope` was 65/2374 (2.74% of unresolved, 2.28% of candidate sites).

## 3. Development runs: `v3/transitive-diff` & `0e8625` diagnosis

Held-out v3 was pre-registered (`heldout-v3-plan`) but not run; the 9 v1/v2 cases plus `ea03` and `0e8625` were re-run as development cases on `v3/transitive-diff` (with transitive multi-artifact diffing and `class_moved` handling):

| Case | Project | Before | After | Changed artifacts (old -> new) |
|---|---|---|---|---|
| `f5a34301` | IDS-Messaging-Services | 23/23/0/610, 5/25 | **159/139/20/610, 25/25** | 7: `spring-webmvc` 5.3.24->6.0.4; `spring-aop`, `spring-context`, `spring-expression` 5.3.24->6.0.4; `jackson-*` 2.11.2->2.14.1 |
| `17778ff2` | camunda-platform-7-mockito | 24/24/0/73, 7/8 | 24/24/0/73, 7/8 | 5: `spring-context` 5.3.23->6.0.7; `spring-aop`, `spring-core`, `spring-expression`, `spring-jcl` 5.3.23->6.0.7 |
| `b1a94140` | fluxtion | 45/2/43/1576, 2/2 | 45/2/43/1576, 2/2 | none (no resolved version changed) |
| `5fcd0c3a` | pitest-mutation-testing-elements-plugin | 157/2/155/4, 1/1 | 163/27/136/4, 1/1 | 2: `pitest-entry` 1.9.11->1.10.0; `pitest` 1.9.11->1.10.0 |
| `d54b56b9` | java-pubsub-group-kafka-connector | 226/9/217/111, 6/7 | 226/9/217/111, 6/7 | none |
| `115827c6` | dropwizard-pac4j | 5/5/0/10, 3/6 | 5/5/0/10, 3/6 | none |
| `c7c9590a` | scoverage-maven-plugin | 4/1/3/5, 0/3 | **10/5/5/5, 3/3** | 9: `doxia-*` 1.0->1.11.1; `commons-collections` 3.2->3.2.2; `commons-lang` 2.1->2.4; `velocity` 1.5->1.7; `plexus-*` |
| `8e1f0f08` | jooq-meta-postgres-flyway | 10/10/0/1, 9/30 | **29/28/1/1, 26/30** | 3: `jooq-meta` 3.16.6->3.17.0; `jooq` 3.16.6->3.17.0; `r2dbc-spi` 0.9.0.RELEASE->0.9.1.RELEASE |
| `5b90c67e` | LPVS | 9/9/0/953, 4/4 | 9/9/0/953, 4/4 | none |
| `ea03f648` (extra) | JRedisGraph | 304/96/208/4, 79/79 | 304/96/208/4, 79/79 | 2: `jedis` 3.9.0->4.3.2; `slf4j-api` 1.7.30->1.7.36 |
| `0e8625f4` (extra) | jadler | 21/7/14/19, 6/8 | 23/7/16/19, 6/8 | 4: `jetty-server` 8.1.11.v20130520->11.0.10; `jetty-http`, `jetty-io`, `jetty-util` same versions |

*(Columns: `uses/affected/unaffected/unresolved, covered/unique`.)*

Pooled across the 9 development cases: `37/86` -> `77/86` covered compiler errors (5 multi-artifact cases: `22/67` -> `62/67`; 4 single-artifact cases: `15/19` -> `15/19`). In `5fcd0c3a`, 5 classes moved from `pitest` to `pitest-entry` (`class_moved`), eliminating 24 false-positive `ClassInfo` uses while keeping `U156` (`extends ClassInfo`) affected via `class_now_final`.

In the `0e8625` diagnosis (`21` uses: `7` affected, `14` unaffected; `95` unresolved), Group A (`76` `com.sun.net.httpserver` entries) was fixed via `JdkHttpServerTypeSolver`; Groups B (`3` FQN), C (`8` generic equivalence), D (`8` fluent chains), and the two coverage misses (`JadlerHandler.java:25,39` `@Override`/abstract `handle` parameter-package change) remain documented limitations.

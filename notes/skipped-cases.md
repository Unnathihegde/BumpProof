# Skipped cases

Cases removed from the study set, with the evidence for dropping them.
Every case here was **removed for an environment reason, not because of the upgrade.**

| case | project | library | verdict | reason | evidence |
|---|---|---|---|---|---|
| `b5b64613a1a650a5784ff39386b4e00e05e5c21c` | artifactory-plugin | `org.jenkins-ci.plugins:p4` 1.3.8 → 1.11.5 | **UNUSABLE OFFLINE** | `-pre` never reaches `BUILD SUCCESS` under `--network none`. 35 of 37 `JFrogPipelinesHttpClientTest` tests call the real host `httpbin.org`; with no network, DNS fails (`UnknownHostException: httpbin.org`) and Maven stops at the test phase with `BUILD FAILURE`. The container still exits 0 because the image runs `mvn … \| tee`, so the exit code is misleading. Nothing here is evidence about the `p4` upgrade. | `reports/b5b64613a1a650a5784ff39386b4e00e05e5c21c.json` · `logs/b5b64613a1a650a5784ff39386b4e00e05e5c21c-pre.log` · fixture `tests/fixtures/b5b64613-pre-tests-need-network.log` |
| `f714a41f0ffe9720939d4980da5119d1f45bd770` | XChange | `com.pubnub:pubnub-gson` 4.31.3 → 6.3.2 | **UNUSABLE OFFLINE** | `-pre` never reaches `BUILD SUCCESS` under `--network none`. The `xchange-okex` module's `OkexPublicDataTest` calls the real host `www.okx.com`: 6 of 7 tests error with `java.net.UnknownHostException: www.okx.com` (at `setUp:35`), Maven stops at the test phase with `BUILD FAILURE` after 196.7 s, and the container still exits 0 because the image runs `mvn … \| tee`. Nothing here is evidence about the `pubnub-gson` upgrade. | `reports/f714a41f0ffe9720939d4980da5119d1f45bd770.json` · `logs/f714a41f0ffe9720939d4980da5119d1f45bd770-pre.log` |

## Replaced by

`0e8625f492854a78c0e1ceff67b2abd7e081d42b` — jadler / `org.eclipse.jetty:jetty-server` 8.1.11.v20130520 → 11.0.10 (different library, major bump).

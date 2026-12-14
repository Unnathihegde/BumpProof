BumpProof

Evidence before you merge a Java dependency upgrade.

A green build only shows that the tested code still passes. BumpProof aims to find where a project uses an upgraded library, run that code against the old and new versions, and report what differs.

Status: early development. Reproducing breaking upgrades works. Static analysis is being evaluated. No AI agents, runtime probes or GitHub integration exist yet.

Progress
Stage	Status
1. Reproduce real breaking upgrades	Done
2. Static analyzer (jar diff and library usage)	In progress
3. Investigator agent that writes and runs probes	Not started
4. Repair agent	Not started
5. Evaluation against baselines	Not started
6–8. GitHub App, agent workflow, sandbox hardening and approvals	Not started
9–12. Dashboard, failure testing, final evaluation, deployment	Not started
What works today
Case runner (scripts/run_case.py)

Runs one case from the BUMP benchmark before and after its dependency update, with no network.

Reads the Maven log for the verdict, because the image's command pipes into tee and exits 0 even when the build fails.
Never blames the upgrade if the "before" build already fails.
Separates compile errors from other failures and timeouts.
Counts unique errors, since Maven prints them twice.
Analyzer (scripts/analyze.py)

Diffs the old and new library jars with japicmp, resolves the project's use of the library with JavaParser, and writes a JSON report that is validated against a schema.

Results so far
Reproduced compile breaks
Case	Library update	Unique errors
ea03f6488449	jedis 3.9.0 → 4.3.2	79
38c9915f0cfd	cactoos 0.35 → 0.55.0	20
0e8625f49285	jetty-server 8.1.11 → 11.0.10	8
4aab28696392	asto-core v1.13.0 → v1.15.3	2
2dfaa41bfb97	mockito-core 1.10.19 → 5.1.1	1

Seven cases were tried. Two (b5b64613a1a6, f714a41f0ffe) could not run offline because the project's own tests call real websites. They are listed in notes/skipped-cases.md.

Analyzer coverage of compiler errors
Case	Errors covered	How to read it
0e8625f49285	6 of 8	First run on a case the rules had not seen
ea03f6488449	79 of 79	Rules were tuned on this case, so it is not independent

These measure coverage of errors, not precision.

Known limitations
A new abstract method on a surviving parent class can be missed.
Some @Override methods are not detected as library uses.
A confirmed false positive: new JedisPool() was linked to a removed parent constructor, although it still exists.
One case left 95 symbols unresolved. They are reported, not dropped.
Java and Maven only.
An example the compiler does not catch

In jedis 3.9.0, a project could start a transaction by hand:

java
client.multi();
client.getOne();   // read the +OK reply
new Transaction(client);

In jedis 4.3.2 the Transaction constructor sends MULTI itself and leaves the reply for exec() to read. A leftover getOne() would still compile but is expected to consume that reply. This comes from reading the bytecode and has not yet been confirmed by running it.

Getting started

Requirements: Python 3, Docker with Linux containers, JDK 21 (JAVA_HOME), and several GB of free disk space for benchmark images.

bash
pip install jsonschema

# list benchmark cases
python scripts/run_case.py list --dedupe

# reproduce one case
python scripts/run_case.py run ea03f6488449

# analyze it
python scripts/analyze.py ea03f6488449 --rebuild

# tests
python -m unittest discover -s tests -v

Safety: builds run with --network none in ordinary Docker containers. This is not a hardened sandbox, so only run code you trust.

Planned design

Two agents that do not see each other's work: an Investigator that writes probes and never sees a patch, and a Repairer that fixes broken builds and never sees the probes. Verdicts will come from executed code, and the tool will never label an upgrade "safe".

Credits

Benchmark case data in data/benchmark comes from BUMP under the MIT license (data/LICENSE-BUMP). Developed with AI coding assistance

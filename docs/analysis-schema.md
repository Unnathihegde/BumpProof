# Static analysis report schema (v1.0.0)

Machine-readable schema: [`analyzer/schema/analysis.schema.json`](../analyzer/schema/analysis.schema.json).
`scripts/analyze.py` validates every report against it before writing a success
exit code, so a shape change cannot pass silently.

The report answers one question: **which places in the `-pre` source use the old
library, and which API change in the new jar can break each of them?**

## Top level

| field | meaning |
|---|---|
| `schemaVersion` | `"1.0.0"` |
| `generatedAt` | UTC instant of generation |
| `case` | case identity: `sha`, `project`, `library`, `oldVersion`, `newVersion`, `javaVersion`, `expectedCategory` |
| `inputs` | provenance: images, source, jars, tools, classpath |
| `apiChanges` | normalized jar diff (japicmp) |
| `uses` | every resolved use of the old library in main + test source |
| `unresolved` | every node the symbol solver could not resolve |
| `compilerCrosscheck` | the real `-breaking` compiler errors matched against `uses` |
| `summary` | counts by status, kind and file |
| `warnings` | non-fatal problems (missing classpath entry, parse failure, …) |

## `inputs`

- `images.pre` / `images.breaking`: `ref`, `digest` (RepoDigest), `id`, and the
  extraction container name.
- `source`: extracted `-pre` project root, main/test source dirs, file counts,
  `pruned` (generated paths removed after `docker cp`), the two `pom.xml`
  hashes, and `pomChanged`. `mainDirs`/`testDirs` list every module's
  `src/{main,test}/java`; the singular `mainDir`/`testDir` repeat the first one
  (they are the whole list for a single-module project).
- `jars.old` / `jars.new`: host path, SHA-256, byte size, class-file major
  version (52 = Java 8, 55 = Java 11). In a multi-artifact report these remain
  the **primary** artifact's jars.
- `artifacts`: optional. Present only for a multi-artifact bump, where the same
  dependency update also changed transitive artifacts. Each entry has an
  `artifact` id, the Maven `coordinate` (`group:artifact`), and the artifact's
  own `old`/`new` jar info in the same shape as `jars.*`. The first entry is
  the primary artifact; additional entries are ordered deterministically.
  Single-artifact reports omit the field entirely, so their shape is unchanged.
- `tools`: analyzer version, host JVM, japicmp and JavaParser versions,
  `japicmpMode` (`library` when the in-process API was used).
- `classpath.method`: the command that produced the real classpath
  (`mvn -o -B -X test-compile`, or the `dependency:build-classpath` fallback),
  its exit code, its log, and every jar path both as seen in the container and
  as mapped onto the host m2 copy. `libraryJar` is the classpath's copy of the
  updated dependency. `missing` lists entries that could not be mapped; they
  are also repeated in `warnings`.
- `typeSolverJars`: the exact jars given to the symbol solver, with hashes.

## `apiChanges`

One object per normalized change. In a multi-artifact report each change also
carries an optional `artifact` naming the changed artifact whose old/new jars
produced it; the field is omitted for single-artifact reports. Changes from
all artifacts receive globally unique `C###` ids in artifact order (primary
first), and synthetic `class_file_version_too_new` changes are appended after
the jar-diff ids as before. `oldName`/`newName` depend on `kind`:

| `kind` | `oldName` | `newName` |
|---|---|---|
| `class_removed`, `class_added` | fully-qualified class name | `null` |
| `class_moved` | fully-qualified class name | artifact id that now contains the class |
| `class_now_final` | fully-qualified class name | `null` |
| `interface_removed`, `interface_added` | fully-qualified interface name | `null` |
| `superclass_changed` | old superclass | new superclass |
| `method_removed`, `method_added` | `Owner#name(paramTypes)` | `null` |
| `return_type_changed` | `Owner#name(paramTypes)` | new return type |
| `parameter_type_changed` | `Owner#name(paramTypes)` | `null` |
| `field_removed`, `field_added` | `Owner#field` | `null` |
| `class_file_version_too_new` | fully-qualified class name | class-file major as a string |
| lowercase japicmp names (`method_now_final`, …) | member signature | `null` |

Parameter types are erased to simple names (`java.lang.String` → `String`,
`java.util.Map<String,List<Integer>>` → `Map`) so that bytecode signatures and
JavaParser signatures can be compared. This is a documented limitation: two
overloads that differ only by parameter package would collide.

Renames are **not invented**. `Client` disappearing and `Connection` appearing
are two records; deducing a rename from evidence is a later, separate step.

`class_moved` is different: it is emitted only when the *same fully-qualified
class name* is present in another changed artifact's new jar in the same bump.
The class did not disappear, it changed owning artifact, so the change is
source- and binary-compatible and the uses that were linked to the removal are
`unaffected` with reason `moved from <old artifact> to <new artifact>`.
Removals with no new owner stay `class_removed` and stay breaking. When several
new artifacts contain the class, the first artifact in report order wins. If the
class is also `final` in its new artifact and was not final before, a separate
`class_now_final` change (owned by the old artifact, binary and source
incompatible) is emitted so `extends` uses stay `affected`; the move itself
does not hide that break.

## `uses`

Scope: a symbol is a use only when its declaring type's package appears in the
old or new library jar. The package set is read from the jar entries (not from
the Maven group id), so project types, JDK types, and unrelated dependencies are
outside scope. The scan solver adds a package-narrow resolver for the JDK's
`com.sun.net.httpserver` package so those JDK types resolve without exposing
the analyzer's own classpath.

`kind` is one of `import`, `type_reference`, `extends`, `implements`,
`annotation`, `method_call`, `constructor_call`, `field_access`, `override`,
`inherited_implementation`.

- `symbol`: FQN for types; `Owner#name(paramTypes)` for members.
- `artifact`: optional, multi-artifact reports only. The changed artifact
  whose old jar owns the use's declaring class (for types, the symbol class;
  for members, the resolved declaring type with the symbol owner as fallback).
  A use whose declaring class is not owned by any changed artifact keeps no
  `artifact` and is not linked to a changed artifact in the multi-artifact
  path. If two changed artifacts contain the same class name, the first in
  deterministic artifact order wins and a warning names the duplicate. The
  field is omitted entirely in single-artifact reports.
- `declaringType`: where the resolved member is actually declared (for
  `jedis.getClient()` this is typically `BinaryJedis`, not `Jedis`).
- `receiverType`: static type of the call's scope when it could be resolved
  (`Jedis` for the example above). This is what inheritance checks use.
- `returnType`: old declared return type of the member.
- `classFileVersion`: class-file major version of the referenced library class
  in the **new jar** as a decimal string (for example `"61"`), or `"unknown"`
  when the entry exists but has no valid `CAFEBABE` header. It is `null` when
  the target Java version is unknown or the class is absent from the new jar.
  The check is per class, not just the jar-level `inputs.jars.*.classMajor`;
  multi-release `META-INF/versions/N` entries are selected for the target Java
  feature (so a Java 17 variant does not flag a Java 11 target whose base class
  is compatible).
- `status`:
  - `affected`: linked to at least one `apiChanges` id in `changes`. This means
    the referenced old type/signature was removed or changed under the rules
    below; it does **not** mean javac will certainly reject the line. A
    surviving overload or constructor can still accept the call, and a compiler
    error can occur on a line with no affected use (a coverage miss).
  - `unaffected`: explicitly listed, `changes` empty, `reason` says why;
  - `unresolved`: only used when a use itself could not be classified (the
    normal failure path is the `unresolved` array).
- `override`: a method annotated `@Override` whose matching declaration lives in
  the old jar. Overrides are uses because removing the overridden method (or its
  interface) turns the annotation into a compiler error.
- `inherited_implementation`: a concrete project class implements a method that
  one of its **project** interfaces declares directly, but does not implement it
  itself. The implementation is inherited from a library supertype
  (`declaringType` is that library type, `receiverType` is the project class).
  Removing the inherited method leaves the class without an implementation, so
  the class declaration stops compiling. The use is anchored at the class's
  `extends` clause (or the class name).
- `constructor_call`: `new C(...)`, plus an explicit or implicit `super(...)`
  call in a constructor. Constructors are not inherited. A `new C(...)` call is
  judged only against constructors declared on `C`; a `super(...)` call is
  judged only against constructors declared on the direct parent. An implicit
  `super()` records the constructor the compiler actually selects, so a
  variadic parent constructor appears as its array signature
  (`Parent(String...)` -> `Parent#<init>(String[])`). If there is no
  zero-argument constructor and more than one variadic constructor is
  applicable, the implicit `super()` is ambiguous and is recorded in
  `unresolved` instead of picking one.

### Linking rules

1. A type/import/`extends`/annotation use is affected if that type was removed.
   `implements X` is also affected if `X` was removed.
2. A member use whose declaring type was removed is affected by that removal.
   A member use whose **receiver type** was removed is also affected: the
   member may still exist, but the expression's declared type no longer does
   (`Client client = ...; client.sendCommand(...)`).
3. `inherited_implementation` uses are affected when the inherited method was
   removed from the new jar, because the class no longer satisfies the
   interface method that relied on it.
4. A member use matching a removed signature is affected **unless the member is
   still reachable in the new jar from the receiver's type hierarchy** (checked
   with JavaParser against the new jar). If it is reachable on another type with
   a different return type, the use is affected and the reason names both types.
5. If the member was declared on a supertype of the resolved owner, the old
   hierarchy is checked before applying the removal (search by
   `name(params)` plus `receiverType` subtype test). This fallback does **not**
   apply to constructors: they are not inherited. A `constructor_call` matches
   only a removed constructor on the class being constructed (the direct parent
   for a `super(...)` call). This is a signature-level test: it does not
   simulate overload resolution to see whether a different constructor could
   accept the same call.
6. A surviving method whose return type changed is marked affected, because any
   caller that consumes the result as the old type fails to compile.
7. Parameter-type changes are affected.
8. In a multi-artifact report, linking and the class-file check are
   artifact-scoped: a use tagged `artifact=A` can only match API changes tagged
   `artifact=A` and is only checked against A's new jar. A removal of the same
   class or member in artifact B therefore cannot mark A's use affected, and
   an untagged use is not checked against an unrelated changed artifact.
9. After API-link rules, a use whose referenced library class has a new-jar
   class-file major higher than the project's target Java major is affected.
   The target comes from `case.javaVersion` (benchmark metadata, e.g. `"11"`
   -> `55`; `"1.8"`/`"8"` -> `52`). Its `reason` and synthetic
   `class_file_version_too_new` change description are
   `class file version 61 > target 55`; the synthetic change is appended after
   existing jar-diff change ids. Compatible classes (same or lower major) keep
   their existing status, reason and changes. A present entry without a valid
   class-file header is recorded as `classFileVersion: "unknown"` with a
   warning and no crash; a missing target version skips the check with a
   warning.
10. Everything else is `unaffected` with a reason.

## `unresolved`

Every node that failed `resolve()` is recorded: `file`, `line`, `column`,
`kind`, `code`, exception `reason`, and `inLibraryScope` (the file imports the
library, or the line mentions it). Nothing is discarded; a report may legally
contain zero unresolved symbols.

## `compilerCrosscheck`

Built from the unique `[ERROR] path.java:[line,col] message` diagnostics in
`logs/<sha>-breaking.log` (duplicates from Maven's summary are collapsed).

Each entry has `covered=true` only if an **affected** use exists at the same
file and line, plus its `useIds`. This is a one-directional recall/coverage
check, not a claim that "affected" and "fails to compile" are the same thing:
an affected use may have no compiler error on its line (another overload still
accepts the call), and an error may have no affected use (a miss). Misses are
never hidden:

- `only unresolved node(s) at this line: …` — the scanner saw the line but could
  not resolve it;
- `uses exist at this line but none is marked affected: …` — a linking gap;
- `no library-resolved use was found at this line` — the parser missed the node.

`missed = uniqueErrors - covered`. This is a correctness check on the analyzer,
not a property of the case. `scripts/analyze.py` prints the same coverage, and
the evaluation-log table's "Compiler errors covered" column uses it; none of
these is a precision metric that requires every affected use to be a compiler
error.

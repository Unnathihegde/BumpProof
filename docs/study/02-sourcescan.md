# 2. SourceScan: finding uses, handling `super()`, and "unresolved"

## The short version

`SourceScan` parses every `.java` file from the `-pre` project's main and test source directories with JavaParser and its symbol solver. It looks for source nodes that refer to the updated library, turns the resolved ones into `Use` records, and records every node whose resolution failed in a separate `unresolved` list.

Main code: `analyzer/src/main/java/bumpproof/analyzer/SourceScan.java`.
Entry wiring: `AnalyzerMain.java:83-95` (builds the solver, collects `.java` files, calls `scan`).

## 1. How the scanner decides what is "in scope"

The manifest carries `libraryPackages`: the union of package names found in the old and new library JARs (`scripts/analyze.py:488-505`; loaded in `AnalyzerMain.java:74-77`).

`SourceScan.inLibrary(fqn)` returns true only for an exact package match or a name starting with that package plus a dot (`SourceScan.java:593-608`). So:

- types/members whose resolved declaring type is in the updated library are in scope;
- project types, JDK types, and unrelated dependencies are out of scope;
- the package match uses the JAR's packages, not the Maven group id.

The scan solver (`ScanSolver.java:18-39`) combines:

1. `ReflectionTypeSolver` for normal JDK types;
2. `JdkHttpServerTypeSolver` for the JDK's `com.sun.net.httpserver` package only (`JdkHttpServerTypeSolver.java:14-24`);
3. `JavaParserTypeSolver` for each main and test source directory;
4. `JarTypeSolver` for each classpath JAR.

The narrow `com.sun.net.httpserver` solver exists because the default reflection solver only accepts `java.` / `javax.`. It deliberately does not expose the analyzer's own classpath, so analyzer-library types stay unresolved. Regression tests cover both sides (`SourceScanTest.java:188-222`).

## 2. How uses are found

`scanFile` walks the parsed CompilationUnit and handles each kind of AST node (`SourceScan.java:76-191`). A resolved match becomes a `Use` via `addUse` (`SourceScan.java:472-489`).

| Source construct | Use `kind` | How it is resolved / checked |
|---|---|---|
| `import pkg.Type;` / static import | `import` | Name itself checked with `inLibrary`; no symbol resolution needed (`SourceScan.java:101-106`). |
| Type name (parameter, field, local, cast, `new`, etc.) outside imports | `extends`, `implements`, or `type_reference` | `ClassOrInterfaceType.resolve()`, then qualified name must be in library (`SourceScan.java:108-125, 446-458`). |
| Method call `x.m(...)` | `method_call` | `call.resolve()`, declaring type's FQN in library; records canonical signature, declaring type, receiver static type if resolvable, return type (`SourceScan.java:127-141`). |
| `new C(...)` (including anonymous subclass creation) | `constructor_call` | `creation.resolve()`, constructor owner in library; symbol `Owner#<init>(params)` (`SourceScan.java:143-156`). |
| Explicit/implicit `super(...)` | `constructor_call` | Handled separately against direct parent (`SourceScan.java:193-251`; see below). |
| Field access `x.f` | `field_access` | `access.resolve()`, must be a field; declaring type in library; symbol `Owner#field` (`SourceScan.java:160-176`). |
| Annotation `@A` | `annotation` | `a.resolve().getQualifiedName()` in library (`SourceScan.java:178-187`). |
| Method annotated `@Override` | `override` | Resolves own method, then scans inherited methods from `getAllMethods()` for the same name/params declared in the library (`SourceScan.java:311-344`). |
| Concrete class relying on an inherited library method to satisfy a project interface | `inherited_implementation` | Walks implemented project interfaces and superclass methods; if the class does not declare the method but a library supertype supplies it, records a use (`SourceScan.java:352-432`). |

Notes:

- `declaringType` is where the resolved member is actually declared; `receiverType` is the static type of the call scope when it could be resolved (`Use.java:12-22`; docs `analysis-schema.md:82-87`).
- `addUse` deduplicates by `file|line|column|kind|symbol` (`SourceScan.java:472-477`).
- After scanning, `AnalyzerMain` sorts uses and assigns IDs `U001`, `U002`, ...; unresolved entries are sorted and get `X001`, `X002`, ... (`AnalyzerMain.java:104-119`).
- Failures during the class-level inherited-implementation scan are added to `warnings`, not to `unresolved` (`SourceScan.java:397-399`). That is a visible caveat: not every scan failure becomes an unresolved entry.

## 3. `super()` handling in detail

This is the part that fixes the constructor false positive while still catching a removed parent constructor.

### Explicit `super(...)`

`addSuperConstructorUses` visits every `ExplicitConstructorInvocationStmt` (`SourceScan.java:197-217`):

- `this(...)` is skipped, because it calls another constructor in the same class, not a library parent constructor. The real library call is found when that other constructor's `super(...)` or implicit `super()` is processed.
- Otherwise `inv.resolve()` resolves the selected constructor; if its declaring type is in the library, the scanner adds a `constructor_call` use with symbol `Parent#<init>(params)`.

### Implicit `super()`

For every non-interface class declaration that has an `extends` parent (`SourceScan.java:219-250`):

1. Resolve the first extended type. If it cannot be resolved, record an `unresolved` `constructor_call` anchored at the parent type line instead of silently skipping the class (`SourceScan.java:225-238`).
2. If the parent is not in the library, skip it.
3. For every declared constructor:
   - if its first statement is an `ExplicitConstructorInvocationStmt` (either `this(...)` or `super(...)`), skip it because it already has an explicit invocation;
   - otherwise the class has an implicit `super()`, so call `addImplicitSuperUse` anchored at that constructor (`SourceScan.java:239-244, 305-308`).
4. If the class declares no constructor, the compiler inserts a default constructor whose first action is an implicit `super()`; add an implicit-super use anchored at the class declaration (`SourceScan.java:245-249`).

### Choosing which constructor implicit `super()` selects

`implicitSuperConstructor` (`SourceScan.java:277-303`):

- a zero-argument constructor wins if one exists;
- otherwise, collect constructors with exactly one variadic parameter;
  - exactly one applicable variadic constructor -> choose it;
  - more than one -> throw an `IllegalStateException` with an "ambiguous implicit super()" reason; the caller catches it and records an `unresolved` entry instead of guessing the first constructor;
  - none -> throw "no zero-argument or variadic constructor", also recorded as `unresolved`.

The selected constructor signature uses canonical types, so `Parent(String...)` becomes `Parent#<init>(String[])` (`SourceScan.java:270-271`; tests `SourceScanTest.java:129-186`).

Anchoring matters: an implicit `super()` is attached to the constructor (or class) declaration line, and the synthesized use has the direct parent as its `declaringType`, so the Linker later judges it against constructors declared on that parent.

## 4. What "unresolved" means

A source node is **unresolved** when the scanner saw a construct (type reference, method call, constructor call, field access, annotation, override, or super call) but JavaParser's symbol solver could not resolve it `resolve()` threw, or the scanner itself raised an error such as the ambiguous implicit-super case.

Unresolved entries are stored separately from uses in `SourceScan.Result.unresolved` (`SourceScan.java:45-49`). Each entry records (`Unresolved.java`):

- `file`, `line`, `column`, `kind`, `code`;
- `reason`: exception class name plus message, truncated to 300 characters (`SourceScan.java:491-508`);
- `inLibraryScope`: `true` if the file has an implementation of the library prefix in an import statement, **or** the source line contains a library prefix string (`SourceScan.java:507, 511-531`).

Key points for an interview:

1. **Unresolved is a blind spot, not a verdict of "safe".** If the solver could not tell what `foo()` refers to, the analyzer cannot know whether it hides a removed library member. That is why unresolved entries are never dropped and are reported alongside a rate (`unresolved / (uses + unresolved)` in `docs/heldout-evaluation.md:100-110`).
2. **Unresolved entries and uses are separate outcomes.** For a candidate node, resolution either yields a `Use` or an `Unresolved` record. A line can still contain both resolved uses and an unresolved node.
3. **`inLibraryScope` is only a heuristic.** It checks imports and line text with `String.contains`, not semantic resolution. So `inLibraryScope=false` is not proof the node is irrelevant; `true` is just a hint that it may matter.
4. **`Use.status == "unresolved"` is different from the `unresolved` array.** The schema reserves `unresolved` as a use status for a use that could not be classified (`docs/analysis-schema.md:95-96`), but I found no assignment of that status in the normal pipeline; resolution failures go to the separate `unresolved` array and `Linker` normally marks every `Use` affected or unaffected.
5. **Unresolved has several causes.** The `0e8625` diagnosis grouped them into: JDK `com.sun.net.httpserver` solver filtering (later fixed), JavaParser failures on fully-qualified names, generic type-equivalence failures, and long fluent/generic call chains (`docs/0e8625-unresolved-diagnosis.md`). After the Group A fix, 19 remained (`docs/evaluation-log.md:166-188`).
6. **Not all unresolved entries concern the target library.** Many can be project/Hamcrest/JDK nodes; the report keeps them all and uses `inLibraryScope`/manual grouping to explain them.

## 5. Verified vs assumed / uncertain

**Verified by reading code and docs (no execution):**

- Solver construction (`ScanSolver.java`, `AnalyzerMain.java:83-95`).
- Scope check `inLibrary` and package-prefix source (`scripts/analyze.py:488-505`).
- Every use kind and resolution condition in `SourceScan.java`.
- Explicit/implicit `super()` logic, variadic selection, ambiguity handling, and tests.
- Unresolved fields, dedup key, truncation, and `inLibraryScope` heuristic.

**Assumed / uncertain:**

- I did not run the analyzer, tests, JavaParser, or Docker.
- **Unsure about multi-supertype edge cases:** `inheritedImplementation` returns the first matching library method found while walking `decl.getExtendedTypes()` in order (`SourceScan.java:404-431`). I have not checked whether ambiguous multiple inheritance/default-method cases are possible in practice or covered by tests.
- `@Override` detection only considers methods carrying an annotation named `Override` or ending in `.Override` (`SourceScan.java:311-319`). A method that overrides a library method without the annotation is not emitted by this loop; whether another path catches it depends on the case. The `0e8625` diagnosis notes a related coverage gap for `@Override` resolution (`docs/0e8625-unresolved-diagnosis.md:112-124`).
- The claim that unresolved nodes are "never dropped" is true for the caught node-level resolution errors listed above, but failures in `addInheritedImplementations` become `warnings`, not `unresolved` (`SourceScan.java:397-399`). I did not inspect whether any frozen-run case hits that path.

## 6. Interview questions and short model answers

**Q1. What is the scope of SourceScan, and how is it limited to the updated library?**
A. It scans main and test `.java` files from `-pre` and keeps a resolved use only when the declaring type/package matches one of the packages found in the old or new library JARs, checked by `inLibrary` with an exact or dot-boundary prefix match.

**Q2. How does the scanner find uses beyond ordinary method calls?**
A. It also records imports, type references/extends/implements, annotations, field accesses, constructor calls, `@Override` methods whose super-declaration is in the library, and concrete project classes that rely on an inherited library method to satisfy a project interface.

**Q3. How are explicit and implicit `super()` calls handled?**
A. Explicit `super(...)` is resolved and emitted as a `constructor_call` on the direct parent; `this(...)` is skipped because it is not a parent call. For constructors with no explicit invocation at the start, or classes with no constructor, the scanner synthesizes an implicit `super()` against the direct parent, picking a zero-arg constructor first or a single applicable variadic one; multiple applicable variadic constructors are recorded as unresolved rather than guessed.

**Q4. What does "unresolved" mean, and why keep it?**
A. It means JavaParser's symbol solver could not determine what a source node refers to (or an implicit super was ambiguous/no applicable constructor). The analyzer cannot prove such a node is safe, so it records it with location, kind, reason, and an `inLibraryScope` hint instead of dropping it; the unresolved rate exposes this blind spot.

**Q5. Is `inLibraryScope` reliable enough to filter unresolved entries?**
A. No. It is a text heuristic: file imports a library prefix or the line contains the prefix string. It can miss a library use through indirect references and can flag unrelated text, so unresolved entries are retained and grouped by cause manually or reported in aggregate rather than silently discarded.

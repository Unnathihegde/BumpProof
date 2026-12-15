# 1. Linker: matching a source use to an API change

## The short version

The Linker is the bridge between two earlier results:

- `ApiChange` records: things that changed between the old library JAR and the new library JAR, produced by `JarDiff` (japicmp).
- `Use` records: places in the project's `-pre` source code that refer to the old library, produced by `SourceScan`.

The Linker does **not** compile the project and does **not** run `javac`. It applies a set of signature and hierarchy rules and gives each `Use` a status:

- `affected`: linked to at least one `ApiChange`;
- `unaffected`: explicitly resolved, but no change affects it.

The main code is `analyzer/src/main/java/bumpproof/analyzer/Linker.java`.

## 1. First it builds lookup tables

In the constructor, each `ApiChange` is put into a map by kind (`Linker.java:27-53`):

- removed classes -> `classRemoved`;
- removed interfaces / no-longer-implemented interfaces -> `interfaceRemoved`;
- removed methods and constructors -> `removedBySignature`, plus `removedByMember` keyed by `name(params)` without the owner;
- return-type changes -> `returnChanged`;
- parameter-type changes -> `parameterChanged`;
- removed fields -> `fieldRemoved`.

Before storing or looking anything up, signatures go through `Canon` (`Canon.java:15-62`):

- generics are erased;
- varargs `T...` becomes `T[]`;
- whitespace is removed;
- packages are stripped from parameter types, keeping simple names;
- `$` becomes `.`.

That makes a bytecode-side signature and a JavaParser-side signature comparable. It also means matching is **signature-level**, not full Java overload resolution. Two parameter types that differ only by package would collapse to the same simple name (`docs/analysis-schema.md:61-64`).

## 2. Dispatch by use kind

`Linker.link` switches on `Use.kind` (`Linker.java:56-79`):

- `import`, `type_reference`, `extends`, `implements`, `annotation` -> `linkType`;
- `method_call`, `constructor_call`, `override`, `inherited_implementation` -> `linkMember`;
- `field_access` -> `linkField`;
- anything unrecognized -> `unaffected`.

### Type uses

`linkType` (`Linker.java:81-98`) checks:

- was the class removed? -> affected;
- if the use is `implements X`, was that interface removed from the type's implemented interfaces? -> affected;
- otherwise unaffected (type still exists).

### Field uses

`linkField` (`Linker.java:226-242`) checks:

- was the receiver's declared type removed? -> affected (the expression cannot be compiled if the variable's type no longer exists);
- was the exact field symbol removed? -> affected;
- otherwise unaffected.

### Member uses (methods, constructors, overrides)

`linkMember` (`Linker.java:100-182`) is the interesting part.

1. **Declaring type or receiver type removed** (`Linker.java:109-121`).
   - If the type that declares the member is gone, the use is affected.
   - If the static type of the receiver expression is gone, the use is also affected, even if the member still exists on a surviving supertype. Example from the docs: `Client client = ...; client.sendCommand(...)` still mentions `Client`.

2. **Special kinds first**:
   - `inherited_implementation` goes to `linkInheritedImplementation` (`Linker.java:122-125, 189-207`). This is the case where a concrete project class satisfies a project interface method by inheriting the implementation from a library superclass. If that inherited library method disappeared, the project class no longer satisfies the interface.
   - `override` checks whether the overridden interface was removed (`Linker.java:126-132`).

3. **Exact removed signature** (`Linker.java:134-168`).
   - It canonicalizes the use signature and looks it up directly.
   - If not found and the member is **not** a constructor, it tries `inheritedRemoval` (`Linker.java:137-139, 209-224`): it searches removals with the same `name(params)` and checks with `oldApi.isSubtypeOf(...)` whether the removal's old owner was a supertype of the receiver or declaring type. This handles a method that was declared on a supertype and removed there, while the use resolved through a subtype.

4. **Still reachable in the new JAR?** (`Linker.java:140-167`).
   - For a non-constructor removal, the Linker asks `newApi.find(probeType, name, params)` whether the method is still reachable from the receiver type (or, as a fallback, the declaring type).
   - Not found -> affected ("not reachable ... in the new jar hierarchy").
   - Found with a different return type than the old use's return type -> affected, because callers using the result as the old type break.
   - Found with the same return type -> unaffected ("still reachable").

5. **Surviving method with changed shape** (`Linker.java:170-180`).
   - Return-type change -> affected.
   - Parameter-type change -> affected.

6. **Otherwise** -> unaffected (`Linker.java:181`).

`affected` sets `status = "affected"`, appends the change id, and writes a reason; `unaffected` sets the status and reason only (`Linker.java:244-253`).

## 3. Why constructors are special

In Java, **constructors are not inherited**. A subclass can have its own constructor even if the superclass constructor was removed; `new Child()` is asking for a constructor declared on `Child`, and `super(...)` is asking for one declared on the direct parent.

The Linker therefore treats `<init>` differently (`Linker.java:135-145`):

- It does **not** run the `inheritedRemoval` fallback for constructors.
- It does **not** fall back to `newApi.find` on a supertype hierarchy for a removed constructor.
- If the exact constructor signature was removed on the class being constructed, the use is affected immediately.

This came from a real false positive in the tuned `ea03` case: `new JedisPool()` was marked affected because the Linker matched it through the old subtype relation to a removed `Pool#<init>()`, even though `JedisPool()` still existed (`docs/evaluation-log.md:62-77`; regression test `LinkerTest.constructorCallIsNotJudgedAgainstSuperclassConstructor`, `LinkerTest.java:157-167`).

To keep removed parent constructors visible, `SourceScan` emits explicit and implicit `super(...)` calls as `constructor_call` uses against the **direct parent** (`SourceScan.java:193-251`). So:

- `new C(...)` -> constructor on `C` only;
- `super(...)` or implicit `super()` -> constructor on the direct parent only;
- a removed grandparent constructor is not attributed to the child.

See note 2 for how implicit `super()` chooses a zero-argument or variadic constructor and how ambiguity is recorded as unresolved.

## 4. Important limitation to say out loud

"Affected" means: under these rules, the old exact signature or type is removed, changed, or no longer reachable. It does **not** mean "javac will certainly reject this exact line."

The Linker does not simulate overload resolution. If `foo(int)` disappeared but `foo(long)` still exists, `foo(1)` may still compile, yet the analyzer can call the old-signature use affected (`docs/analysis-schema.md:88-93, 124-128`). The evaluation log records this as a known caveat: of 14 `ea03` affected uses with no compiler error, 11 had a surviving member or constructor and looked like false positives, while 3 were genuinely broken (`docs/evaluation-log.md:202-206`). That is why precision is measured separately from compiler-error coverage (see note 3).

## 5. Verified vs assumed / uncertain

**Verified by reading the code and docs (not by running the analyzer):**

- Map construction and dispatch in `Linker.java:24-79`.
- Exact-signature, inherited-removal, new-hierarchy reachability, return/parameter handling in `Linker.java:100-182`.
- Constructor-specific rule and its regression test.
- Signature canonicalization in `Canon.java`.
- The `ea03` constructor false-positive history in `docs/evaluation-log.md`.

**Assumed / uncertain:**

- I did not run the analyzer, tests, or Docker. I did not inspect the in-progress frozen-run result files.
- **Unsure about deleted-interface classification:** `Linker.linkType` checks `classRemoved` for every type use and `interfaceRemoved` for `implements`. In `JarDiff`, `interface_removed` appears to be emitted when a class's implemented-interface entry is removed (`JarDiff.java:94-103`), while a removed top-level interface class itself may come through as `class_removed` (japicmp `JApiClass` with `REMOVED`, `JarDiff.java:69-80`). The docs' wording ("implements X is also affected if X was removed") can be read either way. I have not tested which japicmp category a deleted interface gets.
- The `if (u.status != null) return;` guard in `Linker` (`Linker.java:82, 101, 227`) assumes callers normally pass fresh, unclassified uses. I did not find where a non-null status would be pre-set in the normal pipeline.
- `newApi.find` treats "found in new hierarchy with same return type" as unaffected. I did not verify edge cases involving static methods, visibility changes, or generic substitutions; the code only checks name, canonical parameter types, and return type.

## 6. Interview questions and short model answers

**Q1. In one sentence, what does the Linker do?**
A. It joins each resolved source `Use` from the `-pre` code to an `ApiChange` from the old/new JAR diff, and marks the use `affected` or `unaffected` with a reason.

**Q2. How does a method call get matched to a removal when the removal was on a superclass?**
A. First it checks the exact canonical signature. If that misses and the use is not a constructor, `inheritedRemoval` searches removals with the same `name(params)` and checks the old hierarchy with `isSubtypeOf` to see whether the removal's owner was a supertype of the receiver/declaring type. Then it checks whether the method is still reachable in the new hierarchy.

**Q3. Why can't you treat a removed superclass constructor as breaking `new Subclass()`?**
A. Constructors are not inherited. `new Subclass()` only matches constructors declared on `Subclass`; the parent constructor is used by `Subclass`'s `super(...)` call, not by `new Subclass()` itself. Matching through the old subtype relation caused the `new JedisPool()` false positive, so the Linker skips the inherited-removal fallback for `<init>`.

**Q4. What does `Canon` do, and what risk does it introduce?**
A. It erases generics, turns varargs into arrays, strips packages from parameter types, and normalizes whitespace and `$` so bytecode and source signatures can be compared. The risk is collisions: two overloads whose parameter types differ only by package or generic arguments can look identical.

**Q5. Why is an "affected" use not necessarily a compiler error?**
A. The Linker does signature-level matching and hierarchy reachability, not full overload resolution. A different surviving overload may still accept the call, so the analyzer can produce a false positive; conversely a real compiler error can be missed. Hence "affected" is a linked API-change verdict, and precision needs separate manual verification.

# Class-file generation quality inventory

| Field | Value |
| ----- | ----- |
| Status | Audit / inventory |
| Scope | JVM bytecode, generated class count and size, allocation, dispatch, and initialization emitted by the Zeron compiler |
| Date | 2026-11-19 |
| Baseline | One source file compiled twice: with the bundled **source** standard library and with a prebuilt **compiled** one. First measured 2026-11-04; re-measured 2026-11-19 at commit `6287adc1`. |

This document inventories concrete places where the compiler currently produces larger, slower,
or more allocation-heavy `.class` files than necessary. It is an audit, not an accepted design.
Items marked **needs ZEP** change a public representation or the standard-library protocol and
should go through `documents/zeps/ZEP-0000.md` before implementation.

Line references are to the current `src/main/java/com/maruseron/zeron/compile` sources. The
measured numbers come from the sample and commands in the appendix; they are representative
orders of magnitude, not a benchmark suite.

## Baseline measurements

The sample imports only `zeron.collections.ArrayList`, `zeron.lang.Eq`, and `zeron.lang.Hashable`.
It declares one newtype, one product, one data class, one top-level value, and a `compute` function
that uses an array literal, a `for` statement, an eager `for … collect`, a lazy `for … yield`, and
several lambda callbacks.

| Measurement | Result |
| --- | --- |
| User source classes | 4 (`main`, `UserId`, `Position`, `Point`) |
| Total emitted class files | **320** |
| Total emitted bytes | **381,625** (~373 KiB) |
| User classes | 17,163 B (4.5%) |
| Standard-library classes | **273 classes, ~322 KB** (84%) |
| Runtime/support and function-shape classes | 43 classes, ~42.6 KB (11%) |
| `main.class` | 15,477 B, 60 methods |
| `main.class` lambdas / adapters / function refs | 35 / 11 / 3 |
| Emitted function-shape interfaces | 24 |
| `HttpSupport` classes (pre-change baseline) | 7 classes, 22,364 B |
| `Unit.class` | 305 B singleton class |

Two observations dominate the baseline:

1. **Source-standard-library mode compiles the whole standard library into every program.**
   `StandardLibrary.withBundledUnits` adds every bundled unit to the compilation
   (`CompilationService.java:105`), and the emitter writes a class for every unit that has storage.
   A program that imports three declarations still gets `zeron.net`, `zeron.serialization`,
   `zeron.compiler`, `zeron.time`, and so on.
2. **Runtime support classes used to be emitted unconditionally**, including the entire HTTP
   stack. Emission is now demand-driven (`RuntimeSupportEmitter.emitReferencedRuntimeSupport`), so
   the baseline below records the pre-change behavior; see F for the implemented gating.

### 2026-11-19 reassessment

The sample was recompiled at commit `6287adc1`. The only source change was replacing the removed
`id.value` with a newtype-owned `toInt()` extension; the rest of the sample is unchanged. Absolute
source-mode counts grew because the bundled standard library has continued to gain modules, not
because per-program generation regressed. Compiled mode shrank further after demand-driven support
emission.

| Measurement | 2026-11-04 source | 2026-11-19 source | 2026-11-04 compiled | 2026-11-19 compiled |
| --- | --- | --- | --- | --- |
| Total emitted class files | 320 | **406** | 29 | **12** |
| Total emitted bytes in `dist/` | 381,625 | **1,014,349** | 55,138 | **15,274** |
| `main.class` | 15,477 B | **22,091 B** | 7,019 B | **6,997 B** |
| Prebuilt stdlib artifact | — | — | 260,859 B JAR / 314 classes | **459,766 B JAR / 400 classes** |

`UserId` no longer emits a wrapper class; the only remaining holder is the namespace class
`$zeron$Namespace$UserId`. The reassessment confirmed most structural findings and corrected several
stale details:

- **Confirmed:** `Unit` singleton returns (A), `Object[]` arrays (C), `Stream`/`Step` lowering (D),
  Object-shaped function interfaces and adapters (E), top-level initialization checks (G), derived
  `$zeron$eq`/`$zeron$hash` `MethodHandle.invoke` (H), dead evidence stubs (J.7), and
  `HashMap<Int, String>` key boxing (L).
- **Corrected:** `Comparable.compareTo` returns `zeron.lang.Ordering`, not `int` (H and L);
  `EqSupport` and `HashSupport` now expose direct primitive/String/Unit paths and keep
  `MethodHandle.invoke` only for nullable generic evidence (H); `Integral<T>`'s 16 evidence
  parameters come from its flattened inherited and own methods, and `Hashable` — not `Comparable` —
  requires `Eq` (L); newtypes are already erased (B), so the backlog no longer lists them.
- **Moved:** line references below are current at `6287adc1`; the earlier audit's line numbers are
  retained only where the surrounding description is still accurate.

### Compiled-standard-library baseline

The same sample compiled against a prebuilt standard-library JAR (`zeron --build-stdlib … --jar-output
…`; project `stdlib = "compiled"` plus a `zeron-libraries` entry) changes the picture:

| Measurement | Source stdlib | Compiled stdlib | Change |
| --- | --- | --- | --- |
| Total emitted class files | 320 | **29** | −91% |
| Total emitted bytes in `dist/` | 381,625 | **55,138** | −86% |
| Standard-library classes in `dist/` | 273 / ~322 KB | **0** | −100% |
| `main.class` | 15,477 B, 60 methods | **7,019 B, 22 methods** | −55% |
| `main.class` lambdas / adapters | 35 / 11 | **8 / 3** | −77% / −73% |
| Emitted function-shape interfaces | 24 | **5** | −79% |
| Runtime/support classes in `dist/` | 43 / ~42.6 KB | **24 / 46,128 B** | roughly unchanged |
| Prebuilt stdlib artifact | — | 260,859 B JAR / 314 classes | — |

Two cautions about interpreting this:

- **The win is sharing, not per-program compression.** `dist/` shrinks to 55 KB, but a
  self-contained deployment still needs the 261 KB standard-library JAR, so one application ships
  roughly 316 KB versus 381 KB (−17%). The large per-program win only appears when many programs
  share one installed standard-library artifact, which is exactly the “precompiled binaries at the
  Zeron path” model.
- **The remaining `dist/` was mostly runtime support, not user code.** In the measured baseline,
  46,128 B of the 55,138 B was unconditional support (`HttpSupport` alone is 7 classes / 22,364 B).
  Support emission is now demand-driven (F), so a minimal program keeps only the handful of support
  classes it actually references; the baseline table has not been re-measured.

### Shipping status and the implemented default

The release pipeline already performs the packaging that a custom linker would otherwise replace.
`scripts/release.ps1` builds `lib/zeron-stdlib-index-v<schema>-api-v<api>.jar` with
`--build-stdlib --jar-output`, stages the stdlib sources under `share/zeron/stdlib`, and smoke-tests
the default project plus an explicit `stdlib = "source"` project. The launcher exports
`-Dzeron.home` (`distribution/bin/zeron` and `zeron.cmd`), and the compiler uses it both for
standard-library *source* lookup and for compiled-artifact discovery.

The binary-size work was therefore **selecting the existing artifact by default**, not building a
linker. That default is now implemented:

- An omitted `[platform].stdlib` selects `StandardLibraryMode.DEFAULT`, which prefers the compiled
  standard library and falls back to bundled sources when no artifact is available.
- `ProjectStandardLibraryResolver` auto-discovers `${zeron.home}/lib/zeron-stdlib-*.jar`. It rejects
  multiple matching JARs, and explicit `stdlib = "compiled"` reports a clear error when no artifact
  is installed.
- A library explicitly listed in `zeron-libraries` that exports the standard-library types takes
  precedence over the bundled JAR.
- `zeron init` writes `stdlib = "compiled"` in an installed distribution and `stdlib = "source"`
  in a source checkout, where no compiled artifact exists.
- Direct-file compilation through `--stdlib` uses the same resolution; omitting the flag now means
  the compiled default rather than bundled sources.
- The language server resolves the same standard-library setup when it opens a project.
- `guide/24`, `guide/25`, CLI help, and the release smoke test document and exercise the default
  path with no `zeron-libraries` entry. The release smoke test also asserts that no standard-library
  class lands in the default build output.

Version safety is already handled: the JAR name encodes both versions, and
`ZeronLibraryIndex.read` rejects schema and standard-library API mismatches when loading
(`ZeronLibraryIndex.java:1474-1501`). Making compiled mode the default removes unused stdlib
classes from `dist/`; it does **not** remove the per-program runtime support (F) or the boxing and
evidence overhead (L).

## A. `Unit` is a heap object at every boundary

**Severity:** medium (pervasive, small per site). **Accepted as ZEP-0198.**

`Unit` is emitted as a final class with a singleton allocated in `<clinit>`
(`RuntimeSupportEmitter.java:45-68`). `TypeDescriptor.toJavaClassDesc` maps both `Unit` and
`Unit?` to `zeron.lang.Unit` (`TypeDescriptor.java:189,209,236`). Consequently:

Before ZEP-0198 - and still true for contract methods at stage 4:

- Every `Unit`-returning method returns a reference and executes `getstatic Unit.INSTANCE; areturn`.
- Every call site in statement position executes `pop`.
- `Unit` values stored in arrays, fields, or generic positions are references to the singleton.
- Function shapes that return `Unit` carry a reference return type instead of `void`.

Stage 0 measured `main.ignore`:

```text
public static zeron.lang.Unit ignore(int);
   2: getstatic  zeron/lang/Unit.INSTANCE
   5: areturn
caller:
   135: invokestatic ignore:(I)Lzeron/lang/Unit;
   138: pop
```

The allocation is one-time, but the `getstatic`/`areturn`/`pop` sequence, the reference return
type, and the extra shape distinctions are paid everywhere. It also prevents direct interop with
Java `void` methods without adapters.

**Measured after stage 3 (2026-12-08):** `UnitVoidAbiTest` compiles a small fixture and records the
boundary after top-level functions and the entry flip. The before-state in the
[ZEP-0198 stage table](../zeps/ZEP-0198.md#implementation-stages) keeps the stage 0 record; the rows
below are the stage that flipped them.

| Method | Descriptor | Statement `pop` | `Unit.INSTANCE` loads | Return |
| --- | --- | --- | --- | --- |
| `fn ignore(value: Int): Unit` | `(I)V` | 0 | 0 | `return` |
| `fn callsIgnore(value: Int): Unit { ignore(value); }` | `(I)V` | 0 | 0 | `return` |
| `fn returnsIgnore(value: Int): Unit = ignore(value)` | `(I)V` | 0 | 0 | `return` |
| `fn main(): Unit` | `()V` | 0 | 0 | `return` |

Default-argument wrappers and variadic call sites follow their declaration, and the fixture also
asserts their `V` results. `LoweredSizeProbe` measured the `minimal` fixture at 1,433,985 bytes before
the flip and 1,433,689 after it: -296 bytes at the same class count. The committed baseline did not
change, and `BytecodeQualityBaselineTest` passes.

**Measured after stage 4 (2026-12-09):** class methods, class static functions, property setters, and
extension methods follow the same rule. `UnitVoidAbiTest.stageFourLowersMethodsSettersAndExtensions`
compiles a `Counter` class with a mutating method, a class static function, an implicit property
setter, and an extension method, then asserts `()V`, `(L…Counter;)V`, `(I)V`, and
`(L…Counter;)V` respectively, no statement `pop` at the call sites, no `getstatic Unit.INSTANCE` in a
lowered body, and a successful reflective run. A class method or property that satisfies a contract
requirement keeps the reference form until stage 5, because the contract interface and its dispatch
sites must flip together. Toggling the `METHOD` surface off and on in the same tree measures the
size: `minimal` moves 1,433,752 -> 1,431,828 bytes (524 classes) and `collections` moves
1,556,946 -> 1,555,022 bytes (529 classes), -1,924 bytes each because the standard library carries the
methods. `LoweredSizeProbe` now accepts `-Dzeron.size.fixture=collections`. The standard-library
suite (147 tests plus three compile-failure checks) is the runtime evidence for this stage.

**Measured after stages 5-8 (2026-12-09):** contract methods, default bodies, implementations,
property setters, and their bridges flip together; a `Unit` function shape declares `invoke(…)V` with
an Object-shaped bridge that loads the singleton; lambda implementations, template factories, function
values, handler applications, and adapters use the same result form; a host `void` binding emits a
`void` wrapper and stops materializing. `FunctionShapeKey` is `zeron-function-shape-v3`, and `API_INDEX_SCHEMA_VERSION` advanced to 26 for
that change (schema 27 adds the ZEP-0199 shape table), so stale shape classes and old indexes cannot
satisfy a new call.
`UnitVoidAbiTest` covers each surface, and `ClassContractTest`, `JavaInteropTest`, the 147-test
standard-library suite, and `ZeronLibraryIndexTest` are the runtime evidence. The standard-library
suite exposed two fixed `Unit` descriptors outside the declaration surfaces (`Iterator.close` and
`Disposable.dispose`); both now invoke `()V`. On the committed corpus, bytes and `pop` improve while
`unitInstance` rises from 157 to 197 because every Object-shaped `Unit` bridge now loads the singleton
after a `void` invoke: `minimal` 1,434,048 -> 1,431,226 bytes and 550 -> 407 pops, `lambdas`
1,434,498 -> 1,431,682 and 550 -> 407, `collections` 1,557,236 -> 1,554,420 and 552 -> 409, at
unchanged class counts. The gate keeps bytes, methods, and `pop` as hard caps and records
`unitInstance` as the ZEP-0198 §7 trend.

`UnitCallThroughputProbe` measures the runtime side over a two-million-call statement loop: eight
measured runs per inlining mode, sixteen child JVMs per compiler state. With the default JIT the
lowered and reference forms are at parity
(medians 2.034 vs 2.045 ns/call) because the small callee inlines. With inlining disabled so the
call boundary survives, the lowered form averages 7.682 ns/call against 7.775: about 1.2% faster,
matching the removed `getstatic` and `pop`. The change is a size and descriptor cleanup, not a
throughput win.

**Direction:** accepted as [ZEP-0198](../zeps/ZEP-0198.md) on 2026-12-03. JVM `void` is the canonical
result for a source result that is exactly non-nullable `Unit`, and expression statements emit no
result or `pop`. The singleton is materialized with `getstatic Unit.INSTANCE` only where the type
survives erasure or a host position needs an object (generic and evidence positions, arrays, fields,
collections, `Unit?`, reflective positions). A source `Unit`-returning shape has one canonical
`void` representation; an Object-shaped bridge materializes the instance. The new library-index
schema is the ABI marker and is a hard break for schemas 12–20; schema 9 remains readable as the old
reference-returning ABI per artifact. No material accessor, dual entry point, or per-signature flag
is added. Validation is structural (`V` descriptors and no statement `pop`) plus the ZEP-0095
per-fixture non-regression baseline.

**Superseded alternative:** the earlier short step kept reference-returning declarations and only
suppressed `pop`. It is not selected because it leaves the shape system unable to distinguish “no
value” from a material result and keeps the declaration ABI inconsistent with Java `void`.

## B. Newtypes are wrapper objects — resolved

**Status:** resolved by ZEP-0070 in the `0.8.0` cycle.

Newtypes no longer emit a wrapper class, backing field, or `.value` accessor. The type checker keeps
nominal identity while JVM descriptors use the carrier directly. `.new` emits its representation
argument and `.tryNew` emits the guarded `Option`; erased boundaries box as required. The API index
records type parameters and representation types under schema version `16`.

## C. `Array<T>` erases to `Object[]`, so primitives are boxed end-to-end

**Severity:** high for numeric/data code. **Needs ZEP for a representation change.**

`TypeDescriptor.toJavaClassDesc` maps every `ArrayDescriptor` to `Object[]`
(`TypeDescriptor.java:205,258`). As a result:

- Array literals allocate `Object[]` and call `Integer.valueOf`/`Long.valueOf`/etc. per element
  (`BytecodeEmitter.java:385-401`).
- Reads emit `aaload; checkcast Integer; invokevirtual intValue` per element
  (`BytecodeEmitter.java:3285-3316`).
- Writes box the value and `aastore` (`BytecodeEmitter.java:430-448`).
- `for` loops over arrays unbox each element even when the loop body only does primitive math
  (`StatementEmitter.java:411`).
- A `Byte` value is read as `byteValue()` then masked with `iand 255` on every element.

Measured array literal and loop:

```text
ldc 5; anewarray Object
dup; ldc 0; ldc 1; invokestatic Integer.valueOf; aastore   // repeated 5x
...
aaload; checkcast Integer; invokevirtual Integer.intValue
```

Small integer literals hit the `Integer` cache, so the literal itself does not allocate, but the
call, the cast, and the boxing path remain, and arbitrary runtime values do allocate.

**Direction:** specialize arrays whose element type has a JVM primitive representation:
`Array<Int>` → `int[]`, `Array<Long>` → `long[]`, `Array<Float>` → `double[]`,
`Array<Boolean>` → `boolean[]`, `Array<Byte>` → `byte[]`. Emit `iaload`/`iastore` and friends,
and keep a boxing bridge only for generic positions. This removes per-element boxing, casts, and
wrapper calls, and makes `Object[]` a fallback instead of the universal representation. A full
reified-array design (distinct descriptors per element type) is a larger ZEP; primitive
specialization can be staged first.

**Short step:** add a primitive-array lowering for the intrinsic operations that already know the
element type (`ARRAY_LITERAL`, `INDEX`, `INDEX_ASSIGNMENT`) while keeping the public type as
`Array<T>`.

## D. Eager for-expressions are not fused; `Step` allocates per element

**Severity:** high for collection code. **Needs ZEP for the iterator protocol.**

Source-level `for … collect` and `for … yield` comprehensions are lowered during resolution:
`ExpressionFlowResolver.resolvePipeline` calls `ComprehensionLowerer.lower`
(`ExpressionFlowResolver.java:1692`), and `ComprehensionLowerer` rewrites guards to
`filter`, `let` and nested generators to `flatMap`, the result to `map`, and `collect` to
`fold` (`ComprehensionLowerer.java:16-85`). The emitter therefore sees a chain of `Stream` calls,
not a comprehension.

The emitter does contain an inlined loop path (`ExpressionFlowEmitter.emitCollectedPipeline`,
`ExpressionFlowEmitter.java:232-368`), but source comprehensions are already lowered before
emission, so that path is bypassed for normal programs.

Measured lowering of `for number in values if number % 2 == 0 collect number * 10 into ArrayList.empty()`:

```text
invokestatic Stream.fromArray(Object[])
invokedynamic #0  () -> IntToBoolean            // guard lambda
invokedynamic #1  (IntToBoolean) -> ObjectToBoolean   // adapter
invokevirtual Stream.filter(ObjectToBoolean)
invokedynamic #2  () -> IntToInt                // projection lambda
invokedynamic #3  (IntToInt) -> ObjectToObject  // adapter
invokevirtual Stream.map(ObjectToObject)
invokestatic ArrayList.empty()
invokedynamic #4  () -> RefArrayListIntToRefArrayList
invokedynamic #5  (...) -> ObjectObjectToObject
invokevirtual Stream.fold(Object, ObjectObjectToObject)
checkcast ArrayList
```

This is the opposite of stream fusion: it allocates the `Stream` and each stage object, allocates
an adapter closure for every callback crossing the erased `Stream` boundary, boxes every element
twice (into the lambda argument and back out), and then traverses through the `Step` protocol.

The `Step` protocol itself allocates one `Step.Yield` per element
(`stdlib/zeron/collections/iterator.zn:7-9`, `stream.zn:15-19`). A `for` statement over an
`Iterable`/`Stream` compiles to:

```text
invokeinterface Iterator.next:()LStep;
astore step
aload step; instanceof Step$$sum$Done; ifne exit
aload step; checkcast Step$$sum$Yield
invokevirtual Step$$sum$Yield.$zeron$payload$0:()Object
checkcast Integer; invokevirtual Integer.intValue
```

`Step.Done` is a singleton, but `Step.Yield` is a fresh object for every element.

**Direction:**

1. Do not lower comprehensions to `Stream` in the resolver. Keep the pipeline IR and compile it
   to one fused loop, reusing the existing `emitCollectedPipeline` logic for both `yield` and
   `collect`. For `collect`, the loop should call `Sink.add` directly with the projected value,
   with no `Stream`, `map`, `filter`, or `fold` objects.
2. Replace the `Step` protocol with `hasNext(): Boolean` + `next(): T` (or
   `advance(): Boolean` + `current(): T`). This removes one object per element and one `instanceof`
   plus one `checkcast` per iteration. This changes the standard-library iterator contract and
   needs a ZEP plus a migration path for compiled libraries.
3. For lazy `yield` streams, either fuse adjacent stages into one iterator object or adopt a
   pull-based fusion scheme; at minimum, avoid one adapter and one stage object per operator.
4. Keep the array fast path for `for` statements and extend it to `Iterable` where the concrete
   source type is known (e.g., `ArrayList`), so no virtual `Iterator`/`Step` path is used.

## E. Lambdas and adapters: duplicated Object shapes, hoisting, and bridges

**Severity:** high for binary size and call overhead. **Accepted as ZEP-0199.**

Several effects compound:

1. **Every non-Object function shape gets an Object-shaped super-interface and a boxing bridge.**
   `RuntimeSupportEmitter.emitFunctionShape` creates `Object`-parameter/Object-return shape
   interfaces and emits a bridge that unboxes arguments, calls the typed `invoke`, and boxes the
   result (`RuntimeSupportEmitter.java:764-795`). The Object shape is registered as another
   generated interface (`LambdaCompilationPlan.java:245`). A program with ~12 distinct callback
   signatures emitted **24 shape interfaces**, and each typed shape carries a synthetic bridge
   method. This doubles shape count and adds boxing code to every non-Object shape.
2. **Every erased callback crossing needs a static adapter.** `LambdaCompilationPlan` registers
   one `$adapter$N` (and one `$nullableAdapter$N`) per source/target shape pair
   (`LambdaCompilationPlan.java:1111-1152`); `DeclarationEmitter` emits them into the entry holder
   (`DeclarationEmitter.java:209-233`). The baseline program emitted **11 adapters** and 35 lambda
   methods in `main.class`, even though its source has only a handful of lambdas.
3. **All lambda implementations are hoisted into the entry holder.** `DeclarationEmitter` emits
   every `lambdaPlan.lambdaImplementations()` method only when `entryHolder` is true
   (`DeclarationEmitter.java:180-207`), and `LambdaSupportEmitter` targets
   `context.mainClassName` (`LambdaSupportEmitter.java:41,211,284`). Standard-library lambda
   bodies therefore live in the application's `main.class`; the stdlib holder classes contain
   zero `$lambda$` methods. This makes `main.class` grow with the library and couples library
   bytecode to the application entry class.
4. **Hoisting forces synthetic access bridges.** Because lambdas live outside their declaring
   class, `NominalTypeEmitter.emitCrossPackageLambdaAccessBridges` generates public static
   `$zeron$lambda$read$…`, `$zeron$lambda$write$…`, and `$zeron$lambda$call$…` methods for
   private fields/methods used by lambdas in other packages
   (`NominalTypeEmitter.java:1486-1542`). These widen the class surface, add methods, and expose
   otherwise private state to Java reflection/callers.
5. **Shape names were very long.** `FunctionShapeNames.interfaceName` concatenated a readable
   signature and the full 64-character SHA-256 hex digest
   (`FunctionShapeNames.java:14-19`), e.g.
   `zeron.runtime.Lambda$V2$2$Ref$ArrayList$Int$To$Ref$ArrayList$<64 hex>`. Each reference repeated
   that UTF-8 string in constant pools and class-file names. ZEP-0199 stage 4 now renders
   `zeron.runtime.Lambda$V3$<readable>$<16 hex>`, records that name in the index, and rejects a
   collision with another shape or a provider-index name.

**Direction:** accepted as [ZEP-0199](../zeps/ZEP-0199.md) on 2026-12-03.

- Emit lambda bodies in the unit/class where the lambda is written (javac-style), not in the entry
  holder. That removes the access bridges and stops `main.class` from absorbing stdlib lambdas.
  Method references and template factories move with them; the plan carries the declaring owner.
- Make Object-shape interfaces and bridges demand-driven: only emit them when the current compilation
  actually needs an `Object`-typed callback position. The index records whether an exported typed
  shape already carries the super-interface; a consumer upcasts or emits the deterministic Object
  shape and a local adapter.
- Reuse an existing adapter when an equivalent erased conversion is already available; canonicalize
  `(sourceShape, targetShape)` plus result form and hidden slots per build and emit each adapter once
  in a deterministic holder. Cross-artifact sharing waits for ZEP-0181.
- Shorten shape names to a 16-hex prefix plus a bounded readable signature, with build-wide and
  provider-index collision checks. Record the emitted name in the index; the change is a hard rebuild
  sharing one schema/API bump with the stage-3 shape table when both ship in the same cycle, otherwise
  taking the next bump.

These items are recorded as [ZEP-0199](../zeps/ZEP-0199.md).

**Stage 1 update (2026-12-09):** lambda bodies, template factories, and function-reference helpers
now emit in their declaring holder, class, contract, effect, or HKT default owner, with per-owner
`$lambda$N`, `$lambdaTemplateFactory$N`, and `$functionRef$N` names. A class-owned lambda accesses
its own private members directly; other classes keep the existing nest and cross-package bridge
rule. Stage 2 adds canonical adapters: keys include shape identity, result form, and hidden-slot
arity, names come from the key rather than discovery order, and each distinct adapter is emitted
once in the entry holder, which is written after every other holder and class. Nullable adapters
share that holder. Stage 3 makes `Object` shapes demand-driven: a typed shape carries the
`Object` super-interface and boxing bridge only when a conversion crosses into its canonical
`Object` form or a provider index reports the flag; an unbridged provider forces a consumer-local
`Object` shape and adapter, and hidden-slot shapes never carry a bridge. The index schema and
standard-library API advance to 27 with the shape table. Shortened shape names remain stage 4.

## F. Unused standard-library and runtime code in every output

**Severity:** high for binary size and startup. **No language change required for runtime gating.**

- **Whole stdlib:** source mode adds all bundled units (`CompilationService.java:105-107`).
  Baseline: 273 stdlib classes, ~322 KB, including `zeron.net` (45 classes), `zeron.serialization`
  (35), `zeron.compiler` (37), and `zeron.time` — none imported by the sample.
- **Runtime support (implemented):** `BytecodeEmitter.emit` used to emit `Unit`, `RaisedEffect`,
  effect support, resource support, equality/hash support, Unicode, BigInteger, numeric support,
  Java array support, and HTTP support unconditionally. It now calls
  `RuntimeSupportEmitter.emitReferencedRuntimeSupport` after all program, namespace, and nominal
  classes are written. That method scans the generated `.class` files for support-class internal
  names, ignores classes managed by the support registry so stale copies cannot keep themselves
  alive, and emits only referenced units plus their transitive dependencies. `HttpSupport` is one
  unit covering all 7 classes (22,364 B in the earlier baseline); the
  `com.maruseron.zeron.runtime.RationalValue` unit (6,479 B) pulls in `NumericSupport`.
- **Output cleanup:** the CLI build paths (`Zeron.runUnits`, `Zeron.buildStandardLibrary`) now clear
  the output directory after resolution succeeds and before bytecode emission. Because shape
  interfaces are content-hash-named, changing a lambda shape would otherwise leave the old
  interface behind and repeated builds could accumulate dead classes. The cleanup refuses unsafe
  targets such as the filesystem root, the current directory, the user home, a directory containing
  `zeron.toml` or `.git`, an output path that is a file, and any output directory that contains a
  compilation source.

**Direction:**

- The bundled compiled stdlib is now the default (see “Shipping status” above), with source mode
  kept as an explicit opt-in for standard-library development. Reachability within source mode
  should still include extension methods and derived evidence, not just explicit imports; if full
  reachability is hard, split the stdlib into independently compilable modules and link only the
  used ones.
- Runtime support is emitted on demand by scanning generated class files for support-class
  references and copying only the referenced units. The scan is conservative: any byte-level
  occurrence of a support class internal name, including descriptor-only references, counts.
  `HttpSupport` and its nested classes form one unit, and declared dependencies (`EffectSupport` →
  `EffectValue`, `ResourceSupport` → `RaisedEffect`/`Unit`, `RationalValue` → `NumericSupport`,
  `ArrayIterable` → `Unit`) are closed transitively. A remaining refinement would be to record
  references during emission instead of scanning the finished class files.
- Output cleanup is implemented in the CLI orchestration rather than in `CompilationService`, so
  separately compiled library and client outputs can still share a directory across invocations.
  A staging directory with an atomic swap remains an option if interrupted builds must preserve the
  previous successful output.

## G. Top-level values pay an initialization check on every read

**Severity:** medium (hot for globals, small per read). **No ABI change required.**
**Status: implemented for constant values on 2026-12-04 (ZEP-0095 stage 2).**

Before 2026-12-04, `DeclarationEmitter.generateTopLevelValueMethods` emitted:

- a `public static` field (not `final`), even for immutable `let`,
- a private `$zeron$initialized$<name>` boolean,
- an `$zeron$init$<name>()` initializer that stores the value and the flag,
- an accessor `$zeron$get$<name>()` that called `$zeron$initialize()`, read and branched on the
  flag, built an `IllegalStateException` on the failure path, then read the field,
- a `<clinit>` that sequentially invoked every initializer in dependency order, including
  standard-library globals.

Measured accessor for `globalOffset` before the change:

```text
invokestatic main.$zeron$initialize:()V   // no-op
getstatic main.$zeron$initialized$globalOffset:Z
ifne ready
new IllegalStateException; ...; athrow
ready:
getstatic main.globalOffset:I
```

Measured `<clinit>` also initialized `zeron.math.PI`, `TAU`, and `E` even though the sample never
used `zeron.math`.

**Implemented:** an immutable top-level value whose initializer folds to a primitive or string
constant now emits a `public static final` field with `ConstantValue`, no initialized flag, no
initializer method, and an accessor that only reads the field. The plan removes constant values from
`<clinit>`, so they are never initialized eagerly and are not inlined into other compilation units.
Every other value keeps an initializer and its dependency order. It also keeps the per-read flag:
`StandardLibraryTest.dynamicReadBeforeInitializationFailsInsteadOfReturningDefault` shows a value
read during `<clinit>` through a function value before its own initializer ran, and that read must
still fail instead of observing the default. A non-constant accessor calls the empty
`$zeron$initialize` method only when it is declared outside the entry holder. The remaining
direction below is used only for non-constant values and for later slices.

**Direction:**

- Remove the empty `$zeron$initialize` call and the per-read boolean check. The JVM already runs
  `<clinit>` before any static access; the flag is only needed for a genuinely lazy scheme.
- For immutable top-level values with compile-time-constant initializers, emit `static final` plus
  a `ConstantValue` attribute and read the constant through the field or accessor. Do not inline a
  public constant into another compilation unit: constant updates must remain visible to already
  compiled consumers.
- Keep non-constant values eagerly initialized in this slice. An initialization-on-demand holder
  is deferred until it can preserve failure and re-entry behavior.
- Prune only compile-time constants and initializers proved free of host calls and observable
  effects. General reachability pruning (ties into the work in F) waits for a purity rule or an
  explicit language-semantics decision.
- Mark immutable top-level fields `final` so the JIT can constant-fold and so Java interop cannot
  mutate them.

## H. Derived equality and hashing go through `MethodHandle.invoke`

**Severity:** medium-high for equality/hash-heavy code. **Moved to ZEP-0203.**

Generated `$zeron$eq` and `$zeron$hash` helpers take one `MethodHandle` per component and call
`MethodHandle.invoke` for each component, as measured for `Point`:

```text
invokevirtual java/lang/invoke/MethodHandle.invoke:(II)Z
...
invokevirtual java/lang/invoke/MethodHandle.invoke:(I)I
```

This is a signature-polymorphic call site per component. It is harder for the JIT to inline than a
direct `==`, `Integer.compare`, or `Objects.equals`, and it bloats every derived class with
`MethodHandle` parameters and invocation code.

`EqSupport` and `HashSupport` are no longer part of the problem for concrete types. They expose
direct `Int`/`Boolean`/`Long`/`Float`/`String`/`Unit` methods and matching nullable overloads, and
only the generic nullable forms (`EQ_NULLABLE_WITH_HANDLE`, `HASH_NULLABLE_WITH_HANDLE`) still take
a `MethodHandle` (`RuntimeSupportEmitter.java:753-778,848-856`). The derived-class helpers have not
received the same treatment.

**Direction:**

- When the component type is statically known (the common case), emit direct operations that match
  the resolved evidence: primitive `==`/`Float.compare`/`Double.compare`, the built-in `Eq` and
  `Hashable` helpers for `String` and other built-ins, and a direct call to the selected nominal
  contract helper for a concrete nominal component. Zero-argument helper descriptors keep their
  current handles; the direct path ignores the unused parameter.
- Do not substitute `Objects.equals`, `Object.hashCode`, or Java identity for nominal Zeron
  equality. Zeron `Eq<T>` is evidence-driven and has no implicit `Object.equals` fallback.
- Keep the `MethodHandle` path for type parameters and for component types whose selected helper
  itself requires evidence arguments.
- Changing the generated helper descriptors is a separate carrier migration, not this cleanup.
- Optionally cache derived hashes for deeply immutable data classes; do not cache for mutable
  components.

## I. Pattern extraction still uses `Object[]` for legacy extractors

**Severity:** low-medium (only custom/legacy extractor patterns). **Implemented 2026-12-24 (ZEP-0095 stage 3).**

Sum and product patterns already destructure with direct payload getters. Legacy/extractor
patterns used to call a helper returning `Object[]`, store it in a temporary, load each element
with `aaload`, and cast/unbox. Same-compilation callers now receive a generated typed result carrier
`<owner>$zeron$pattern$<name>$result` with public final `value$N` fields and typed helper
`$zeron$pattern$<name>$typed`, so no array or element boxing is required. The legacy
`$zeron$pattern$<name>() -> Object[]` helper and the array path remain for separately compiled
libraries and metadata patterns, preserving source-visible pattern behavior and separate
compilation.

## J. Local codegen and peephole opportunities

These are smaller, independent wins.

1. **Redundant array bounds check — implemented 2026-12-03.** Every array read/write used to emit
   `Objects.checkIndex` before `aaload`/`aastore`, which performs its own bounds check. The explicit
   call is now omitted; the JVM operation raises `ArrayIndexOutOfBoundsException`, the accepted
   subtype of `IndexOutOfBoundsException`, and the array null check and operand order are retained.
2. **String concatenation is not flattened — implemented 2026-12-04.** Each binary `+` used to emit
   its own `StringConcatFactory.makeConcatWithConstants` call site with a two-slot recipe.
   `a + b + c + d` became three indy call sites and two
   intermediate strings. Flatten a left-associative `+` chain over strings into one recipe and one
   indy site.
3. **Redundant casts — implemented 2026-12-24.** `emitConversion`, `emitArrayReadConversion`, and
   receiver-match casts now use `TypeCompatibility.isJvmSubtype` and skip `checkcast` when the
   static JVM type already guarantees the target. `Objects.requireNonNull` emission is unchanged
   because its remaining calls correspond to required nullability or Java return adaptation.
4. **Constant folding covers the common operators and never crashes.** `ConstantFolder.fold` handles
   literals, grouping, unary `+`/`-`/`not`/`~`, Int/Long/Float `+ - * / %`, Int/Long bitwise operators and
   shifts, relational operators, Boolean `and`/`or`, equality, and string `+`. Unsupported operators
   and division or remainder by a literal zero return `null`, so emission falls back to the normal
   expression path instead of throwing. A local `let remainder: Int = 5 % 3;` now folds successfully.
5. **`using` allocates a resource array and counters — implemented 2026-12-24.** Statically known
   resource counts now keep each resource in a local, track the acquired count in a local, and call
   a generated per-arity `ResourceSupport.dispose$N(Object..., int, Throwable)` overload; the helper
   delegates each failure merge to `ResourceSupport.disposeOne` so behavior matches the array path.
   Dynamic or variadic counts retain the legacy `Object[]` and `ResourceSupport.dispose` path.
6. **Property compound assignments expand into many temporaries — implemented 2026-12-24.**
   Statement-position property assignments skip result duplication, Java-field assignment keeps
   the receiver on the stack under the computed value instead of using receiver/result locals, and
   retained expression values still use one `dup_x1`/`dup2_x1`. Receiver evaluation occurs once,
   and conversion order and failure behavior are unchanged. String compound assignment keeps the
   resolver's `Display` or built-in stringification evidence fix from 2026-12-04.
7. **Dead evidence stubs.** Generic methods with unavailable evidence emit a body
   that simply throws `UnsupportedOperationException` (`BytecodeEmitter.java:1731-1739`, used from
   `DeclarationEmitter.java:131,288` and `NominalTypeEmitter.java:126,451,506,549`). These methods
   are callable dead weight. If the resolver can prove a call can never use the erased entry
   point, omit the stub; otherwise keep it but mark it clearly.

## K. Correctness and robustness issues observed during the audit

These are not class-file size issues, but they surfaced while measuring generated output and
should be tracked alongside the optimization work.

1. **Fall-through non-`Unit` bodies are rejected.** A function, method, extension method, or
   default contract method with a non-`Unit` return type whose body can fall off the end now gets
   `ZR2011` during resolution. Unit and inferred-Unit bodies remain allowed. A trailing `perform`, or
   any expression of type `Never`, marks the remaining flow unreachable, so a body such as
   `readAll(): String { ... perform IoFailure.new(...); }` is accepted.
2. **Constant folding no longer crashes the compiler** for valid constant expressions such as
   `5 % 3` in a local `let` (see J.4). Unsupported operators and zero divisors return `null`, which
   becomes a missed optimization rather than a compiler failure.
3. **Output cleanup is implemented** in the CLI build paths, so stale, hash-named class files no
   longer survive source changes (see F). Tests that assert exact output contents should still
   compile into a fresh directory.

## L. Generic contract calls erase `Int` to `Object`

**Severity:** high for generic numeric and collection code. **Needs ZEP for specialization.**

A concrete `Int` is a JVM `int`: locals, fields, parameters, and returns hold primitives. Direct
arithmetic (`iadd`, `isub`, `imul`, `idiv`, `irem`) and direct calls to the `Integral<Int>`
witness are primitive as well. Measured witness methods:

```text
public static final int $zeron$witness$…$add(int, int);      // iload_0; iload_1; iadd; ireturn
public static final int $zeron$witness$…$div(int, int);      // idiv/irem-based floor division
public static final int $zeron$witness$…$rem(int, int);      // irem
public static final zeron.lang.Ordering $zeron$witness$…$compareTo(int, int);
```

`10.div(3)`, `10.rem(3)`, `10.mod(3)`, `10.quot(3)`, `(-10).abs()`, and `10.compareTo(3)` all
compile to direct static calls with primitive signatures, with no allocation. The wasteful path is
**contract-polymorphic code**, where `T` is erased to `Object`:

```text
fn addGeneric<T: Numeric<T>>(a: T, b: T): T = a + b;
fn divGeneric<T: Integral<T>>(a: T, b: T): T = a.div(b);
```

generates:

```text
public static final Object addGeneric(Object, Object, MethodHandle ×7);
     3: invokevirtual MethodHandle.invoke:(Object,Object)Object

public static final Object divGeneric(Object, Object, MethodHandle ×16);
     3: invokevirtual MethodHandle.invoke:(Object,Object)Object
```

and each call site performs:

```text
invokestatic  Integer.valueOf:(I)Ljava/lang/Integer;   // box each argument
ldc           MethodHandle …                          // 7 or 16 constants
invokevirtual MethodHandle.invoke:(Object,Object)Object
checkcast     Integer
invokevirtual Integer.intValue:()I                    // unbox result
```

So the common claim is half right: `Int` is not represented by `Integral`, and direct `Int` math is
primitive, but **any call that goes through a generic bound boxes every argument and result and
dispatches through `MethodHandle.invoke`**. This is frequent in practice because the standard
library is written generically:

- `Numeric`/`Integral`/`Fractional`/`Floating` helpers (`addGeneric`, `divGeneric`, any generic
  numeric utility).
- `Comparable`-bounded algorithms such as `sorted`/`sort`
  (`stdlib/zeron/collections/collections.zn:70,82`).
- `Hashable`/`Eq`-bounded helpers such as `hashKey<T: Hashable<T>>` and
  `equalKeys<T: Eq<T>>` (`stdlib/zeron/collections/hashmap.zn:9,11`), so a
  `HashMap<Int, V>` boxes every key on `put`/`get` and dispatches hash/equality through evidence.
- `ArrayList<Int>`, `Stream<Int>`, and `Step<Int>` element boundaries (sections C and D), which box
  independently of any numeric contract.

Measured `HashMap<Int, String>`:

```text
ldc 7
invokestatic  Integer.valueOf:(I)Ljava/lang/Integer;
invokevirtual HashMap.put:(Ljava/lang/Object;Ljava/lang/Object;)Lzeron/lang/Option;
```

`Integral<T>` costs **16 `MethodHandle` parameters** because it requires
`Numeric<T> + Hashable<T> + Comparable<T>` and each of those pulls in further evidence
(`Comparable` requires ordering, which requires equality). The parameters are loaded with `ldc`
constants, so they are not heap allocations per call, but they lengthen every descriptor, prevent
simple call shapes, and give the JIT 16 signature-polymorphic call targets to reason about. Erased
generic entry points also emit throwing stubs (J.7).

`zeron.numeric.Integer` is a separate arbitrary-precision class and is not the representation of
`Int`; the boxing above is JVM `java.lang.Integer`, produced by erasure.

**Direction:**

1. **Inline statically known evidence (short step).** When the resolver knows the concrete type
   argument, call the witness method directly (`$zeron$witness$…$add(II)I`) and skip
   `Integer.valueOf`, `MethodHandle.invoke`, and the result cast. This removes the boxing and the
   polymorphic dispatch without changing the generic ABI.
2. **Monomorphize or specialize generic functions for primitive type arguments.** Emit a
   `$Int`-specialized entry point (`addGeneric$Int(int, int)int`) for calls whose type arguments are
   primitive, and keep the erased `Object` entry point for dynamic/compiled-library callers. This is
   the durable fix, but it needs a ZEP covering ABI, code-size policy, and library boundaries.
3. **Specialize the hot standard-library types.** `ArrayList<Int>`/`HashMap<Int, V>` could use
   primitive backing storage and direct hashing, which is where generic numeric code spends most of
   its per-element boxing.
4. **Shrink the evidence protocol.** Pass one evidence dictionary object (or a bootstrapped
   `invokedynamic` call site) instead of 7–16 `MethodHandle` parameters, and merge contract
   requirements that are always used together.
5. **Regression-test the direct path.** Assert that a concrete `Int` call to a witness method
   contains no `Integer.valueOf`, `checkcast Integer`, or `MethodHandle.invoke`.

## Bootstrapped match dispatch (ZEP-0183)

The general restart form and the direct no-restart form are implemented behind
`[build].match-dispatch`. The `auto` default selects the direct form for eligible plans since the
2026-12-08 criterion revision; `chain` forces the old lowering and `type-switch` forces both forms
for validation. `auto` may only ever select the direct form: the restart form re-enters the bootstrap
after every refuted label or guard and measured 1.35–1.52× slower than the chain, so it stays a
forced-only validation path.

A forced eligible match emits one `SwitchBootstraps.typeSwitch` call site, one `tableswitch`, and the
selected arm bodies. The direct form is used only when every arm is unguarded and every selected
alternative is total after its top-level label matched, so it needs no restart local, loop, or
restart block. Otherwise the restart form keeps a restart index and restart blocks for nested,
applied-identity, and guard failures. Both remove the top-level `instanceof` chain and the explicit
null check. The chain remains the fallback for literal and primitive roots, matches over one erased
class, arrays, function shapes, newtypes, holder-backed existentials, nullable or captured roots,
and any label that is not an ordinary denotable class.

### Measured host structure (2026-12-08)

`MatchDispatchMeasurementTest` compiles a size manifest with each path and records the host class.
The sources are generated at test time, so no variant is committed.

| Fixture | Labels | Chain bytes | Bootstrapped bytes | Chain elements | Bootstrapped elements | Chain frames | Bootstrapped frames | Chain branches | Bootstrapped branches |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 2 distinct classes, direct | 2 | 607 | 928 | 29 | 26 | 3 | 4 | 5 | 2 |
| 3 distinct classes, direct | 3 | 686 | 1,006 | 38 | 32 | 4 | 5 | 7 | 3 |
| 4 distinct classes, direct | 4 | 765 | 1,084 | 47 | 38 | 5 | 6 | 9 | 4 |
| 6 distinct classes, direct | 6 | 923 | 1,240 | 65 | 50 | 7 | 8 | 13 | 6 |
| 8 distinct classes, direct | 8 | 1,081 | 1,396 | 83 | 62 | 9 | 10 | 17 | 8 |
| 16 distinct classes, direct | 16 | 1,719 | 2,026 | 155 | 110 | 17 | 18 | 33 | 16 |
| 3 classes, 9 labels, nested, restart | 9 | 960 | 1,624 | 150 | 185 | 11 | 32 | 29 | 38 |
| 3 classes, 9 labels, guarded, restart | 9 | 1,172 | 1,768 | 222 | 257 | 29 | 50 | 47 | 56 |

The bootstrapped host class is still larger for every measured shape. The dominant cost is fixed: the
bootstrap constant-pool block (the `SwitchBootstraps` handle, the two long method descriptors, the
`BootstrapMethods` attribute, and the call-site entry) adds about 343 bytes to the first eligible
call site in a class, plus about 10 bytes per additional label.

The method-level effect is now a clean structural win for the direct form. A single-site arm binds
its case label as its arm label, which removed the `goto` every arm used to carry, so the direct
form emits fewer instructions at every plain shape (155 → 110 code elements at 16 labels), about
half the branches (33 → 16), and stack-map frames within one of the chain (17 → 18). The earlier
measurement had frames roughly doubling (17 → 34) because each case label and its arm label were
distinct branch targets. The net host class is still 307–321 bytes larger, because the fixed block
exceeds everything the body saves.

Plans with several sites per arm keep one jump and one frame per case, so they gain nothing: the
nested duplicate-label fixture costs 150 → 185 elements, 11 → 32 frames, and 29 → 38 branches.

### Measured runtime (2026-12-08)

`MatchThroughputProbe` runs each mode in its own JVM with a data-dependent selector mix, 10 warmup
passes, and the minimum of 15 timed passes repeated across two JVMs. This is a smoke-level harness,
not JMH: the legend below is a record of direction and order of magnitude.

| Fixture | Chain ns/op | Bootstrapped ns/op | Ratio | Chain first call | Bootstrapped first call | Hidden classes |
| --- | --- | --- | --- | --- | --- | --- |
| 2 distinct classes | 3.9 | 3.9 | 1.00 | 2.5 ms | 5.2 ms | 0 / 1 |
| 3 distinct classes | 5.5 | 5.5 | 1.00 | 2.4 ms | 4.4 ms | 0 / 1 |
| 8 distinct classes | 6.8 | 7.5 | 1.10 | 2.0 ms | 4.6 ms | 0 / 1 |
| 16 distinct classes | 7.5 | 8.4 | 1.12 | 1.7 ms | 4.9 ms | 0 / 1 |
| 3 classes, 9 labels, guarded | 5.8 | 8.8 | 1.52 | 1.9 ms | 6.0 ms | 0 / 1 |

Plain matches reach throughput parity (0.99–1.16× across repeated runs, with one 1.37× outlier);
the guarded restart path is 1.35–1.52× slower, because every failed guard re-enters the bootstrap
instead of falling through.
The first execution of a call site costs about 2.5–3.5 ms more, which is the bootstrap linkage and
hidden-class definition, and each linked site adds exactly one `$$TypeSwitch` hidden class that the
chain does not.

### Gate decision

The gate passes on the criterion revised on 2026-12-08. Per-fixture host size still grows by a fixed
307–321 bytes, but the direct form emits fewer instructions, about half the branches, and frames
within one of the chain at parity throughput, so acceptance now requires a bounded per-class increase
rather than a smaller or neutral class. The bound is 340 bytes of net growth per class gaining its
first call site. `auto` selects the direct form for plans that meet the label threshold, bytecode
quality part 6 is Ready, and the chain remains the fallback and the explicit alternative.

The threshold stays at four distinct labels or six total labels. It cannot make the size cost
disappear — every eligible plan pays the fixed per-class block — but it keeps small matches, where
the block dominates, on the chain. The form split is independent of the measurement: `auto` can never
select the restart form. No baseline value changes, because no corpus fixture contains an eligible
match and `BytecodeQualityBaselineTest` passes with the gate flag set either way.

`MatchTypeSwitchCompilationTest` covers behavior, duplicate labels, OR-pattern arms, nested
refutation, applied descriptor mismatches, null and no-match behavior, evaluation order with
side-effecting scrutinees and guards, deterministic output, class linking and verification, and a
separately compiled consumer. `MatchDispatchMeasurementTest` asserts the byte comparison, the
direct form's element, branch, and frame advantage, the throughput bound, the hidden-class count,
the disabled `auto` flag, and that `auto` never selects the restart form, so enabling the default
requires re-running and re-recording the gate. Startup beyond first-call linkage was not measured;
the recorded linkage and throughput numbers are already on the wrong side of the decision.

## Prioritized backlog

| Priority | Item | Expected effect | Effort / risk |
| --- | --- | --- | --- |
| Shipped | Fix `ConstantFolder` crash and fall-through function verification | Correctness | Small |
| Shipped | Add output cleanup/staging | Reproducible builds, no stale classes | Small |
| Shipped | Make the bundled compiled stdlib the default and auto-discover its JAR from `zeron.home` | 320 → 29 classes and 382 → 55 KB per program (before sharing) | Small-medium |
| Shipped | Emit runtime support on demand; gate HTTP/Rational/BigInteger plus other unused support | Removes the ~22 KB dead HTTP stack and other unreferenced support from each program | Small-medium |
| P1 | Inline statically known contract evidence and skip `Object` boxing (ZEP-0200) | Removes `Integer.valueOf`/`MethodHandle.invoke` from concrete generic calls | Small-medium |
| P1 | Fuse `for` comprehensions instead of lowering to `Stream` chains | Removes stage objects, adapters, and double boxing per element | Medium-high |
| P1 | Replace `Step` with `hasNext`/`next` or a fused iterator | One allocation per element | Medium; **needs ZEP** |
| P1 | Move lambdas to their owning unit; remove cross-package bridges (ZEP-0199, accepted) | Smaller entry holder, no synthetic public accessors | Medium |
| P1 | Direct equality/hash codegen for known component types (ZEP-0203; canonical witness selection shared with ZEP-0200) | Removes `MethodHandle.invoke` from hot paths | Small-medium |
| P2 | Primitive-specialized arrays (`int[]`, `long[]`, …) | Removes per-element boxing/casts | High; **needs ZEP** |
| P2 | Monomorphize generic functions for primitive type arguments | Removes argument/result boxing and shrinks evidence signatures | High; **needs ZEP** |
| P2 | Primitive-specialized `ArrayList<Int>`/`HashMap<Int, V>` backing storage | Removes per-element/key boxing | High; **needs ZEP** |
| Shipped | Zero-cost newtype erasure (ZEP-0070, ZEP-0129) | One allocation/call per use | High |
| P2 | `Unit` as `void` at boundaries (ZEP-0198, accepted) | Removes pervasive `getstatic`/`areturn`/`pop`; hard ABI break for schemas 12–20 | Medium-high |
| Implemented / default | Bootstrapped match dispatch for ordered class matches (ZEP-0183) | Removes the host `instanceof` chain, ~half the branches, and up to 29% of the instructions at frame parity, at a bounded ~320 B per class plus ~10 B per label; on by default for eligible unguarded matches, restart form behind `match-dispatch = "type-switch"` | Medium |
| P2 | Demand-driven Object shapes; canonical per-build adapters (ZEP-0199, accepted) | Fewer shape classes, one adapter set per build, index bridge flag | Medium |
| P2 | Shorten shape names to a 16-hex prefix (ZEP-0199, accepted) | Smaller constant pools, readable traces; hard rebuild with indexed names | Small |
| Shipped | Top-level init cleanup: `static final` + `ConstantValue` for constants, no per-read flag (ZEP-0095 stage 2) | Fewer instructions per global read; no constant initialization work | Small-medium |
| Shipped | Flatten left-associative string concat; remove redundant bounds checks (ZEP-0095 stage 3) | Local instruction reduction | Small |
| Shipped | Skip statically redundant `checkcast`; typed pattern carriers; `using` locals; compound-assignment minimization (ZEP-0095 stage 3) | Local allocation and instruction reduction | Small-medium |

## Suggested measurement and regression harness

The harness is implemented as `BytecodeQualityBaselineTest` (ZEP-0095 stage 1):

1. The canonical fixtures and `matrix.tsv` live in `src/test/fixtures/bytecode-quality` and compile
   into a fresh temporary output directory in source and compiled standard-library modes. Matrix
   variants are generated from the manifest and templates into a temporary directory and are not
   committed.
2. Each fixture records class count, total bytes, method count, user/standard-library/support/runtime
   class counts, generated function-shape and pattern-carrier counts, and selected instruction
   counts (`Integer.valueOf`, `Long.valueOf`, `Double.valueOf`, `MethodHandle.invoke`, `checkcast`,
   `Objects.checkIndex`, `pop`, `Unit.INSTANCE`, and string-concat call sites), keyed per mode.
3. Every emitted class is loaded and linked without running its class initializer, so verify errors
   such as K.1 fail the test. The class files from two compilations of one fixture must also be
   identical in both modes.
4. The committed `baseline.properties` is a per-fixture, per-mode non-regression gate. Regenerate
   it only with `-Dzeron.bytecode.baseline.update=true` and review the diff and release notes.

Still open from the original list: allocation microbenchmarks and an explicit absence check for
support units such as `HttpSupport`.
The fixtures are small enough to inspect with `javap -p -c` and stable enough that class-count
changes are meaningful.

## Appendix: reproduction

The baseline was produced by compiling the sample below with the project's compiled classes and
the bundled source standard library. The sample is not committed.

```zeron
import zeron.collections.ArrayList;
import zeron.lang.Eq;
import zeron.lang.Hashable;

public newtype UserId = Int;
public type Position = (x: Int, y: Int);
public data class Point(x: Int, y: Int) deriving Hashable {
    public squaredDistance(): Int = this.x * this.x + this.y * this.y;
}

public let globalOffset: Int = 7;
fn apply(value: Int, transform: (Int) -> Int): Int = transform(value);
fn ignore(value: Int): Unit { let copy = value; }

fn compute(limit: Int): Int {
    let values: Array<Int> = [1, 2, 3, 4, 5];
    let mut total = 0;
    for (let value in values) { total = total + value; }

    let id = UserId.new(limit);
    let position = Position.new(1, 2);
    let point = Point.new(position.x, position.y);
    ignore(total);

    let evens = for number in values
        if number % 2 == 0
        collect number * 10 into ArrayList<Int>.empty();

    let doubled = for number in values yield number * 2;
    let limited = doubled.map(n -> n + 1).filter(n -> n > 2).take(2);
    let projected = for number in limited
        yield number + id.value + point.squaredDistance();

    let mut sum = 0;
    for (let number in projected) { sum = sum + number; }
    return globalOffset + sum + evens.size + apply(limit, n -> n * 3);
}

fn main() { println("" + compute(10)); }
```

Representative commands (PowerShell, from the sample directory):

```powershell
$cp = "<repo>\target\classes;" + (Get-Content <repo>\target\classpath.txt)
java -cp $cp com.maruseron.zeron.Zeron build

$files = Get-ChildItem dist -Recurse -Filter *.class
"classes=$($files.Count) bytes=$(($files | Measure-Object Length -Sum).Sum)"

javap -p -c -classpath dist main
javap -p -c -classpath dist Point
javap -p -c -classpath dist UserId
javap -p -c -classpath dist zeron.lang.Unit
javap -p -c -classpath dist 'zeron.collections.Step$$sum$Yield'
```

Compiled-standard-library mode builds the artifact once and then compiles the same sample with:

```powershell
java -cp $cp com.maruseron.zeron.Zeron --build-stdlib <stdlib-dir> --jar-output <stdlib>.jar
```

```toml
[platform]
stdlib = "compiled"

[dependencies]
zeron-libraries = ["<stdlib>.jar"]
```

The dependency entry is required today; with the auto-discovery change described above, the
installed compiler would supply the bundled JAR without a manifest entry.

The generic-evidence measurement in L uses:

```zeron
fn addGeneric<T: Numeric<T>>(a: T, b: T): T = a + b;
fn divGeneric<T: Integral<T>>(a: T, b: T): T = a.div(b);

fn main() {
    let direct = 1 + 2;
    let generic = addGeneric(1, 2);
    let div = divGeneric(10, 3);
    println("" + direct + generic + div);
}
```

inspect with `javap -p -c -classpath dist main`.

The former constant-folding crash was reproduced with:

```zeron
fn main() {
    let remainder: Int = 5 % 3;
    println("" + remainder);
}
```

That program now compiles and folds `5 % 3` to `2` before emission.

## References

- [Bytecode quality workstream](../workstreams/bytecode-quality/README.md) — parts and sequencing for
  this inventory's optimization work.
- [`NAVIGATION.md`](../../NAVIGATION.md) — compiler pipeline and module responsibilities.
- [`design-document-03_lambda-lowering.md`](../design_documents/design-document-03_lambda-lowering.md) — current lambda lowering and known gaps.
- [`design-document-06_intrinsic-arrays.md`](../design_documents/design-document-06_intrinsic-arrays.md) — intrinsic array types and operations.
- [`design-document-14_sum-product-types-and-newtypes.md`](../design_documents/design-document-14_sum-product-types-and-newtypes.md) — newtype representation.
- [`design-document-17_structural-equality-and-hashing.md`](../design_documents/design-document-17_structural-equality-and-hashing.md) — derived equality/hash behavior.
- [`ZEP-0000.md`](../zeps/ZEP-0000.md) — proposal process for A, B, C, D, and L.
- [`guide/20-generic-bounds-and-witnesses.md`](../../guide/20-generic-bounds-and-witnesses.md) — bounds and contract evidence as seen by users.
- [`guide/24-libraries-and-separate-compilation.md`](../../guide/24-libraries-and-separate-compilation.md) — compiled standard library and library JARs.

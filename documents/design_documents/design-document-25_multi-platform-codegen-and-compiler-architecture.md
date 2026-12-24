# Multi-Platform Code Generation and the Compiler Architecture

| Field | Value |
| ----- | ----- |
| Status | Exploration / discussion draft. Not an approved design and not a commitment to implement |
| Updated | 2026-12-12 |
| Scope | A target-neutral compiler core, a pluggable code-generation provider, portable runtime and standard-library layers, and an architectural review of the current JVM-first implementation |
| Applies to | [design-document-03](design-document-03_lambda-lowering.md), [design-document-11](design-document-11_compilation-libraries-and-host-integration.md), [design-document-12](design-document-12_intrinsics-and-external-bindings.md), [design-document-13](design-document-13_typed-raised-effects.md), [design-document-21](design-document-21_suspendable-effects-and-one-shot-continuations.md), [design-document-22](design-document-22_scoped-and-affine-resources.md), [design-document-23](design-document-23_container-admissibility-and-one-shot-collections.md), [ZEP-0012](../zeps/ZEP-0012.md), [ZEP-0172](../zeps/ZEP-0172.md) |

## 1. The question

Zeron currently targets one platform: Java bytecode. What would it take to make Zeron a
multi-platform language with several independent code-generation backends, and what does the current
architecture make hard?

This document has two jobs:

1. It is an **architecture review** of the compiler as it exists today, focused on cohesion, coupling,
   and the places where a JVM decision has leaked into a layer that should be platform-neutral.
2. It is an **exploration** of a pluggable code-generation provider: what the seam should look like,
   what a target-neutral program representation must contain, how the standard library and runtime
   would be layered, and how a second backend could be introduced without destabilizing the first.

The short answer is:

- The current compiler is a **good JVM compiler**, not a multi-target compiler with a JVM backend.
  The difference is structural, not cosmetic.
- The expensive part is **not writing a second instruction selector**. It is extracting a typed,
  target-neutral program representation; splitting semantic resolution from representation
  decisions; separating portable library APIs from host bindings; and redefining the API index as a
  source ABI plus a per-platform ABI.
- The current JVM coupling is concentrated enough to be extractable. The resolver, the type model,
  the standard library, the runtime, and the build orchestrator each need work, but the phase
  structure and documentation are a real foundation.
- Do not start with LLVM. Start by making the JVM backend a provider behind a stable core, then prove
  the seam with the cheapest useful second backend. Native code generation is the last step, not the
  first.

## 2. What "target" means

"Multi-platform" is used loosely. This document separates four concerns that are often conflated:

| Concern | Examples | What it decides |
| --- | --- | --- |
| **Platform** | JVM, Wasm/WASI, JS/TS, native (LLVM), CLR, BEAM | Runtime model, memory management, calling convention, host interfaces |
| **Code-generation provider** | JVM class-file emitter, Wasm emitter, LLVM IR emitter, JS emitter | How a target-neutral program becomes artifacts |
| **Deployment form** | JAR, GraalVM native image, native executable, `.wasm` plus JS glue, `.js` plus `.d.ts` | How artifacts are packaged and launched |
| **Host binding layer** | Java classpath, WASI imports, JS imports, C ABI, P/Invoke | How Zeron code calls foreign code and how foreign code calls Zeron |

A single platform can have more than one deployment form. GraalVM Native Image is the clearest
example: it compiles JVM bytecode ahead of time and preserves JVM semantics. It is a **packaging and
deployment mode for the JVM backend**, not an LLVM-style backend. "GraalVM" can also mean the Truffle
language framework, which is a different proposition entirely: a Truffle interpreter would be a new
execution engine, not a Zeron code generator.

There is also a naming collision to resolve. Zeron already uses `targets.<name>` in `zeron.toml` for
**application and test build targets**. This document uses **platform** for JVM/native/Wasm/JS and
recommends renaming the manifest concept or introducing a distinct `[platforms.<id>]` table before a
second backend exists.

## 3. Current architecture snapshot

The implemented pipeline is:

```text
scan/  ->  ast/  ->  analize/  ->  compile/
```

`ResolutionService` and `Resolver` own symbol registration, type checking, flow analysis, effects,
scoped/once checking, contracts, witnesses, and diagnostics. `CompilationService` owns one
`CompilationContext` across `resolve()` and `compile()`, and `Compiler` is a stateless facade.
`BytecodeEmitter` and its sibling emitters write Java class files through the JDK 25 Class-File API.
`domain/` contains type descriptors, symbol tables, the intrinsic and binding registries, and the
compiled-library index. `zeron.runtime` and `zeron.lang` contain Java classes that generated programs
link against.

What is healthy:

- The phase folders are clear, and the code map is maintained.
- The resolver is already split into focused modules rather than one giant pass.
- `TypeDescriptor` is a sealed, semantically meaningful type model. It is a reasonable seed for a
  target-neutral type universe.
- Diagnostics, lints, formatting, LSP features, and the library index are centralized rather than
  duplicated per phase.
- The standard library is written in Zeron source, not only as compiler intrinsics.
- The design documents and workstreams already record why most features exist.
- Code generation has started to separate concerns: declarations, nominal types, statements,
  expression flow, lambdas, runtime support, and signatures each have a module.

Those strengths matter. The problem is not that the codebase is disorganized. The problem is that
the organizing principle is "a compiler that emits Java bytecode", so JVM decisions appear in
places that a multi-platform compiler would need to keep neutral.

### 3.1 Evidence of the current shape

The following counts are from the current working tree and are intended as scale indicators, not
as permanent metrics.

| Area | Current evidence | Consequence |
| --- | --- | --- |
| Semantic type model | `TypeDescriptor` lives in `domain/` and exposes `toJavaClassDesc`, `toJavaWrapper`, and `toJavaResultClassDesc` | The shared type model depends on JVM layout |
| External bindings | `FunctionBindingRegistry` stores `ClassDesc`, `MethodTypeDesc`, and JVM-specific targets | Binding metadata is target-specific by construction |
| Java interop | `JavaClassPath`, `JavaTypeMapping`, `JavaGenericSignatureParser`, `JavaSamTarget`, `JavaCallTarget` all live in `domain/` | Host-specific discovery is in the shared domain |
| Parser | `Parser` constructs JVM external declarations and reports "External JVM functions..." diagnostics | Syntax and platform are coupled |
| Resolver | `ResolutionResult` carries `externalFunctionBindings`; `ResolutionContext` owns a `JavaClassPath` | Resolution cannot run without a JVM host model |
| Code generation | `BytecodeEmitter` is about 4,700 lines; `NominalTypeEmitter` about 2,300; `ExpressionFlowEmitter` about 2,000; `LambdaCompilationPlan` about 1,500 | Large emitters, direct AST-to-classfile lowering, no shared IR |
| Class-file commitment | Emitters use `ClassFile.JAVA_25_VERSION`, `invokedynamic`, `LambdaMetafactory`, `NestMembersAttribute`, and a `typeSwitch` bootstrap | Output is tied to a specific JVM class-file model |
| Runtime | `zeron.lang` has 4 Java classes and `zeron.runtime` has 20; `com.maruseron.zeron.runtime` has 29 | Generated programs need JVM runtime classes |
| Standard library | 129 `.zn` files, about 146 `external` declarations, 39 `import java.*` lines, and 105 lines mentioning `java.` | The nominal standard library is not portable |
| Library index | `ZeronLibraryIndex` is about 3,200 lines and serializes JVM owners and descriptors | Separate compilation is JVM-only |
| Build orchestration | `CompilationService` has 14 constructors/factories; `CompilationContext` is a large mutable per-compilation state holder; `Zeron` is about 1,150 lines with more than a dozen static mutable fields | Configuration, emission state, and CLI state are entangled |
| Launch path | `Zeron.runGeneratedClass` hard-codes a `java` executable and a JVM classpath | Running a program is a JVM operation |

## 4. Where the target-specificity actually lives

A multi-platform effort must move or duplicate each of these. They are listed in dependency order,
because the later layers are harder to fix while the earlier ones still leak.

### 4.1 The type model

`TypeDescriptor` is the right place to start but the wrong place to stop. It mixes two different
questions:

- **Source semantics:** `Int` is a 32-bit integer, `Long` is a 64-bit integer, `Float` is an IEEE
  double, `String` is a Unicode string, `Array<T>` is a fixed-size array, `Unit` is the unit value,
  `Nullable<T>` adds null, and `NominalDescriptor` names a source declaration.
- **Representation:** `Int` becomes JVM `int`, `Float` becomes JVM `double`, nullable primitives
  become wrapper classes, function types become generated SAM interfaces, and `Unit` sometimes
  becomes `void`.

The first question is portable language semantics. The second belongs in a backend. Today both live
in `domain/TypeDescriptor`, and `JavaTypeMapping` maps JDK class descriptors back into Zeron types.
That makes the shared model impossible to compile or test without JVM constants, and it means every
backend would inherit JVM-shaped decisions unless the model is split.

The split should preserve the source type hierarchy and introduce a target-side mapper:

```text
domain/TypeDescriptor          // source semantics only: no ClassDesc, no JVM names
platform/jvm/JvmTypeMapper      // TypeDescriptor -> ClassDesc / MethodTypeDesc
platform/wasm/WasmTypeMapper
platform/native/NativeLayout
```

The same rule applies to `isVoidResult`, `UnitAbi`, and function-shape naming. They are ABI policies,
not language semantics.

### 4.2 The parser and AST

Most of the parser is genuinely target-neutral: it produces syntax, declarations, expressions, and
source spans. The exception is the `external` surface. `external class` and `external fn` currently
name JVM classes and methods, and the parser builds descriptors and JVM binding metadata early.

A multi-target design has two options:

1. Keep `external` as a generic host-binding declaration and let the platform resolver interpret the
   target string. The parser records a host name and signature; the JVM platform resolves it against
   class files and the Wasm platform resolves it against an import module.
2. Require host bindings to live in platform modules with a target-qualified syntax and keep
   `external` out of ordinary portable code.

The second option is cleaner but more disruptive. The first is a reasonable migration step, provided
the parser stops calling JVM-specific mapping code directly and the resolved binding moves out of
the AST.

### 4.3 The resolver

Resolution is semantically target-neutral in principle, but three things make it JVM-bound in
practice:

- `ResolutionService` accepts `javaClassPathRoots` and constructs a `JavaClassPath`.
- `ResolutionResult` includes `externalFunctionBindings`, which are JVM call targets.
- `DeclarationRegistry`, `MemberInteropResolver`, `JavaSamResolver`, `ImportResolver`, and
  `ResolutionContext` consult Java class-file metadata to answer questions about imported types,
  methods, fields, generics, and SAM conversions.

This is not a small cleanup. Java interop is a real language feature, and a multi-platform Zeron
still needs a first-class host-interop story. The fix is not to delete it. The fix is to make it a
**platform binding service** that the resolver calls through an interface:

```text
HostModel
  findType(qualifiedName)
  findMember(owner, name, signature)
  resolveCall(target)
  resolveSam(target)
  mapHostType(hostType)
```

The JVM implementation reads class files from the configured classpath. A Wasm implementation reads
an import manifest. A JS implementation reads a `.d.ts` or module descriptor. The resolver keeps
source-level decisions; the platform supplies host facts.

### 4.4 Code generation

This is the largest single change. The compiler currently lowers AST nodes directly into class-file
instructions. There is no target-neutral intermediate representation to share between backends, and
no stable contract between resolution and emission beyond the mutable AST plus resolver side tables.

That direct approach has advantages: it is simple to inspect, it keeps source and bytecode close,
and it has allowed a lot of JVM-specific behavior to be implemented quickly. It is also the reason a
second backend would have to re-read AST nodes, resolver maps, symbol tables, type descriptors, and
emission plans, then reimplement decisions such as:

- lambda capture layout and function-shape interfaces;
- pattern-match compilation and type tests;
- default arguments, named constructors, and property access;
- string templates and comprehension lowering;
- resource-block acquisition and disposal;
- effect raising and handling;
- `Unit`/`Never` result conventions;
- array and numeric conversions;
- contract evidence and witness dispatch;
- checked-exception mapping;
- serialization and runtime support generation.

A target-neutral IR is the only way to avoid duplicating those decisions per backend.

### 4.5 The runtime and standard library

The runtime is a set of Java classes copied into the output directory on demand. The standard
library is Zeron source, but many of its modules import `java.*` types or declare `external` members
that resolve to Java classes. Some of those are platform modules (`com.maruseron.zeron.runtime.*`),
but many are in nominally portable packages such as `zeron.io`, `zeron.fs`, `zeron.time`,
`zeron.math`, `zeron.numeric`, and `zeron.process`.

A second backend cannot reuse this library as-is. It needs at least:

- a portable core: collections, `Option`, `Result`, contracts, numeric evidence, iteration protocols,
  ranges, equality and hashing;
- a platform capability layer: console, files, clock, random, threads, network, process, regex, JSON,
  XML, TOML, HTTP, buffering;
- a per-platform implementation of each capability;
- a way for portable code to request a capability without naming a host class.

This is where most of the long-term maintenance cost of multi-platform support lives. A backend is a
finite project; a second standard library is a permanent one.

### 4.6 The API index and separate compilation

`ZeronLibraryIndex` records public source signatures, generated JVM owners, initialization owners,
JVM method descriptors, immutability facts, and other metadata. It is a successful design for JVM
separate compilation. It is not a multi-platform ABI, because it assumes a single answer to "what is
the runtime representation of this declaration?"

A multi-platform library index needs two layers:

- **Source API:** names, types, effect rows, scoped/once flags, admissibility markers, contracts,
  facts, and version constraints. This is platform-neutral.
- **Platform ABI:** per-platform symbol names, calling conventions, runtime requirements, generated
  owners, and artifact hashes. This is platform-specific.

The same source library should be publishable for several platforms. A consumer must reject a library
that lacks the selected platform's ABI section rather than silently trying to link JVM descriptors
into a Wasm module.

### 4.7 The build orchestrator

`CompilationService` exposes fourteen construction entry points for combinations of units,
libraries, bundled sources, classpath roots, bindings, output directories, and options.
`CompilationContext` holds resolution output, lambda plans, initialization plans, the class-file
builder, source paths, type state, local-slot state, loop labels, active resource scopes, and
iterator scopes. `Zeron` mixes CLI parsing, project discovery, manifest handling, standard-library
resolution, compilation, test running, REPL, diagnostics, and Java process launching, with static
mutable state for warnings and error flags.

For a single-threaded CLI this is workable. For multi-platform builds it becomes a structural
problem:

- two platforms cannot share one front end cleanly if the front end mutates global state;
- a library embedder cannot run two compilations in one process without interference;
- a backend cannot be tested without constructing the entire CLI-shaped context;
- target-specific output paths and launch behavior are not represented as data.

## 5. Cohesion and coupling review

This section states the problems directly. They are consequences of a JVM-first design, not evidence
that the current design is careless.

### 5.1 The shared domain depends on the JVM

**Severity: high.** `domain/` is supposed to hold the semantic model shared by resolution and
compilation. It imports `java.lang.constant` and contains Java class-file readers, Java generic
signature parsing, Java type mapping, and JVM binding targets. That inverts the desired dependency
direction: the platform-neutral core depends on a platform.

Consequences:

- A backend cannot reuse the domain without inheriting JVM constants.
- Source type equality and API identity risk being defined in terms of JVM descriptors.
- Tests for semantic behavior need JVM class metadata even when testing a portable rule.
- A second backend has no clean package boundary to target.

### 5.2 Phase boundaries are blurred by mutable AST annotations

**Severity: high.** The parser constructs descriptors, the resolver mutates AST nodes with resolved
descriptors and binding decisions, and the emitter reads both the AST and resolver side tables. The
"resolved program" is not an explicit value with a stable contract; it is the AST plus whatever the
resolver attached to it.

Consequences:

- A new backend must know which side tables to read and which AST fields are authoritative.
- Optimizations or lowerings cannot be shared through a stable interface.
- Reusing the front end for an interpreter, a formatter, an LSP, or a second backend requires
  understanding compiler-internal mutation.
- Incremental compilation and caching are harder because the program representation is not
  serializable as a self-contained unit.

### 5.3 Code generation is a single-target monolith

**Severity: high.** The emitters are large, direct, and JVM-specific. Their internal organization is
reasonable, but there is no seam where a second backend could plug in. The class-file API, JVM
version, `invokedynamic`, nest members, SAM shapes, and runtime class copying are all decided inside
the emission phase.

Consequences:

- A second backend either forks the compiler or duplicates a large amount of lowering logic.
- The JVM-specific and target-neutral parts cannot be tested separately.
- Performance work on one backend cannot be expressed as a shared IR optimization.
- The compiler cannot cross-compile; it can only emit for the JVM it is running on.

### 5.4 The standard library is not layered

**Severity: high.** Portable-looking modules import Java types. `external` declarations are a general
escape hatch rather than a platform-module boundary. There is no capability model that says "this
program needs files, threads, and a clock" and no way for a platform to declare which capabilities it
provides.

Consequences:

- Every new platform needs a parallel standard library, not just a runtime shim.
- Source-level portability is not testable; a module may compile on the JVM and be impossible on
  Wasm.
- Host interop leaks into user code, so a program that uses `java.io.File` is not a portable Zeron
  program even if the rest of its logic is.

### 5.5 The API index conflates source API and platform ABI

**Severity: high.** The index is a strong JVM design, but it bakes JVM owners and descriptors into
the library identity. A second platform cannot consume the same library without a separate ABI
section, and the current schema has no place to put one.

Consequences:

- Cross-platform library publishing is undefined.
- A consumer cannot tell whether a library is portable, JVM-only, or available for several platforms.
- Schema evolution will mix source-API changes with platform-ABI changes.

### 5.6 Build orchestration has too many responsibilities

**Severity: medium-high.** `Zeron` owns too many responsibilities and uses static mutable state.
`CompilationService` has an overload for every combination of configuration. `CompilationContext`
mixes target-neutral planning with JVM emission state.

Consequences:

- Parallel builds and multi-target builds share mutable process state.
- Embedding the compiler in an IDE, build server, or another language tool is awkward.
- Configuration changes require new overloads instead of a request object.
- Backend tests must construct the whole compiler world.

### 5.7 The parser knows about the JVM

**Severity: medium.** `external class` and `external fn` are parsed as JVM declarations, with JVM
diagnostics and descriptor construction. This is a small amount of code but a significant
architectural signal: syntax is not target-neutral.

Consequences:

- A second platform must either reuse the JVM-shaped `external` syntax or add a parallel syntax.
- Parse-time diagnostics mention the JVM even when the rest of the parser is portable.
- Host bindings cannot be validated against the selected platform until much later.

### 5.8 Naming and configuration collisions

**Severity: low, but easy to fix now.** `targets.<name>` already means an application/test build
target. A multi-platform design would naturally call JVM/native/Wasm a "target" too. `[platform]`
currently contains only `stdlib`, and `[dependencies]` contains `java-classpath`, `java-build-sources`, and `java-sources`.

Consequences:

- User documentation and configuration become ambiguous.
- A future `--target` flag would collide with the existing positional build target.
- A platform profile cannot be selected per build target without a new configuration shape.

## 6. Design goals and non-goals

### Goals

- Keep the source language and its semantics platform-independent.
- Make the front end run once and produce a stable typed program.
- Let several code-generation providers consume the same program.
- Make platform capabilities explicit, so an unsupported feature is a compile-time diagnostic.
- Preserve JVM interop as a first-class feature of the JVM platform, not of the language core.
- Keep separate compilation working per platform, with a source API shared across platforms.
- Make the compiler embeddable, testable, and parallel-safe.
- Avoid a rewrite: introduce seams incrementally with the JVM as the reference implementation.

### Non-goals

- A single universal runtime or a lowest-common-denominator standard library.
- A fully formalized target-description language in the first slice.
- A plugin marketplace or third-party codegen loaded from project dependencies.
- Replacing the JVM backend or changing its output as part of the architecture work.
- Achieving identical performance across platforms.
- Supporting every Zeron feature on every platform immediately. Unsupported features should fail
  clearly, not silently diverge.
- A proof assistant or verifier backend; this is code generation, not verification.

## 7. Target architecture

The proposed shape has four boundaries:

```text
CLI / project / tests / LSP / REPL
                |
         CompilerSession
                |
   scan -> parse -> resolve
                |
        TypedProgram (TIR)
                |
     target-neutral lowering
                |
         CoreProgram (CIR)
                |
        PlatformRegistry
        /       |        \
 JvmProvider  JsProvider  WasmProvider  NativeProvider
        |       |        |        |
   artifacts  artifacts artifacts artifacts
        |
 per-platform runtime + bindings
```

The dependency rule is the important part:

- `frontend` and `ir` must not import any `platform.*` package.
- `platform.jvm`, `platform.wasm`, and `platform.native` may import `ir` and `domain`.
- `runtime.jvm`, `runtime.wasm`, and so on contain the platform runtime and bindings.
- `cli` and `project` orchestrate; they do not decide representation.
- `domain` contains source semantics, symbols, and facts, but no host descriptors.

## 8. The program representations

A single IR is not enough. The compiler needs at least two explicit levels.

### 8.1 Typed program (TIR)

TIR is the resolved source program. It is close to the language and remains useful for diagnostics,
tooling, and source maps.

It should contain:

- compilation units, declarations, and source spans;
- resolved symbols and nominal types;
- resolved function signatures, including effects, scoped/once flags, and admissibility markers;
- contract requirements, witnesses, and default methods;
- constant values and literal types;
- pattern and exhaustiveness results;
- local variable and flow facts needed for debug information;
- platform requirements inferred from the program (for example: continuations, threads, host IO).

TIR does **not** contain JVM owners, class descriptors, local slot indices, or stack shapes.

### 8.2 Core program (CIR)

CIR is the shared lowering target. It is still typed but closer to execution. It makes evaluation
order, temporaries, control flow, closures, effects, resource scopes, and pattern decisions explicit.

It should contain:

- functions with explicit parameters and results;
- basic blocks or structured control flow;
- calls with a target-neutral call kind (static, instance, interface, closure, host);
- field and property access;
- construction and allocation;
- closures with explicit capture lists;
- pattern decision trees;
- resource scopes with acquisition and disposal;
- effect raise and handle nodes;
- type tests and casts;
- null checks;
- array and string operations;
- constants and primitive operations;
- source locations and debug metadata.

CIR should not decide:

- whether exceptions, result values, or handler stacks implement effects;
- whether closures are classes, function pointers, or `funcref`;
- whether generics are erased or monomorphized;
- whether `Int` is boxed, unboxed, or represented as a JS number;
- whether `Unit` is a singleton, `void`, or an empty tuple;
- whether resource cleanup uses `finally`, `defer`, destructors, or explicit calls;
- whether continuations use Loom, a state machine, stack switching, or are rejected.

Those are backend decisions, guided by platform capabilities.

### 8.3 What is lowered where

| Source construct | Target-neutral lowering | Backend decision |
| --- | --- | --- |
| Lambda / function value | Closure creation, capture list, call node | SAM interface, class, function pointer, `funcref` |
| Pattern match | Decision tree, type tests, binding extraction | `switch`, `if` chain, `br_table`, dispatch table |
| `for` / comprehension | Iterator protocol, pipeline operators | Iterator object, loop, stream, array traversal |
| Default arguments | Wrapper or call-site expansion | Wrapper method, default parameter, call-site default |
| Named constructor | Construction node plus initialization | Constructor, factory, literal |
| Property access | Getter/setter call | Method, field, accessor |
| String template | Concatenation or builder node | `StringBuilder`, template literal, rope |
| Resource block | `scope` node with acquire/dispose | `try`/`finally`, `defer`, destructor, explicit calls |
| Raised effect | `raise` / `handle` nodes | Native exception, result propagation, handler stack |
| Continuation | `suspend` / `resume` nodes | Loom, state machine, stack switching, rejection |
| Generic call | Type arguments plus evidence | Erasure plus dictionaries, monomorphization, reification |
| `scoped` / `once` | Already checked; keep debug metadata | Erased |
| `Unit` result | `Unit` value or no-value node | Singleton, `void`, empty tuple |
| Numeric literal | Source type plus value | Primitive width, boxed value, BigInt, JS number |

The design rule is: **lower enough to remove surface syntax, but not so much that the backend loses
a semantic choice.** A backend that cannot support a construct should reject it with a capability
diagnostic, not discover the problem halfway through emission.

## 9. The code-generation provider

The provider is the only component that knows how to turn CIR into artifacts.

### 9.1 Illustrative contract

```java
interface CodegenProvider {
    String id();
    PlatformProfile profile();
    CodegenResult emit(CoreProgram program, EmitOptions options);
}

record PlatformProfile(
        String id,
        String version,
        int abiVersion,
        Set<ArtifactKind> artifactKinds,
        Set<Capability> capabilities,
        Set<String> toolchainCommands) {}

record CodegenResult(
        List<Artifact> artifacts,
        Optional<LaunchDescriptor> launch,
        List<Diagnostic> diagnostics,
        PlatformAbi abi) {}
```

The exact Java shape is not the point. The boundaries are:

- The provider receives a **complete** core program and a platform profile; it does not read the
  filesystem for source or the resolver's side tables.
- The provider returns **artifacts and metadata**, not side effects. The compiler owns output paths,
  cleanup, and publishing.
- The provider can declare required toolchain commands (for example `wasm-opt`, `clang`, `node`) but
  cannot assume they exist.
- The provider cannot silently drop a capability. If the program requires continuations and the
  platform does not provide them, emission fails with a target-specific diagnostic.

### 9.2 Capabilities

A capability is a semantic facility the program may require and the platform may provide:

| Capability | Examples of platform variation |
| --- | --- |
| Garbage collection | Tracing GC, reference counting, arena, none |
| Exceptions | Native exceptions, result values, unwinding, no exceptions |
| Continuations | Loom, state machine, stack switching, unavailable |
| Threads | OS threads, green threads, single-threaded event loop, workers |
| Tail calls | Guaranteed, optimized, unavailable |
| Host FFI | JNI, C ABI, WASI imports, JS imports, P/Invoke |
| Reflection | Full, metadata-only, none |
| Dynamic loading | Classes, modules, shared libraries, none |
| Unicode strings | Native strings, UTF-8 bytes, UTF-16, JS strings |
| Arbitrary precision | Library-backed, intrinsic, unavailable |

Requirements are inferred from the program and the selected standard-library modules. A platform
profile is matched against them before emission. This is better than target-name conditionals in
source code, because it keeps the language portable and makes unsupported combinations explicit.

### 9.3 Discovery, trust, and isolation

The first provider set should be built in, not loaded from project dependencies. A code-generation
provider executes inside the compiler process or invokes toolchains; treating it as an untrusted
plugin from a package registry is a supply-chain risk.

Recommended evolution:

1. Built-in providers selected by `id` from `[platforms.<id>]`.
2. Optional installation-provided providers discovered through `ServiceLoader` or a toolchain
   directory, with a version and signature check.
3. External providers running as subprocesses over a versioned protocol, only if third-party
   backends become a real requirement.

The compiler must record the provider id, version, ABI version, and toolchain versions in build
metadata. Reproducibility depends on it.

### 9.4 Caching and determinism

A provider should be a deterministic function of:

- the CIR hash;
- the platform id and version;
- the provider version;
- the ABI version;
- the emission options;
- the runtime and binding versions.

The compiler can cache artifacts by that key. Providers that cannot guarantee determinism should say
so and be excluded from caching. Native toolchains often introduce timestamps or absolute paths;
the provider is responsible for normalizing them.

## 10. Standard library and runtime layering

The standard library should be split by **portability**, not by target name.

| Layer | Contents | Portable? |
| --- | --- | --- |
| Core language runtime | `Unit`, `Option`, `Result`, collections, ranges, iteration, equality, hashing, numeric evidence, contracts | Yes |
| Capability interfaces | Console, files, clock, random, threads, network, process, regex, text encoding | Yes, as Zeron contracts |
| Platform implementations | JVM `java.nio`, Wasm WASI, JS `node:fs`, native POSIX | No |
| Host bindings | `external` declarations for a specific platform | No |
| Toolchain support | Test records, build metadata, launcher glue | Partly |

The current standard library should be reorganized into these layers. A module such as `zeron.io`
should depend on a capability contract, not on `java.io`. The JVM module supplies the capability
implementation.

Two implementation strategies are possible:

- **Thin intrinsics plus portable code.** Keep most algorithms in Zeron and expose a small set of
  platform primitives (allocate, read, write, clock, spawn). This is the best long-term shape.
- **Native library modules.** Implement each capability directly in the platform language (Java, JS,
  Rust/C for native, and so on), and bind to it. This is faster to build for a new platform but
  duplicates more behavior and risks semantic drift.

A mixed approach is likely: performance-sensitive primitives are native; data structures,
formatting, protocol logic, and most of the standard library stay in Zeron.

## 11. Library index and separate compilation

The API index should become a container with two sections:

```text
LibraryIndex
  SourceApi
    declarations, types, effects, scoped/once, admissibility, contracts, facts
  PlatformAbi[platformId]
    symbols, owners, descriptors, calling conventions, runtime requirements
```

Rules:

- A source API is platform-neutral and versioned by `STANDARD_LIBRARY_API_VERSION`.
- Each platform ABI has its own platform-ABI version and provider version.
- A consumer selects a platform and requires a matching ABI section.
- A library that is JVM-only is published with a JVM ABI section and no Wasm/native section. That is
  a valid library, not an incomplete one.
- Cross-platform libraries publish several ABI sections.
- `API_INDEX_SCHEMA_VERSION` bumps when the container shape changes; platform ABI versions bump when
  a platform's symbol or calling-convention rules change.

This preserves the current separate-compilation guarantee while making its platform assumption
explicit.

## 12. Candidate platforms

The following is a fit review, not a commitment. "Cost" here means engineering scope, not a
schedule estimate.

| Platform | What it offers | Main blockers | Fit |
| --- | --- | --- | --- |
| **JVM** | Mature GC, exceptions, threads, dynamic dispatch, class files, Java interop, existing backend | None for the current language; it is the reference | Reference backend |
| **GraalVM Native Image** | AOT native executable with JVM semantics, closed-world analysis | Build-time cost, reflection/resource configuration, dynamic loading restrictions, continuation support caveats | Best first "native deployment" experiment; not a new backend |
| **LLVM native** | Full control, predictable performance, embedded targets, C ABI | GC strategy, exceptions, continuations, runtime, cross-compilation, toolchain packaging, FFI | Strategic long-term target; highest cost |
| **WasmGC + WASI** | Portable sandbox, browser and edge deployment, GC proposal, structured control flow | Exceptions, threads, stack switching, WASI coverage, toolchain maturity, JS glue | Strong portable target; proposal-dependent feature set |
| **JS/TS** | Fastest path to a running second backend, huge ecosystem, GC, exceptions, modules | Numeric semantics, 64-bit integers, threads, tail calls, async/continuation mismatch, generated-code quality | Best first proof of the provider seam |
| **CLR / .NET** | Managed runtime, reified generics, value types, exceptions, async, P/Invoke | New runtime and ABI, ecosystem-specific tooling, large standard-library effort | Good if .NET access is a product goal |
| **BEAM** | Lightweight processes, fault isolation, immutable data | No shared mutable state, different numeric/performance model, awkward FFI | Poor general fit |

### 12.1 A sensible order

1. **JVM remains the reference backend.** It defines the behavior every other backend must match.
2. **GraalVM Native Image is a deployment experiment, not a new backend.** It can validate native
   distribution and closed-world constraints without building an LLVM pipeline.
3. **JS/TS is the cheapest way to prove the provider seam.** It exercises closures, exceptions,
   modules, GC, and host bindings, and it can reuse a small runtime. Its semantic mismatches are
   real but tractable for a proof.
4. **WasmGC/WASI is the strategic portable target.** It is a better long-term answer for browser,
   edge, and sandboxed server deployment than JS, but it needs a more careful runtime and
   capability model.
5. **LLVM native comes last.** It should be justified by a concrete requirement for native
   performance, embedded deployment, or C ABI integration, not by the desire to "have a native
   backend."

## 13. Migration path

The migration should be incremental and should keep the JVM output stable at every step.

### Stage 0: Contain JVM specifics

- Move JVM type mapping out of `TypeDescriptor` into a JVM platform package.
- Move `JavaClassPath`, `JavaTypeMapping`, `JavaGenericSignatureParser`, `JavaCallTarget`,
  `JavaSamTarget`, and JVM binding targets out of `domain/`.
- Introduce a `HostModel` interface so resolution calls platform-neutral host queries.
- Keep `external` syntax for now, but make its target interpretation a platform concern.
- Do not change generated bytecode.

### Stage 1: Make the compiler a session

- Replace `Zeron`'s static warning/error state with a `CompilerSession` or `DiagnosticSink`.
- Replace the `CompilationService` overload set with a `CompilationRequest`.
- Split `CompilationContext` into a resolution output, a lowering context, and a backend context.
- Return artifacts and launch descriptors instead of writing `dist/` as an implicit side effect.
- No behavior change, but parallel and multi-target builds become possible.

### Stage 2: Introduce TIR

- Build a typed program from resolution results instead of letting the backend read AST side tables.
- Keep the AST for source maps, formatting, and diagnostics.
- Make the JVM backend consume TIR and compare its output against the current bytecode on the full
  test suite.
- Stop if bytecode equivalence cannot be demonstrated; the TIR is not yet a faithful contract.

### Stage 3: Introduce CIR and shared lowerings

- Lower lambdas, patterns, comprehensions, resources, effects, and generics progressively.
- Keep high-level nodes where a backend needs a choice.
- Add target-neutral IR tests and golden IR snapshots.
- The JVM backend becomes a CIR consumer, not an AST walker.

### Stage 4: Extract the provider

- Define `CodegenProvider`, `PlatformProfile`, `CodegenResult`, and the artifact model.
- Wrap the existing JVM emitter as `JvmCodegenProvider`.
- Move runtime support emission and class-file writing behind the provider.
- Keep the JVM provider built in and selected by default.

### Stage 5: Prove a second backend

- Choose JS/TS or WasmGC for the first proof, depending on whether ecosystem reach or sandboxed
  portability is the more valuable learning.
- Implement the runtime and binding layer for that platform.
- Run the shared conformance suite and a differential execution suite against the JVM.
- Do not declare the platform supported until the suite passes.

### Stage 6: Split the standard library

- Extract portable core modules from platform modules.
- Replace `import java.*` in portable modules with capability contracts.
- Publish platform modules for each supported platform.
- Add capability diagnostics and a platform-support matrix.

### Stage 7: Add native and Wasm as first-class platforms

- Package toolchains and runtime libraries.
- Add cross-compilation and reproducible-build metadata.
- Define the support policy for each platform and feature.

### Decision gates

- If TIR extraction cannot reproduce current JVM behavior, stop and fix the representation before
  adding providers.
- If the standard library cannot be layered without breaking existing programs, the platform story
  is not ready.
- If the second backend cannot pass the shared conformance suite, do not claim support.
- If native toolchain packaging dominates the maintenance budget, keep GraalVM Native Image as the
  native deployment path and defer LLVM.

### 13.1 What is worth doing without a second backend

The stages above assume a multi-platform goal. That goal may stay unfulfilled for a long time, so the
three central changes—JVM containment, TIR, and CIR—should be judged separately. They do not have the
same payoff profile when no second platform ships.

| Change | Standalone payoff | Risk if deferred | Risk if done speculatively |
| --- | --- | --- | --- |
| Contain JVM coupling in `platform.jvm` | Testability, embedding, parallel builds, a boundary that stops new leaks | Every new feature deepens the coupling | Low: mostly relocation plus one honest interface |
| Thin provider seam (`HostModel`, `CodegenProvider`, artifact model, split API index) | Cheaper future work, clearer ownership, a real source-level ABI | Provider assumptions harden into the core | Low-medium: an interface with one implementor can encode the wrong seam |
| TIR (explicit typed program) | Tooling, incremental compilation, caching, an interpreter, a stable front-end contract | The AST-plus-side-tables debt keeps growing | Medium-high: large rewrite with no functional change |
| CIR (shared core IR) | Almost none for JVM-only users | The direct AST-to-classfile path stays | High: adds a representation and lowering pass with no second consumer to validate them |

**Do now.** Extract `platform.jvm` and define the thin seam: `HostModel`, `CodegenProvider`,
`PlatformProfile`, the artifact and launch model, and a source API plus per-platform ABI split in the
index. Keep `JvmCodegenProvider` walking the AST internally for as long as it is the only provider.
Give the seam a second consumer cheaply—a test-only or in-memory `HostModel` and a fake provider that
inspects the program without emitting—so the abstraction is validated by more than one caller.

**Do when a non-platform consumer appears.** Introduce TIR as an explicit resolution result, without
making it a big-bang rewrite, when LSP features, incremental compilation, caching, an interpreter, or
embedding need a stable front-end contract. Justify it as tooling infrastructure, not as
multi-platform preparation.

**Defer until a real consumer exists.** CIR's value is almost entirely option value on a future
backend. Built before that backend, it risks being either too high-level (each backend redoes
lowering) or too low-level (it re-encodes JVM decisions and the second backend fights it), and it
adds a second representation, golden-IR tests, and dual maintenance. Let the first real consumer—a
backend, an interpreter, or an optimizer—shape the IR.

**Gate portability without a backend.** A lint or CI check that portable standard-library packages
contain no `java.*` references, plus a fixture that must compile against the portable subset only,
gives real signal that a package is platform-neutral. Without such a gate, "target-neutral" is a
belief: the compiler pays the cost of the abstraction and gets none of the validation.

The failure mode to avoid is treating "we might add a backend" as sufficient reason to build the most
expensive and least reversible part of the work. The cheap, reversible pieces preserve the option;
the speculative IR spends it.

## 14. Testing and conformance

Multi-platform support multiplies the test matrix. The compiler should have one semantic test suite
and several platform-specific artifact suites.

| Layer | What to test |
| --- | --- |
| Front end | Scanner, parser, resolver, flow, effects, scoped/once, contracts, diagnostics |
| TIR | Resolution output is complete, stable, and source-located |
| CIR | Lowering preserves evaluation order, effects, cleanup, and pattern semantics |
| Provider contract | Artifacts, launch descriptors, ABI metadata, deterministic output |
| Per-platform artifacts | Golden files, symbol names, runtime linkage, packaging |
| Differential execution | Same program, same observable output on each supported platform |
| Negative capability tests | Unsupported features fail with the intended diagnostic |
| Library ABI | Cross-platform publish, consume, reject, and version mismatch |
| Performance | Smoke benchmarks per platform, not cross-platform equality |

The shared semantic suite must not depend on JVM class files, Java fixtures, or `dist/` layout. The
JVM-specific suite remains valuable, but it becomes one platform suite among several.

## 15. Risks

- **Scope explosion.** Every additional platform adds a runtime, a standard library, a binding layer,
  a toolchain, a test matrix, and a support policy.
- **Semantic drift.** Numeric widths, Unicode, null, exceptions, evaluation order, and resource
  cleanup can diverge silently. The conformance suite is the only defense.
- **GC and memory model.** A native backend needs a GC strategy; a Wasm backend needs the GC
  proposal; a JS backend inherits a different object model. Reference identity and finalization
  behavior may differ.
- **Continuations and effects.** These are the hardest features to port. A platform without stack
  switching may need a state-machine transform or may reject the feature.
- **Host interop fragmentation.** Java interop is excellent on the JVM and irrelevant elsewhere.
  Portable code must not depend on it, and platform code must be allowed to.
- **Standard-library fragmentation.** Two implementations of the same collection or parser can drift.
  Prefer portable Zeron code with thin platform primitives.
- **API index complexity.** Two-layer indexes and per-platform ABI sections increase schema and
  compatibility work.
- **Provider trust.** A provider can emit arbitrary files or invoke toolchains. Keep providers
  built-in or installation-trusted until there is a strong reason otherwise.
- **Build reproducibility.** Native toolchains, timestamps, absolute paths, and solver/tool versions
  can make outputs non-deterministic.
- **Performance cliffs.** A straightforward JS or Wasm backend may be much slower than the JVM.
  Support claims should be based on measured behavior, not on language-level equivalence.
- **Maintenance bandwidth.** A multi-platform compiler is a multi-runtime project. It should be
  attempted only if the product goal justifies the permanent cost.

## 16. Open questions

- Is multi-platform support a product requirement, a research exploration, or a hedge against JVM
  dependency? The answer changes the acceptable cost.
- Which platform is the first supported non-JVM target, and what is the success criterion: language
  conformance, ecosystem access, startup time, binary size, or sandboxing?
- Should `external` declarations be target-qualified, or should host bindings live only in platform
  modules?
- Should the language expose platform conditional compilation? If so, how does it interact with
  separate compilation and the API index?
- Is the source numeric model fixed at 32-bit `Int` and 64-bit `Long` on every platform, or may a
  platform document different overflow behavior?
- How should `Float` NaN, signed zero, and rounding be specified across platforms?
- Should generics be uniformly erased, monomorphized per backend, or chosen per platform?
- Which IR level owns effect lowering: CIR or the backend? Which owns continuations?
- Beyond multi-platform support, which consumers—LSP, incremental builds, an interpreter, embedding—
  would justify TIR, and do they need a full typed program or only an explicit resolution result?
- Is GraalVM Native Image an officially supported deployment form before any LLVM backend exists?
- Should the core standard library be distributed as source, as a per-platform compiled library, or
  both?
- How are platform capabilities declared and versioned: a fixed enum, a registry, or a small
  description language?
- Should a provider run in-process or as a subprocess? What is the trust boundary for toolchains?
- How are target-specific diagnostics presented without leaking platform names into portable code?
- Should `[targets.<name>]` be renamed before a platform concept is introduced?
- What is the minimum conformance suite that justifies calling a platform "supported"?

## 17. Recommendation in one paragraph

Treat the current compiler as the JVM reference backend of a future multi-platform compiler, but stage
the investment. Do the cheap, reversible part first: move JVM type mapping and host discovery behind
a platform boundary, define the provider and artifact model, and split the API index into a source
API and per-platform ABI sections—while the JVM provider still walks the AST. Add an explicit typed
program only when tooling, incremental compilation, or embedding needs it, and add a core IR only when
a real second consumer—a backend, an interpreter, or an optimizer—can validate its shape. Layer the
standard library into portable core and per-platform capabilities, and keep the JVM output stable
throughout. Prove the provider seam with a low-cost second backend before attempting native code
generation. GraalVM Native Image is the cheapest way to validate native packaging; JS/TS is the
cheapest way to validate the provider contract; WasmGC/WASI is the strategic portable target; LLVM is
justified only by a concrete native-performance, embedded, or C-ABI requirement. The backend is the
visible part, but the real project is the semantic core, the runtime, and the standard library.

## 18. References

- [NAVIGATION.md](../../NAVIGATION.md) — compiler pipeline and repository map.
- [design-document-03](design-document-03_lambda-lowering.md) — current lambda lowering and generated
  function shapes.
- [design-document-11](design-document-11_compilation-libraries-and-host-integration.md) — project
  compilation, libraries, API index, and Java host integration.
- [design-document-12](design-document-12_intrinsics-and-external-bindings.md) — intrinsics and
  external declarations.
- [design-document-13](design-document-13_typed-raised-effects.md) — raised effects and their runtime
  representation.
- [design-document-21](design-document-21_suspendable-effects-and-one-shot-continuations.md) —
  continuations, generators, and one-shot lifecycles.
- [design-document-22](design-document-22_scoped-and-affine-resources.md) — `scoped`, `once`, and
  `borrow` as source-level attributes.
- [design-document-23](design-document-23_container-admissibility-and-one-shot-collections.md) —
  container admissibility and one-shot collections.
- [ZEP-0012](../zeps/ZEP-0012.md) — artifact and API versioning.
- [ZEP-0172](../zeps/ZEP-0172.md) — portable compiler-managed continuation backend.
- [guide 23](../../guide/23-java-interoperability.md) — user-facing Java interoperability.

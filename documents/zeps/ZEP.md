# Zeron Enhancement Proposals

This file tracks ZEPs in numerical order, including proposal status and published release state.
Current planning is recorded in the [workstream index](../workstreams/README.md), and release-scoped
candidates in the active [release plan](../releases/current.md), not in future version labels. See
[ZEP-0000](./ZEP-0000.md) for the proposal process,
[ZEP-0001](./ZEP-0001.md) for the template, [ZEP-0176](./ZEP-0176.md) for workstream planning, and
[ZEP-0179](./ZEP-0179.md) for release plans.

Release states are defined in ZEP-0000. `Shipped` identifies a published release. `Unscheduled`
means no published release contains the ZEP, including parts that are still being designed or
implemented. `Deferred` and `Not applicable` record dispositions. `Candidate` and `Planned` are
retired; do not assign a future version here. Workstream membership, part status, and dependencies
are recorded in `documents/workstreams/`.

A `Deferred` proposal has no approved design or implementation work. A `Deferred` release state
means the proposal was considered and intentionally excluded from current planning. Both are
recorded for [ZEP-0121](./ZEP-0121.md): it is not unscheduled work that can enter a release without
reopening the design. `Implemented` records the accepted design that landed; follow-up scope owned
by other proposals does not keep the original row `Accepted` after its release row is `Shipped`
(see [ZEP-0068](./ZEP-0068.md)).

| Number | Name | Proposal status | Release state | Release reference |
| ------ | ---- | --------------- | ------------- | -------------------------- |
| [ZEP-0000](./ZEP-0000.md) | Zeron Enhancement Proposal Process | Accepted | Not applicable | — |
| [ZEP-0001](./ZEP-0001.md) | ZEP Template | Accepted | Not applicable | — |
| [ZEP-0002](./ZEP-0002.md) | Explicit Shared Mutable State in Lambdas | Implemented | Shipped | 0.3.0 |
| [ZEP-0003](./ZEP-0003.md) | Constraint-Aware Let-Bound Lambda Generalization | Implemented | Shipped | 0.4.0 |
| [ZEP-0004](./ZEP-0004.md) | Complete Generic Witness Overlap Checking | Implemented | Shipped | 0.2.0 |
| [ZEP-0005](./ZEP-0005.md) | Generic Effect Payloads with Closed Applied Identity | Implemented | Shipped | 0.7.0 |
| [ZEP-0006](./ZEP-0006.md) | First-Class Reusable Typed-Effect Handlers | Superseded | Unscheduled | — |
| [ZEP-0007](./ZEP-0007.md) | Resumable Algebraic Effects Exploration | Superseded | Unscheduled | — |
| [ZEP-0008](./ZEP-0008.md) | Explicit Contract Derivation | Implemented | Shipped | 0.3.0 |
| [ZEP-0009](./ZEP-0009.md) | Public Member Discovery API | Implemented | Shipped | 0.3.0 |
| [ZEP-0010](./ZEP-0010.md) | Generic Admissibility Markers | Superseded | Shipped | 0.5.0 |
| [ZEP-0011](./ZEP-0011.md) | Standard Library Phase 1: I/O, Environment, and Time | Implemented | Shipped | 0.3.0 |
| [ZEP-0012](./ZEP-0012.md) | Pre-1.0 and Major-Series Versioning | Accepted | Not applicable | — |
| [ZEP-0013](./ZEP-0013.md) | Effect Subtyping and the Top Effect Type | Implemented | Shipped | 0.7.0 |
| [ZEP-0014](./ZEP-0014.md) | Stable Generic Type Admissibility | Rejected | Unscheduled | — |
| [ZEP-0015](./ZEP-0015.md) | Runtime Reification of Applied Type Identity | Implemented | Shipped | 0.7.0 |
| [ZEP-0016](./ZEP-0016.md) | Standard Library Phase 2: Math, Characters, and Networking | Superseded | Unscheduled | — |
| [ZEP-0017](./ZEP-0017.md) | Anonymous contract implementations | Implemented | Shipped | 0.3.0 |
| [ZEP-0018](./ZEP-0018.md) | Final-Version Published Release References in ZEP Tracker | Accepted | Not applicable | — |
| [ZEP-0019](./ZEP-0019.md) | Higher-Kinded Abstractions and Declarative Contracts | Implemented | Shipped | 0.4.0 |
| [ZEP-0020](./ZEP-0020.md) | Incremental Compilation | Deferred | Deferred | — |
| [ZEP-0021](./ZEP-0021.md) | Zeron Language Server Protocol Support | Implemented | Shipped | 0.3.0 |
| [ZEP-0022](./ZEP-0022.md) | Relaxing Visibility Requirements for Methods and Properties | Implemented | Shipped | 0.3.0 |
| [ZEP-0023](./ZEP-0023.md) | Semicolon-Free Statement and Declaration Syntax | Rejected | Unscheduled | — |
| [ZEP-0024](./ZEP-0024.md) | Standard Library Math APIs | Implemented | Shipped | 0.4.0 |
| [ZEP-0025](./ZEP-0025.md) | Character Type and String Interoperation | Implemented | Shipped | 0.4.0 |
| [ZEP-0026](./ZEP-0026.md) | Standard Library Networking APIs | Implemented | Shipped | 0.5.0 |
| [ZEP-0027](./ZEP-0027.md) | VS Code Language Client for Zeron | Implemented | Shipped | 0.3.0 |
| [ZEP-0028](./ZEP-0028.md) | Project-Aware Source Formatting | Implemented | Shipped | 0.4.0 |
| [ZEP-0029](./ZEP-0029.md) | Query Engine Sample Project | Implemented | Shipped | 0.4.0 |
| [ZEP-0030](./ZEP-0030.md) | Receiver-Scoped Extension Wildcard Imports | Superseded | Unscheduled | — |
| [ZEP-0031](./ZEP-0031.md) | Declarative Annotations and Declaration Metadata | Implemented | Shipped | 0.6.0 |
| [ZEP-0032](./ZEP-0032.md) | Exploration: Runtime Reflection | Draft | Unscheduled | — |
| [ZEP-0033](./ZEP-0033.md) | Soft `get` and `set` Accessor Keywords | Implemented | Shipped | 0.4.0 |
| [ZEP-0034](./ZEP-0034.md) | Namespace-Scoped Wildcard Imports | Implemented | Shipped | 0.4.0 |
| [ZEP-0035](./ZEP-0035.md) | Standard Library Source in Release Bundle | Implemented | Shipped | 0.4.0 |
| [ZEP-0036](./ZEP-0036.md) | Operator Overloading Through Algebraic Contracts | Superseded | Shipped | 0.5.0 |
| [ZEP-0037](./ZEP-0037.md) | Null Tests with the `is` Operator | Implemented | Shipped | 0.5.0 |
| [ZEP-0038](./ZEP-0038.md) | CLI Version Command | Implemented | Shipped | 0.5.0 |
| [ZEP-0039](./ZEP-0039.md) | Digit Separators in Numeric Literals | Implemented | Shipped | 0.5.0 |
| [ZEP-0040](./ZEP-0040.md) | Radix-Prefixed Integer Literals | Implemented | Shipped | 0.5.0 |
| [ZEP-0041](./ZEP-0041.md) | Unsigned Fixed-Width Integer Types | Rejected | Unscheduled | — |
| [ZEP-0042](./ZEP-0042.md) | Arbitrary-Precision Numeric Types | Implemented | Shipped | 0.6.0 |
| [ZEP-0043](./ZEP-0043.md) | Custom Numeric Literal Suffixes | Implemented | Shipped | 0.5.0 |
| [ZEP-0044](./ZEP-0044.md) | Unit Literals and Scaled Units | Draft | Unscheduled | — |
| [ZEP-0045](./ZEP-0045.md) | Heterogeneous Operator Signatures | Draft | Unscheduled | — |
| [ZEP-0046](./ZEP-0046.md) | Implicit Widening for Numeric Expressions | Draft | Unscheduled | — |
| [ZEP-0047](./ZEP-0047.md) | Java Type and Array Mapping Semantics | Implemented | Shipped | 0.5.0 |
| [ZEP-0048](./ZEP-0048.md) | Java Generic Interoperability | Implemented | Shipped | 0.5.0 |
| [ZEP-0049](./ZEP-0049.md) | Java Exceptions and Typed Effects | Implemented | Shipped | 0.5.0 |
| [ZEP-0050](./ZEP-0050.md) | Java Host-Access Trust Boundary | Implemented | Shipped | 0.8.0 |
| [ZEP-0051](./ZEP-0051.md) | Generic Covariance for Zeron | Implemented | Shipped | 0.5.0 |
| [ZEP-0052](./ZEP-0052.md) | Use-Site Variance and Type Projections | Implemented | Shipped | 0.5.0 |
| [ZEP-0053](./ZEP-0053.md) | Generic-Aware Runtime Type Tests and Safe Casts | Implemented | Shipped | 0.5.0 |
| [ZEP-0054](./ZEP-0054.md) | Nominal Effect Payload Types | Implemented | Shipped | 0.7.0 |
| [ZEP-0055](./ZEP-0055.md) | Effect-Kinded Generic Parameters | Superseded | Shipped | 0.5.0 |
| [ZEP-0056](./ZEP-0056.md) | Named Reusable Typed-Effect Handler Declarations | Implemented | Shipped | 0.5.0 |
| [ZEP-0057](./ZEP-0057.md) | First-Class Typed-Effect Handler Types | Implemented | Shipped | 0.5.0 |
| [ZEP-0058](./ZEP-0058.md) | Clause-Based For-Expressions and Lazy Yield | Implemented | Shipped | 0.5.0 |
| [ZEP-0059](./ZEP-0059.md) | Removing Contract Constructor Requirements | Implemented | Shipped | 0.5.0 |
| [ZEP-0060](./ZEP-0060.md) | Treating Arrays as Iterable Values | Implemented | Shipped | 0.6.0 |
| [ZEP-0061](./ZEP-0061.md) | Java and External Interop Language Support | Implemented | Shipped | 0.6.0 |
| [ZEP-0062](./ZEP-0062.md) | Mutable-Type Admissibility for Generic Parameters | Superseded | Shipped | 0.5.0 |
| [ZEP-0063](./ZEP-0063.md) | Standard Library Testing APIs | Implemented | Shipped | 0.8.0 |
| [ZEP-0064](./ZEP-0064.md) | Standard Library Logging APIs | Implemented | Shipped | 0.8.0 |
| [ZEP-0065](./ZEP-0065.md) | Standard Library JSON Parser | Implemented | Shipped | 0.6.0 |
| [ZEP-0066](./ZEP-0066.md) | Standard Library TOML Parser | Implemented | Shipped | 0.9.0 |
| [ZEP-0067](./ZEP-0067.md) | Standard Library XML Parser | Implemented | Shipped | 0.9.0 |
| [ZEP-0068](./ZEP-0068.md) | Serialization Contracts for Zeron | Implemented | Shipped | 0.6.0 |
| [ZEP-0069](./ZEP-0069.md) | Transparent Data Classes | Implemented | Shipped | 0.6.0 |
| [ZEP-0070](./ZEP-0070.md) | Generic and Nominal Newtype Representations | Implemented | Shipped | 0.8.0 |
| [ZEP-0071](./ZEP-0071.md) | Numeric Hierarchy and Context-Directed Literals | Implemented | Shipped | 0.6.0 |
| [ZEP-0072](./ZEP-0072.md) | Class-Scoped Static Functions as Companion Namespace Members | Implemented | Shipped | 0.7.0 |
| [ZEP-0073](./ZEP-0073.md) | Documentation Comments for Declarations | Implemented | Shipped | 0.6.0 |
| [ZEP-0074](./ZEP-0074.md) | Numeric Literal Suffixes for Newtypes | Draft | Unscheduled | — |
| [ZEP-0075](./ZEP-0075.md) | General Contextual Numeric Literal Construction | Draft | Unscheduled | — |
| [ZEP-0076](./ZEP-0076.md) | Delegating Witness Implementations | Implemented | Shipped | 0.6.0 |
| [ZEP-0077](./ZEP-0077.md) | Delegating Higher-Kinded Implementations | Implemented | Shipped | 0.6.0 |
| [ZEP-0078](./ZEP-0078.md) | Default Method Implementations in Higher-Kinded Contracts | Implemented | Shipped | 0.6.0 |
| [ZEP-0079](./ZEP-0079.md) | Model Declarations | Implemented | Shipped | 0.6.0 |
| [ZEP-0080](./ZEP-0080.md) | Typed Code Models for Selected Expressions | Implemented | Shipped | 0.6.0 |
| [ZEP-0081](./ZEP-0081.md) | Type-Safe Embedded DSL Support | Implemented | Shipped | 0.6.0 |
| [ZEP-0082](./ZEP-0082.md) | Receiver Lambdas and Type-Safe Builders | Implemented | Shipped | 0.6.0 |
| [ZEP-0083](./ZEP-0083.md) | Lambda and Function-Type Syntax Ergonomics | Implemented | Shipped | 0.6.0 |
| [ZEP-0084](./ZEP-0084.md) | 64-Bit Hashes for Zeron Values | Implemented | Shipped | 0.6.0 |
| [ZEP-0085](./ZEP-0085.md) | Explicit Mutable Projections for Inferred Bindings | Rejected | Unscheduled | — |
| [ZEP-0086](./ZEP-0086.md) | Effect-Row Polymorphism | Implemented | Shipped | 0.6.0 |
| [ZEP-0087](./ZEP-0087.md) | Negative Flow Refinement for Closed Sum Types | Implemented | Shipped | 0.6.0 |
| [ZEP-0088](./ZEP-0088.md) | Non-Null Assertion Operator | Implemented | Shipped | 0.6.0 |
| [ZEP-0089](./ZEP-0089.md) | Explicit Unchecked Casts | Draft | Unscheduled | - |
| [ZEP-0090](./ZEP-0090.md) | Property References | Implemented | Shipped | 0.6.0 |
| [ZEP-0091](./ZEP-0091.md) | Annotation Consumption | Accepted | Unscheduled | — |
| [ZEP-0092](./ZEP-0092.md) | Generated Serialization Operations | Implemented | Shipped | 0.6.0 |
| [ZEP-0093](./ZEP-0093.md) | Unified Property Identity and a Typed Code-Model API | Implemented | Shipped | 0.6.0 |
| [ZEP-0094](./ZEP-0094.md) | Collection Contracts | Implemented | Shipped | 0.6.0 |
| [ZEP-0095](./ZEP-0095.md) | Bytecode Quality Baseline and Local Emission Cleanup | Implemented | Shipped | 0.13.0 |
| [ZEP-0096](./ZEP-0096.md) | Primitive Specialization for Generic Code | Draft | Unscheduled | — |
| [ZEP-0097](./ZEP-0097.md) | Annotation Target for Model Mapping Clauses | Implemented | Shipped | 0.10.0 |
| [ZEP-0098](./ZEP-0098.md) | Annotation Targets for Native Products, Sums, and Newtypes | Implemented | Shipped | 0.8.0 |
| [ZEP-0099](./ZEP-0099.md) | Row-Polymorphic Derived Witnesses and Inclusion Matching | Draft | Unscheduled | — |
| [ZEP-0100](./ZEP-0100.md) | Callable References for Methods, Constructors, and Static Functions | Implemented | Shipped | 0.7.0 |
| [ZEP-0101](./ZEP-0101.md) | Field Representation Adapters for Model Mappings | Accepted | Unscheduled | — |
| [ZEP-0102](./ZEP-0102.md) | Generic Models through Model Factories | Draft | Unscheduled | — |
| [ZEP-0103](./ZEP-0103.md) | Polymorphic Models for Closed Sum Types | Draft | Unscheduled | — |
| [ZEP-0104](./ZEP-0104.md) | Wildcard Existentials and Type-Bound Pattern Matching | Implemented | Shipped | 0.7.0 |
| [ZEP-0105](./ZEP-0105.md) | General Existential Types and Escape Semantics | Implemented | Shipped | 0.7.0 |
| [ZEP-0106](./ZEP-0106.md) | Stored Existentials and Holder ABI | Implemented | Shipped | 0.7.0 |
| [ZEP-0107](./ZEP-0107.md) | Ancestor-Aware Runtime Type Descriptors | Superseded | Unscheduled | — |
| [ZEP-0108](./ZEP-0108.md) | Contract-Bound Runtime Tests | Deferred | Deferred | — |
| [ZEP-0109](./ZEP-0109.md) | Rank-2 Polymorphism: Polymorphic Function Types and Generic Lambdas | Implemented | Shipped | 0.7.0 |
| [ZEP-0110](./ZEP-0110.md) | Block-Bodied Handler Expressions | Superseded | Unscheduled | — |
| [ZEP-0111](./ZEP-0111.md) | Witness-Dispatched Do-Notation | Implemented | Shipped | 0.7.0 |
| [ZEP-0112](./ZEP-0112.md) | Structured Concurrency on Virtual Threads | Implemented | Shipped | 0.9.0 |
| [ZEP-0113](./ZEP-0113.md) | Declaration-Site Covariance for Sum and Product Types | Implemented | Shipped | 0.8.0 |
| [ZEP-0114](./ZEP-0114.md) | Named Witness Declarations, Default Witnesses, and Explicit Witness Imports | Implemented | Shipped | 0.7.0 |
| [ZEP-0115](./ZEP-0115.md) | Warning-Severity Compiler Diagnostics | Implemented | Shipped | 0.7.0 |
| [ZEP-0116](./ZEP-0116.md) | Remaining Existential Opening and Escape Work | Implemented | Shipped | 0.7.0 |
| [ZEP-0117](./ZEP-0117.md) | Declarative Project Targets and Generated CLI/Manifest Reference | Implemented | Shipped | 0.8.0 |
| [ZEP-0118](./ZEP-0118.md) | Response-Typed Effects and Tail-Resumptive Handlers | Implemented | Shipped | 0.9.0 |
| [ZEP-0119](./ZEP-0119.md) | One-Shot Continuations, Deep Handlers, and Cancellation | Implemented | Shipped | 0.9.0 |
| [ZEP-0120](./ZEP-0120.md) | Direct-Style Futures with `spawn` and `await` | Superseded | Unscheduled | — |
| [ZEP-0121](./ZEP-0121.md) | Multi-Shot Continuations and Backtracking | Deferred | Deferred | — |
| [ZEP-0122](./ZEP-0122.md) | Runtime Applied-Type Match Patterns | Implemented | Shipped | 0.7.0 |
| [ZEP-0123](./ZEP-0123.md) | Admissibility Clauses and Leading Reification | Implemented | Shipped | 0.9.0 |
| [ZEP-0124](./ZEP-0124.md) | Nominal Static Contract Implementation | Implemented | Shipped | 0.8.0 |
| [ZEP-0125](./ZEP-0125.md) | Optional Higher-Kinded Implementation Blocks | Implemented | Shipped | 0.8.0 |
| [ZEP-0126](./ZEP-0126.md) | Compiler-Owned Main Entry-Point Contract | Implemented | Shipped | 0.8.0 |
| [ZEP-0127](./ZEP-0127.md) | Data Class Component Access and Positional Destructuring | Implemented | Shipped | 0.8.0 |
| [ZEP-0128](./ZEP-0128.md) | Sum-Type Parameter Bounds and Case-Local Type Parameters | Implemented | Shipped | 0.8.0 |
| [ZEP-0129](./ZEP-0129.md) | Unary Products versus Arbitrary-Valued Newtypes | Implemented | Shipped | 0.8.0 |
| [ZEP-0130](./ZEP-0130.md) | Standard-Library-Owned Intrinsic Declarations | Implemented | Shipped | 0.8.0 |
| [ZEP-0131](./ZEP-0131.md) | Chained Flow Refinement and Implicit Receiver Access | Implemented | Shipped | 0.8.0 |
| [ZEP-0132](./ZEP-0132.md) | Nullable Safe-Cast Correction | Implemented | Shipped | 0.8.0 |
| [ZEP-0133](./ZEP-0133.md) | Operator-Constraint Inference for Typeless Lambdas | Implemented | Shipped | 0.8.0 |
| [ZEP-0134](./ZEP-0134.md) | Invocation of Function-Valued Expressions | Implemented | Shipped | 0.8.0 |
| [ZEP-0135](./ZEP-0135.md) | Witness Provision, Requirement Evidence, and Owner-Directed Dispatch | Implemented | Shipped | 0.8.0 |
| [ZEP-0136](./ZEP-0136.md) | Witness Bundles and Coherent Prerequisite Evidence | Implemented | Shipped | 0.8.0 |
| [ZEP-0137](./ZEP-0137.md) | Explicit Witness Selection and Witness Contexts | Implemented | Shipped | 0.8.0 |
| [ZEP-0138](./ZEP-0138.md) | Predicate and Fact IR for Static Verification | Implemented | Shipped | 0.10.0 |
| [ZEP-0139](./ZEP-0139.md) | Checked Construction for Guarded Newtypes | Implemented | Shipped | 0.10.0 |
| [ZEP-0140](./ZEP-0140.md) | Comparison and Refined-Type Flow Facts | Implemented | Shipped | 0.10.0 |
| [ZEP-0141](./ZEP-0141.md) | Predicate Functions and Fact Transfer | Implemented | Shipped | 0.12.0 |
| [ZEP-0142](./ZEP-0142.md) | Interval and Difference-Bound Flow Facts | Implemented | Shipped | 0.12.0 |
| [ZEP-0143](./ZEP-0143.md) | IntRange Bounds and Loop Facts | Implemented | Shipped | 0.12.0 |
| [ZEP-0144](./ZEP-0144.md) | Parameter Type Refinement and Call-Site Preconditions | Implemented | Shipped | 0.12.0 |
| [ZEP-0145](./ZEP-0145.md) | Unified Namespace and Extension Container | Draft | Unscheduled | - |
| [ZEP-0146](./ZEP-0146.md) | Value-Producing Block Expressions | Implemented | Shipped | 0.8.0 |
| [ZEP-0147](./ZEP-0147.md) | Replace `raise` and `raises` with `perform` and `performs` | Implemented | Shipped | 0.9.0 |
| [ZEP-0148](./ZEP-0148.md) | Java SAM Conversion | Implemented | Shipped | 0.8.0 |
| [ZEP-0149](./ZEP-0149.md) | Remaining Java Interoperability Work | Draft | Unscheduled | - |
| [ZEP-0150](./ZEP-0150.md) | Safe Invocation of Nullable Function Values | Implemented | Shipped | 0.8.0 |
| [ZEP-0151](./ZEP-0151.md) | Spread Arguments for Variadic Parameters | Implemented | Shipped | 0.8.0 |
| [ZEP-0152](./ZEP-0152.md) | Standard Library Randomness | Implemented | Shipped | 0.9.0 |
| [ZEP-0153](./ZEP-0153.md) | Descriptive Statistics in `zeron.math` | Implemented | Shipped | 0.9.0 |
| [ZEP-0154](./ZEP-0154.md) | Ordered Collections | Implemented | Shipped | 0.9.0 |
| [ZEP-0155](./ZEP-0155.md) | Binary Buffers and Encodings | Implemented | Shipped | 0.9.0 |
| [ZEP-0156](./ZEP-0156.md) | Text Formatting and Regular Expressions | Implemented | Shipped | 0.9.0 |
| [ZEP-0157](./ZEP-0157.md) | Collection Building APIs | Implemented | Shipped | 0.9.0 |
| [ZEP-0158](./ZEP-0158.md) | Lambda Resource Handles with Scoped Receivers | Implemented | Shipped | 0.11.0 |
| [ZEP-0159](./ZEP-0159.md) | Generated Standard-Library Reference | Draft | Unscheduled | — |
| [ZEP-0160](./ZEP-0160.md) | Scoped Values and Non-Escape Checking | Implemented | Shipped | 0.10.0 |
| [ZEP-0161](./ZEP-0161.md) | Scoped Receiver Methods | Implemented | Shipped | 0.10.0 |
| [ZEP-0162](./ZEP-0162.md) | Scoped Generic Rejection Boundary | Implemented | Shipped | 0.11.0 |
| [ZEP-0163](./ZEP-0163.md) | Mutable-Reference Admission for Inherited Generic Method Binders | Implemented | Shipped | 0.10.0 |
| [ZEP-0164](./ZEP-0164.md) | Erased `Await` Carrier and Blocking Entry Handler | Implemented | Shipped | 0.9.0 |
| [ZEP-0165](./ZEP-0165.md) | Unify `Task` and `Future` into a Single Async Handle | Implemented | Shipped | 0.9.0 |
| [ZEP-0166](./ZEP-0166.md) | Open Generic Effect Applications | Implemented | Shipped | 0.9.0 |
| [ZEP-0167](./ZEP-0167.md) | Capability Requirements in Generic Type Arguments | Rejected | Unscheduled | — |
| [ZEP-0168](./ZEP-0168.md) | Return Covariance in Contract Inheritance | Implemented | Shipped | 0.10.0 |
| [ZEP-0169](./ZEP-0169.md) | Standard-Library Test Split and `@CompileFailure` | Implemented | Shipped | 0.9.0 |
| [ZEP-0170](./ZEP-0170.md) | For-Expression and Do-Notation Boundary | Implemented | Shipped | 0.10.0 |
| [ZEP-0171](./ZEP-0171.md) | Fail-Fast Concurrent Scopes and the `concurrent` Helper | Implemented | Shipped | 0.9.0 |
| [ZEP-0172](./ZEP-0172.md) | Portable Compiler-Managed Continuation Backend | Draft | Unscheduled | — |
| [ZEP-0173](./ZEP-0173.md) | Source-Level Debug Metadata and IDE Stepping | Draft | Unscheduled | — |
| [ZEP-0174](./ZEP-0174.md) | `if` Guards in Do-Notation through `Filterable` | Implemented | Shipped | 0.9.0 |
| [ZEP-0175](./ZEP-0175.md) | Structured Test Reports and JSON Diagnostics | Implemented | Shipped | 0.10.0 |
| [ZEP-0176](./ZEP-0176.md) | Workstream-Based Planning and Release Tracking | Accepted | Not applicable | — |
| [ZEP-0177](./ZEP-0177.md) | Canonical Effect Payloads with Derived Behavior | Draft | Unscheduled | — |
| [ZEP-0178](./ZEP-0178.md) | Generic Effect Propagation and Omitted Applied-Argument Inference | Draft | Unscheduled | - |
| [ZEP-0179](./ZEP-0179.md) | Release Plans and Candidate Tracking | Accepted | Not applicable | — |
| [ZEP-0180](./ZEP-0180.md) | Witness-Interface Evidence Passing | Draft | Unscheduled | — |
| [ZEP-0181](./ZEP-0181.md) | Bootstrapped Constants and Shared Bytecode Runtime | Draft | Unscheduled | — |
| [ZEP-0182](./ZEP-0182.md) | Hidden-Class Anonymous Constants | Draft | Unscheduled | — |
| [ZEP-0183](./ZEP-0183.md) | Switch-Bootstrapped Match Dispatch | Implemented | Shipped | 0.11.0 |
| [ZEP-0184](./ZEP-0184.md) | Nominal `Self` in Classes and Contracts | Implemented | Shipped | 0.10.0 |
| [ZEP-0185](./ZEP-0185.md) | Scoped Methods in Contracts and Extensions | Implemented | Shipped | 0.10.0 |
| [ZEP-0186](./ZEP-0186.md) | Piped Application, Mapping, Filtering, and Bind Operators | Implemented | Shipped | 0.10.0 |
| [ZEP-0187](./ZEP-0187.md) | Concrete Instance Dispatch to Static NestMate Methods | Draft | Unscheduled | — |
| [ZEP-0188](./ZEP-0188.md) | Exploration: Unified Effect-Aware Iteration and Stream Protocol | Draft | Unscheduled | — |
| [ZEP-0189](./ZEP-0189.md) | Exploration: Effectful and Asynchronous Push Producers | Draft | Unscheduled | — |
| [ZEP-0190](./ZEP-0190.md) | Hard Removal of User-Declared Effect Subtyping | Implemented | Shipped | 0.11.0 |
| [ZEP-0191](./ZEP-0191.md) | Named Effect-Row Aliases | Implemented | Shipped | 0.11.0 |
| [ZEP-0192](./ZEP-0192.md) | Multi-Slot Higher-Kinded Contract Parameters | Draft | Unscheduled | — |
| [ZEP-0193](./ZEP-0193.md) | Contextual Diagnostic Repair Suggestions | Implemented | Shipped | 0.11.0 |
| [ZEP-0194](./ZEP-0194.md) | A Stateful, Introspective Zeron REPL | Implemented | Shipped | 0.11.0 |
| [ZEP-0195](./ZEP-0195.md) | Sound Flow-Fact Invalidation Across Calls | Implemented | Shipped | 0.11.0 |
| [ZEP-0196](./ZEP-0196.md) | Derived Deep Immutability and Immutability Admissibility | Implemented | Shipped | 0.11.0 |
| [ZEP-0197](./ZEP-0197.md) | One-Shot Stream Pipelines and Extension Operators | Implemented | Shipped | 0.12.0 |
| [ZEP-0198](./ZEP-0198.md) | `Unit` as `void` at JVM Boundaries | Implemented | Shipped | 0.11.0 |
| [ZEP-0199](./ZEP-0199.md) | Lambda, Function-Shape, and Adapter Emission | Implemented | Shipped | 0.11.0 |
| [ZEP-0200](./ZEP-0200.md) | Direct Evidence Inlining for Statically Known Witnesses | Draft | Unscheduled | — |
| [ZEP-0201](./ZEP-0201.md) | Transparent Type Aliases | Draft | Unscheduled | — |
| [ZEP-0202](./ZEP-0202.md) | Read-Only Single-Slot Generic Admissibility | Implemented | Shipped | 0.11.0 |
| [ZEP-0203](./ZEP-0203.md) | Canonical Witness Selection for Derived Equality and Hashing | Draft | Unscheduled | - |
| [ZEP-0204](./ZEP-0204.md) | Production Distribution and Installation Layout | Draft | Unscheduled | - |
| [ZEP-0205](./ZEP-0205.md) | Zeron 1.0 Compatibility and Stability Contract | Draft | Unscheduled | - |
| [ZEP-0206](./ZEP-0206.md) | Zeron Library Identity and Artifact Format | Draft | Unscheduled | - |
| [ZEP-0207](./ZEP-0207.md) | Dependency Resolution and Project Lockfile | Draft | Unscheduled | - |
| [ZEP-0208](./ZEP-0208.md) | Incremental Compilation and Build Caching | Draft | Unscheduled | - |
| [ZEP-0209](./ZEP-0209.md) | Deterministic Builds and Reproducible Artifacts | Draft | Unscheduled | - |
| [ZEP-0210](./ZEP-0210.md) | Toolchain Migration and Upgrade Paths | Draft | Unscheduled | - |
| [ZEP-0211](./ZEP-0211.md) | Language Server Workspace Model | Draft | Unscheduled | - |
| [ZEP-0212](./ZEP-0212.md) | Compiler Performance Budgets and Regression Gates | Draft | Unscheduled | - |
| [ZEP-0213](./ZEP-0213.md) | Debug Adapter Support and Debug Information | Draft | Unscheduled | - |
| [ZEP-0214](./ZEP-0214.md) | Resource Management Contract for 1.0 | Implemented | Shipped | 0.13.0 |
| [ZEP-0215](./ZEP-0215.md) | Security Policy and Vulnerability Response | Draft | Unscheduled | - |
| [ZEP-0216](./ZEP-0216.md) | Class Pattern Stabilization: Sound Totality, Direct Roots, and Member Discovery | Implemented | Shipped | 0.11.0 |
| [ZEP-0217](./ZEP-0217.md) | Numeric Literal and Literal Pattern Stabilization | Implemented | Shipped | 0.11.0 |
| [ZEP-0218](./ZEP-0218.md) | Numeric Literal Suffix Provider Model | Implemented | Shipped | 0.11.0 |
| [ZEP-0219](./ZEP-0219.md) | Operator Capability Granularity | Implemented | Shipped | 0.11.0 |
| [ZEP-0220](./ZEP-0220.md) | Indexing Capabilities | Implemented | Shipped | 0.11.0 |
| [ZEP-0221](./ZEP-0221.md) | Lint Coverage and Configuration | Implemented | Shipped | 0.11.0 |
| [ZEP-0222](./ZEP-0222.md) | Once Values, Consuming Methods, and Binding Affinity | Implemented | Shipped | 0.11.0 |
| [ZEP-0223](./ZEP-0223.md) | Read-Only Multi-Element Generic Admissibility | Implemented | Shipped | 0.11.0 |
| [ZEP-0224](./ZEP-0224.md) | Container Transformations and Structural Equality | Implemented | Shipped | 0.12.0 |
| [ZEP-0225](./ZEP-0225.md) | Mutable Containers, Variance, and Projections | Implemented | Shipped | 0.12.0 |
| [ZEP-0226](./ZEP-0226.md) | Origin Joins and Empty-Container Origins | Implemented | Shipped | 0.12.0 |
| [ZEP-0227](./ZEP-0227.md) | Standard-Library Admissibility Surface | Implemented | Shipped | 0.12.0 |
| [ZEP-0228](./ZEP-0228.md) | Lambda Constraint Inference Expansion | Implemented | Shipped | 0.11.0 |
| [ZEP-0229](./ZEP-0229.md) | Type-Directed Aggregate Literals | Implemented | Shipped | 0.12.0 |
| [ZEP-0230](./ZEP-0230.md) | Aggregate Patterns | Implemented | Shipped | 0.12.0 |
| [ZEP-0231](./ZEP-0231.md) | Canonical Evidence Capture for Stored Witnesses | Implemented | Shipped | 0.12.0 |
| [ZEP-0232](./ZEP-0232.md) | Evidence-Indexed Type Parameters | Implemented | Shipped | 0.13.0 |
| [ZEP-0233](./ZEP-0233.md) | Evidence-Indexed Collection Adoption | Implemented | Shipped | 0.13.0 |
| [ZEP-0234](./ZEP-0234.md) | Shape-Stable Collection Indices and Snapshot Semantics | Draft | Unscheduled | - |
| [ZEP-0235](./ZEP-0235.md) | Affine Function Parameters and Consuming Transformations | Implemented | Shipped | 0.12.0 |
| [ZEP-0236](./ZEP-0236.md) | Borrow Function Parameters and Container Filtering | Implemented | Shipped | 0.12.0 |
| [ZEP-0237](./ZEP-0237.md) | Origin Equations, Multi-Parameter Containers, and Multi-Source Combinators | Implemented | Shipped | 0.12.0 |
| [ZEP-0238](./ZEP-0238.md) | Read-Only Views for Mutable Standard-Library Collections | Implemented | Shipped | 0.12.0 |
| [ZEP-0239](./ZEP-0239.md) | Let-Binder Syntax for Anonymous Existentials | Draft | Unscheduled | - |
| [ZEP-0240](./ZEP-0240.md) | Agent Task Evaluation Harness | Implemented | Shipped | 0.13.0 |
| [ZEP-0241](./ZEP-0241.md) | Unified Diagnostic Record and Machine-Readable Explanations | Implemented | Shipped | 0.13.0 |
| [ZEP-0242](./ZEP-0242.md) | Self-Describing Agent Surface and Project Scaffolding | Draft | Unscheduled | - |
| [ZEP-0243](./ZEP-0243.md) | Headless Project Query Service and CLI Query Facade | Draft | Unscheduled | - |
| [ZEP-0244](./ZEP-0244.md) | Resident Project Analysis Daemon | Draft | Unscheduled | - |
| [ZEP-0245](./ZEP-0245.md) | MCP Adapter over the Project Query Service | Draft | Unscheduled | - |
| [ZEP-0246](./ZEP-0246.md) | Zeron-Aware Bytecode Inspector | Implemented | Shipped | 0.13.0 |
| [ZEP-0247](./ZEP-0247.md) | Local Java Source Compilation for Project Builds | Implemented | Shipped | 0.13.0 |
| [ZEP-0248](./ZEP-0248.md) | Wall-Clock Timestamps and Clocks | Implemented | Shipped | 0.12.0 |
| [ZEP-0249](./ZEP-0249.md) | Filesystem Metadata and Mutation Breadth | Implemented | Shipped | 0.13.0 |
| [ZEP-0250](./ZEP-0250.md) | Subprocess and Process Environment Breadth | Implemented | Shipped | 0.13.0 |
| [ZEP-0251](./ZEP-0251.md) | Uniform Effect Handling in Match Expressions | Implemented | Shipped | 0.13.0 |
| [ZEP-0252](./ZEP-0252.md) | Qualified Constructors | Implemented | Shipped | 0.13.0 |
| [ZEP-0253](./ZEP-0253.md) | Receiver-Context Contract Variants | Implemented | Shipped | 0.13.0 |
| [ZEP-0254](./ZEP-0254.md) | Deferred Local Initialization and Definite Assignment | Draft | Unscheduled | - |
| [ZEP-0255](./ZEP-0255.md) | Universal Provider-Qualified Invocation and Receiver-Call Equivalence | Draft | Unscheduled | - |
| [ZEP-0256](./ZEP-0256.md) | Return Type Refinement and Postconditions | Implemented | Shipped | 0.13.0 |
| [ZEP-0257](./ZEP-0257.md) | Lexical-First Language Evolution Policy | Accepted | Not applicable | - |
| [ZEP-0258](./ZEP-0258.md) | Scope Degradation and Machine Reanalysis Migrations | Draft | Unscheduled | - |
| [ZEP-0259](./ZEP-0259.md) | Class-Level Constructor Result Guarantees | Implemented | Shipped | 0.13.0 |
| [ZEP-0260](./ZEP-0260.md) | Checked Immutable Class Declarations | Implemented | Shipped | 0.13.0 |
| [ZEP-0261](./ZEP-0261.md) | Typed Resume-Token Case Arguments | Implemented | Shipped | 0.13.0 |
| [ZEP-0262](./ZEP-0262.md) | Shared Runtime Panic Channel | Draft | Unscheduled | - |
| [ZEP-0263](./ZEP-0263.md) | Generic Effect Handler Declarations and Handler Factories | Accepted | Unscheduled | - |
| [ZEP-0264](./ZEP-0264.md) | Effects as Active Failure and Passive Result Reification | Draft | Unscheduled | - |
| [ZEP-0265](./ZEP-0265.md) | Standard Library Failure-Form Migration | Draft | Unscheduled | - |
| [ZEP-0266](./ZEP-0266.md) | Hard Removal of Monadic Pipe Operators | Draft | Unscheduled | - |
| [ZEP-0267](./ZEP-0267.md) | Affine `Applicative` and Receiverless Constructor Variants | Draft | Unscheduled | - |
| [ZEP-0268](./ZEP-0268.md) | Intermediate Sum Types and Hierarchical Constructors | Draft | Unscheduled | - |
| [ZEP-0269](./ZEP-0269.md) | Sealed Contract Hierarchies with Permitted Child Contracts | Draft | Unscheduled | - |
| [ZEP-0270](./ZEP-0270.md) | Identity-Free Value Semantics | Draft | Unscheduled | - |
| [ZEP-0271](./ZEP-0271.md) | Explicit `value class` Declarations | Draft | Unscheduled | - |
| [ZEP-0272](./ZEP-0272.md) | JDK 28 Value-Class Backend Migration | Draft | Unscheduled | - |
| [ZEP-0273](./ZEP-0273.md) | Shared Default Bodies for Contract Variants | Draft | Unscheduled | - |
| [ZEP-0274](./ZEP-0274.md) | Unified Collection Accumulation and Builder Capabilities | Draft | Unscheduled | - |
| [ZEP-0275](./ZEP-0275.md) | Collector-Based Transducers and Read-Only Folds | Draft | Unscheduled | - |
| [ZEP-0276](./ZEP-0276.md) | Standard-Library Paradigm and Layering Policy | Draft | Unscheduled | - |
| [ZEP-0277](./ZEP-0277.md) | Consolidate Collection Fold and Traversal Layering | Draft | Unscheduled | - |
| [ZEP-0278](./ZEP-0278.md) | Function Package Purity Cleanup | Draft | Unscheduled | - |
| [ZEP-0279](./ZEP-0279.md) | Value-Level Functional Codec Facade | Draft | Unscheduled | - |
| [ZEP-0280](./ZEP-0280.md) | Stream Pipelines on the Transducer, Fold, and Collector Core | Draft | Unscheduled | - |
| [ZEP-0281](./ZEP-0281.md) | Unify One-Shot Pull Cursor Lifecycles | Draft | Unscheduled | - |
| [ZEP-0282](./ZEP-0282.md) | Drop Nullable Generic Admissibility from Option and Result | Draft | Unscheduled | - |

## Release history

The row-level release state above is authoritative. This section records published releases; see the
[workstream release ledger](../workstreams/README.md#release-ledger) for parts and the
[ZEP release review](../developer_guides/zep-tracker-review.md) for the historical rationale. Future
work is not assigned a version here.

### Release summary

| Release | Theme | Published | Contents |
| --- | --- | --- | --- |
| `0.6.0` | Stabilization | — | 25 rows |
| `0.7.0` | Type identity, reification, and type bounds | 2026-11-14 | 15 shipped; acceptance queue closed |
| `0.8.0` | Normalization and nominal implementation | 2026-11-20 | 25 shipped; acceptance queue closed |
| `0.9.0` | Effect control and response typing plus library breadth | 2026-11-25 | 19 shipped; acceptance queue closed; ZEPs: ZEP-0118 (headline, implemented), ZEP-0112 (implemented), ZEP-0123 (implemented), ZEP-0147 (implemented), ZEP-0166 (implemented; open generic effect applications), ZEP-0165 (implemented; unifies `Task`/`Future`), ZEP-0164 (implemented; non-generic `Await`, `Completion`, and blocking entry handler), ZEP-0169 (implemented; suite split, compile-failure runner, and parity table), ZEP-0171 (implemented; fail-fast scopes and the `concurrent` helper), ZEP-0119 (implemented; continuations, tail transfer, generation tokens, task cancellation), ZEP-0066, ZEP-0067, and ZEP-0152–ZEP-0157 (implemented), and ZEP-0174 (implemented; `if` guards through `Filterable`) |
| `0.10.0` | Model metadata, scoped resources, language ergonomics, static verification, and test reporting | 2026-12-02 | 13 shipped; [archived release plan](../releases/0.10.0.md) |
| `0.11.0` | Stabilization, soundness, and developer tooling | 2026-12-10 | 21 ZEPs shipped across 26 workstream parts; [archived release plan](../releases/0.11.0.md) |
| `0.12.0` | Scoped container arc, static verification, aggregate syntax, canonical witnesses, and wall-clock time | 2026-12-22 | 17 ZEPs shipped across 17 workstream parts; [archived release plan](../releases/0.12.0.md) |

### `0.7.0` — type identity, reification, and type bounds

Shipped rows: [ZEP-0005](./ZEP-0005.md), [ZEP-0013](./ZEP-0013.md), [ZEP-0015](./ZEP-0015.md),
[ZEP-0054](./ZEP-0054.md), [ZEP-0072](./ZEP-0072.md), [ZEP-0100](./ZEP-0100.md),
[ZEP-0104](./ZEP-0104.md), [ZEP-0105](./ZEP-0105.md), [ZEP-0106](./ZEP-0106.md),
[ZEP-0109](./ZEP-0109.md), [ZEP-0111](./ZEP-0111.md), [ZEP-0114](./ZEP-0114.md),
[ZEP-0115](./ZEP-0115.md), [ZEP-0116](./ZEP-0116.md), and [ZEP-0122](./ZEP-0122.md).

ZEP-0122 is the required match-side companion to ZEP-0005: ordinary applied patterns and generic
effect handler cases share one exact-descriptor test, and the two must ship together in `0.7.0`.

ZEP-0109 shipped in `0.7.0`: rank-2 syntax, checking, eta-expansion, the hidden-slot runtime
ABI, API-index preservation, separate compilation, and the 2026-11-13 application-cost benchmark
are covered. Effect-binder support remains follow-up work. ZEP-0116 shipped in `0.7.0`: mixed
and nested opening, `else if` and value-producing `if` placements, and complete escape rejection;
binder bounds, `in` opening, result-position existentials, escape approximation, and variance
changes remain outside the design.

The `0.7.0` acceptance queue is closed. [ZEP-0107](./ZEP-0107.md) was `Accepted` but had been
removed from the program bundle and was `Unscheduled`; it is now `Superseded` by
[ZEP-0190](./ZEP-0190.md). [ZEP-0108](./ZEP-0108.md) remains `Deferred` and is likewise outside the
bundle. The bundle shipped on 2026-11-14; its rows are `Shipped` / `0.7.0`.

### `0.8.0` — normalization and nominal implementation

The bundle targeted smaller normalization and smoothing work rather than new control-flow semantics.
It shipped on 2026-11-20 with these twenty-five rows:

- [ZEP-0050](./ZEP-0050.md) — Java host-access trust boundary. Direct Java host access becomes an
  explicit `unsafe` boundary; curated facades remain the trusted, compiler-validated tier; checked
  exceptions still require mappings; unchecked exceptions and `Error`s propagate as host exceptions;
  and `raises` remains control-flow, not purity.
- [ZEP-0063](./ZEP-0063.md) — standard-library testing APIs. Tests are top-level functions marked
  `@Test`; `zeron.test` provides assertions that raise a typed `TestFailure` effect; the compiler
  discovers tests and generates a runner; and `zeron test` builds and runs the `kind = "test"`
  targets declared in the project manifest. Filtering, machine-readable output, fixtures, parallel
  execution, and process isolation remain follow-up work.
- [ZEP-0064](./ZEP-0064.md) — standard-library logging APIs. `zeron.log` provides severity levels,
  structured fields, explicit sinks with filtering and console output, named loggers with copied
  context, lazy message construction, and a plain formatter. Configuration is passed explicitly;
  destination failure reporting and cross-thread guarantees remain follow-up work.
- [ZEP-0148](./ZEP-0148.md) — Java SAM conversion. Effect-free lambdas and top-level function
  references may implement an explicitly written Java functional interface; the compiler discovers
  the interface from class-file metadata and lowers the conversion through `LambdaMetafactory`. No
  raised effect may cross into Java, and no callback lifetime or thread-safety guarantee is made.
- [ZEP-0117](./ZEP-0117.md) — declarative project targets and generated CLI/manifest reference.
  A tooling and configuration change with no language, runtime, standard-library, compiled-library,
  or API-index compatibility impact.
- [ZEP-0124](./ZEP-0124.md) — nominal static contract implementation. Public class static functions
  and first-order `implementation` block entries satisfy static requirements directly.
- [ZEP-0125](./ZEP-0125.md) — optional higher-kinded implementation blocks. An `is` conformance plus
  public members supplies HKT operations when no explicit block is present.
- [ZEP-0126](./ZEP-0126.md) — compiler-owned `Main<A>` entry-point contract. A launchable `main`
  returns a closed entry value, and the generated launcher interprets it through `Main<A>` evidence
  after the user function returns. Implemented with standard `Unit`, `Int`, and `Result<Unit, E>`
  witnesses.
- [ZEP-0127](./ZEP-0127.md) — data-class component access and positional destructuring. Canonical
  components are readable whenever the type is nameable, and positional patterns use only those
  components at the root and in nested positions.
- [ZEP-0070](./ZEP-0070.md) — generic and nominal newtype representations. A newtype may use a
  type parameter, a function type, a nominal value, or another admissible representation as its
  direct carrier; `.value` is removed and `this` is the representation inside extensions and
  witnesses.
- [ZEP-0128](./ZEP-0128.md) — sum-type parameter bounds and case-local type parameters. Sum and
  product parameters accept contract bounds, a case may introduce an existential parameter such as
  the `B` in `Bind<B>`, and unambiguous case constructors may omit the sum qualifier.
- [ZEP-0129](./ZEP-0129.md) — unary products versus arbitrary-valued newtypes. Products stay at two
  or more components; the single-value need is met by ZEP-0070's direct-representation newtypes
  rather than by legalizing a unary product.
- [ZEP-0098](./ZEP-0098.md) — annotation targets for native products, sums, and newtypes. Product
  components and sum cases gain stable annotation sites, closing the metadata gap left by
  ZEP-0031 without changing runtime representation.
- [ZEP-0113](./ZEP-0113.md) — declaration-site covariance for sum and product types. Checked `out`
  parameters extend to the primary immutable carriers, so `Option`, `Result`, and `Pair` can widen
  safely at API boundaries without mapping every value.
- [ZEP-0130](./ZEP-0130.md) — standard-library-owned intrinsic declarations. Intrinsic types keep
  compiler-owned identity, while a broad `String` inventory—including `split`, `splitRegex`,
  `charAt`/`at`, case conversion, trimming, replacement, lines, parsing, and `StringJoiner`-backed
  joining, all over `Stream<String>` results—is declared in canonical `zeron.lang` extension
  modules rather than in a second class or intrinsic ID. Joining is a `Collector`, and
  `Stream.collectWith` drives any collector, and the `Collector` namespace ships the concrete
  builders for lists, maps, sets, and numeric sums.
- [ZEP-0131](./ZEP-0131.md) — chained flow refinement and implicit receiver access. `is` and
  `matches` transfer through composed conditions and stable member paths, and unqualified field or
  property reads use the implicit `this` receiver.
- [ZEP-0132](./ZEP-0132.md) — nullable safe-cast correction. `as?` always produces a nullable
  target, including when the target is written `T?`; the correction lands first because the current
  behavior can bypass a required null check.
- [ZEP-0133](./ZEP-0133.md) — operator-constraint inference for typeless lambdas. An
  uncontextualized immutable let-bound lambda can infer a rank-1 scheme from numeric or comparison
  operator use, so `(a, b) -> a + b` becomes `<T: Numeric<T>> (T, T) -> T` and
  `(a, b) -> a < b` becomes `<T: Comparable<T>> (T, T) -> Boolean`, rather than a concrete default.
- [ZEP-0134](./ZEP-0134.md) — invocation of function-valued expressions. A postfix argument list
  may follow any non-null function-valued expression, so `makeFunction()()` and `add(2)(3)` work
  without introducing a temporary binding or a new runtime representation. It is implemented and
  accepted for `0.8.0`; nullable callees are handled by ZEP-0150.
- [ZEP-0150](./ZEP-0150.md) — safe invocation of nullable function values. `couldBeNull?.()` reuses
  safe-navigation syntax, skips the arguments and result when the callee is null, and otherwise
  invokes the function value and produces a nullable result. Hover and signature help cover
  function-valued expression calls.
- [ZEP-0135](./ZEP-0135.md) — witness provision, requirement evidence, and owner-directed dispatch.
  A witness provides only its declared contract, `requires` contracts select their own canonical
  provider, and operations dispatch through their declaring contract. This removes the
  `Option`/`Monad`/`Alternative` diamond ambiguity without multi-contract witnesses or a
  per-type coherence rule.
- [ZEP-0136](./ZEP-0136.md) — witness bundles and coherent prerequisite evidence. A named or
  `default` bundle groups the providers for one target, records the prerequisite closure at
  declaration time, and makes named bundles selection-only while `default` bundles stay ambient.
- [ZEP-0137](./ZEP-0137.md) — explicit witness selection and witness contexts. A statement-only
  `using witness (...)` block selects bundles or named witnesses lexically, shadows ambient defaults
  locally, and captures evidence in closures without runtime lookup or dynamic scope.
- [ZEP-0146](./ZEP-0146.md) — value-producing block expressions. A brace block in expression
  position ends with one final `yield` and produces that value; statement blocks and every
  statement-block consumer remain unchanged. Accepted and implemented on 2026-11-20; the `0.8.0`
  candidacy records the bundle it targets.
- [ZEP-0151](./ZEP-0151.md) — spread arguments for variadic parameters. `...values` forwards an
  existing array to a variadic parameter without repacking it, or expands any `Iterable<E>` into
  the packed array through the existing iteration protocol. The spread must be the final argument
  and contributes the remaining variadic elements; it introduces no runtime or API-index
  representation.

ZEP-0124 and ZEP-0125 are implementation-coupled through one static/receiverless matcher, even
though they are independently decidable designs. They should be implemented and validated together
so the matcher, diagnostics, and separate-compilation behavior stay consistent. ZEP-0117 is
independent: it is the only candidate that changes the CLI and manifest surface, and it adds no
runtime ABI. ZEP-0126 is the only candidate that changes the entry-point rule; it depends on the
static-requirement work in ZEP-0124 for nominal `Main<A>` conformance, but its witness-only form can
ship independently. ZEP-0050 is the host-access trust boundary: it defines the direct-access gate and
should land first. ZEP-0148 implements Java SAM conversion on the same call-resolution path after the
gate exists. ZEP-0149 carries the umbrella's remaining interop inventory: general inherited-member
lookup, external contracts for Java interfaces, external enums, JPMS, binding extensibility, and
conformance. It is unscheduled, so none of it ships with `0.8.0` by implication. The bundle does not
change `raise` or `handle` typing.

All twenty-five rows shipped in `0.8.0` on 2026-11-20; the acceptance queue is closed.
ZEP-0098 and ZEP-0113 were accepted and implemented on 2026-11-16, and ZEP-0146 and ZEP-0151
were accepted and implemented on 2026-11-20. ZEP-0134 and ZEP-0146 began as `Draft` /
`Candidate` rows and were completed before the release. ZEP-0133 shipped with the bundle and its
proposal status was advanced to `Implemented` afterwards, since the implementation landed before
the release but the row was not updated in time. ZEP-0149 holds the remaining interop inventory and stays `Draft` / `Unscheduled`,
so it is not part of the bundle. The `String` inventory is declared in standard-library
source, multi-value results are `Stream<String>`, `StringJoiner` owns joining, and
`Stream.collectWith` is the general terminal operation behind it, over collectors the
`Collector` namespace provides. No intrinsic ID was added.

### `0.9.0` — effect control and response typing

`0.9.0` is the effect-control bundle plus a library track. It shipped on 2026-11-25 with nineteen
rows. The effect-control rows carry the depth, the library rows add surface that does not touch
handler typing or code generation, and the language rider uses the library's `Filterable` contract
without changing effect handling:

- [ZEP-0118](./ZEP-0118.md) — response-typed effects and tail-resumptive handlers. Implemented:
  an effect declares a response type, `perform` becomes an expression whose value the handler
  supplies, and tail-resumptive cases compile to direct handler calls without stack capture. It
  also introduces the `Yield<T>`, `Ask<T>`, and `Log` library effects and the push direction of
  generators.
- [ZEP-0147](./ZEP-0147.md) — replace `raise` and `raises` with `perform` and `performs`.
  Implemented: a source-breaking rename of the effect-operation vocabulary; it does not change
  response typing, effect identity, or handler behavior.
- [ZEP-0123](./ZEP-0123.md) — admissibility clauses and leading reification. Implemented: the
  `admits` clause separates "which type arguments may be substituted" from "which operations are
  available"; it
  moves `reified` to a leading capability and leaves response constraints to ZEP-0118's
  `Responds<R>` bound.
- [ZEP-0166](./ZEP-0166.md) — open generic effect applications. Implemented: the generator body is
  typed openly, inference unifies applied effects structurally, and existing index type-parameter
  references preserve the open form across separate compilation without a schema bump. Open runtime
  construction from a non-reified generic body remains unsupported.
- [ZEP-0112](./ZEP-0112.md) — structured concurrency on virtual threads. Implemented: a
  library-only `ConcurrentScope` / `Task<T, E>` track with cancellation and deadlines; effect rows are
  captured at the task boundary and re-raised at `value()`. Independent of response typing.
- [ZEP-0165](./ZEP-0165.md) — unify `Task` and `Future` into a single async handle. Implemented:
  collapses the eager `Future` wrapper into `Task`, keeps `spawn`/`await` on `Task`, and supersedes
  ZEP-0120's `Future` type. The blocking direct-style policy, effect capture, cancellation, and
  structured-scope semantics are retained. Its companion [ZEP-0164](./ZEP-0164.md) supplies the
  `Await` carrier and must ship the blocking entry handler with it so `main` stays ergonomic.
- [ZEP-0164](./ZEP-0164.md) — non-generic `Await` carrier over `Completion` and blocking entry
  handler. Implemented: adds a non-generic `Await` effect that responds `Unit` and carries a `Completion` view, changes `await`
  to `performs Await, E` followed by `Task.value()`, and installs a host-side blocking frame around
  the program entry. It stays identity-erased, so no effect-application ABI, wildcard handler,
  erased join, or class reification is needed. It depends on ZEP-0165's unified `Task` handle and
  ZEP-0126's entry contract.
- [ZEP-0119](./ZEP-0119.md) — one-shot continuations, deep handlers, and cancellation.
  Implemented: defines level-3 handlers for pull generators and general effect handlers, keeps
  blocking `await` as the default, unifies continuation cancellation with ZEP-0112, ships the Loom
  backend behind the provider boundary, and implements tail-resume transfer, per-`handle`
  generation tokens, and task cancellation delivered to a suspended continuation. The portable
  compiler-managed backend moved to the unscheduled [ZEP-0172](./ZEP-0172.md); public-API C stays
  rejected for generator yields. Source-level debug metadata and IDE stepping moved to
  [ZEP-0173](./ZEP-0173.md), because the gap is compiler debug output rather than continuation
  semantics.
- [ZEP-0066](./ZEP-0066.md) — standard-library TOML parser. Implemented: `zeron.parsers.toml`
  exposes an ordered table model, scalar/date-time/array/table values, and typed parse errors on
  top of `tomlj`.
- [ZEP-0067](./ZEP-0067.md) — standard-library XML parser. Implemented: `zeron.parsers.xml`
  exposes elements, namespaces, ordered attributes, direct text, child elements, and typed errors;
  DOCTYPE and external resources are disabled.
- [ZEP-0152](./ZEP-0152.md) — standard-library randomness. A seedable `Random` with primitive and
  bounded generation, uniform collection picking, and in-place shuffling.
- [ZEP-0153](./ZEP-0153.md) — descriptive statistics in `zeron.math`. Mean, median, variance, and
  standard deviation with explicit population and sample variants and explicit empty-input results.
- [ZEP-0154](./ZEP-0154.md) — ordered collections. Implemented: a binary-heap `PriorityQueue`
  and `SortedSet`/`SortedMap` ordered by `Comparable`. The ordered map and set currently use
  sorted parallel arrays with `O(n)` insertion and removal; replacing them with the proposed
  red–black tree does not change the public surface.
- [ZEP-0155](./ZEP-0155.md) — binary buffers and encodings. `ByteBuffer`, `ByteReader`, endianness,
  LEB128 varints, bit helpers, and checked hex and Base64 codecs in `zeron.buffer`.
- [ZEP-0156](./ZEP-0156.md) — text formatting and regular expressions. A placeholder `Formatter`
  and a compiled `Regex` with matches, group access, replacement, and match iteration.
- [ZEP-0157](./ZEP-0157.md) — collection building APIs. `List.build`, `Set.build`, `Map.build`, and
  `Stream.build` receiver-lambda blocks over curated builder types.
- [ZEP-0169](./ZEP-0169.md) — standard-library test split and `@CompileFailure`. Implemented for
  the infrastructure slice and the suite migration: test targets accept `compile-failure-roots`,
  fixtures compile in process against `code`/`message` expectations, `zeron test` gained `--filter`,
  `--list`, `--fail-fast`, assertion-message output, and an error count, and `stdlib-tests/` holds
  the runtime suite with a coverage-parity table. Per-test timing, the JSON report, and JSON
  diagnostics are [ZEP-0175](./ZEP-0175.md)'s `Implemented` follow-up. Release support
  for the expanded library surface, not a language feature.
- [ZEP-0171](./ZEP-0171.md) — fail-fast concurrent scopes and the `concurrent` helper.
  Implemented: makes fail-fast the default for `ConcurrentScope`, adds `openManual`/`openManualWith` as the
  caller-coordinated escape hatch, narrows `dispose` to effect-free `Unit`, and adds
  `concurrent`/`concurrentWith` receiver-lambda blocks that install the blocking `Await` handler
  and cancel-and-join leftovers on exit. The first genuine task failure cancels siblings and is
  reported at a join or at close if unobserved. A fully typed close-time failure needs
  binder-dependent effect rows and remains future compiler work.
- [ZEP-0174](./ZEP-0174.md) — `if` guards in do-notation through `Filterable`. Implemented: adds
  `if (condition);` clauses that lower to witness-dispatched `filter`, requires `Filterable<F>` in
  addition to `Monad<F>` for guarded blocks, and supplies `Option` and `Stream` implementations
  while leaving `Result<_, E>` without a default. No runtime or ABI change; parser, resolution, and
  standard-library surface only.
- [ZEP-0172](./ZEP-0172.md) — portable compiler-managed continuation backend. Draft,
  `Unscheduled`, split out of ZEP-0119: owns the state-machine transform, the descriptor and
  API-index schema change, cleanup states, stack-trace costs, and the 1 µs/1 KB gate. It is not part
  of this bundle and does not change ZEP-0119's shipping backend.
- [ZEP-0173](./ZEP-0173.md) — source-level debug metadata and IDE stepping. Draft, `Unscheduled`,
  split out of ZEP-0119's validation: owns `SourceFile`/line/local metadata, readable generated
  names or a source map, support-frame presentation, and the manual IDE stepping check. It affects
  every compiled Zeron program rather than the continuation contract, so it is not part of this
  bundle.

The library rows are additive and independent of the effect work. They are preferred over
bytecode-quality rows here because the bytecode-quality workstream is a compiler-wide emission
program and ZEP-0096 is ABI-changing primitive specialization; both would widen the release's
internal surface at the same time as the response-typing and continuation work.

The `0.9.0` acceptance queue is closed; all nineteen rows are `Shipped` / `0.9.0`. ZEP-0107 was
`Accepted` but stayed `Unscheduled` because its implementation needed the generic-effect propagation
work that ZEP-0005 leaves deferred, namely applications containing type parameters, forwarding
through generic calls, and omitted handler arguments; it is now `Superseded` by
[ZEP-0190](./ZEP-0190.md). ZEP-0121 remains `Deferred` and outside the bundle. ZEP-0111 shipped in `0.7.0`,
ZEP-0110 is superseded by [ZEP-0146](./ZEP-0146.md), which shipped in `0.8.0`, and ZEP-0120 is
superseded by [ZEP-0165](./ZEP-0165.md), which shipped the unified `Task` surface in `0.9.0`
together with [ZEP-0164](./ZEP-0164.md)'s `Await` carrier and entry handler.

### `0.10.0` — model metadata, scoped resources, and static verification

`0.10.0` shipped on 2026-12-02 with thirteen rows across five workstreams:

- Scoped resources: [ZEP-0184](./ZEP-0184.md), [ZEP-0160](./ZEP-0160.md),
  [ZEP-0161](./ZEP-0161.md), and [ZEP-0185](./ZEP-0185.md) add nominal `Self`, scoped values,
  scoped receiver methods, and scoped contracts and extensions.
- Model metadata: [ZEP-0097](./ZEP-0097.md) adds annotations to model mapping clauses.
- Language ergonomics: [ZEP-0163](./ZEP-0163.md), [ZEP-0168](./ZEP-0168.md),
  [ZEP-0186](./ZEP-0186.md), and [ZEP-0170](./ZEP-0170.md) improve inherited generic receiver
  inference, contract return refinement, pipe stages, and the `for`/`do` boundary.
- Test infrastructure: [ZEP-0175](./ZEP-0175.md) adds per-test timing, JSON test reports, and JSON
  diagnostics.
- Static verification: [ZEP-0138](./ZEP-0138.md), [ZEP-0139](./ZEP-0139.md), and
  [ZEP-0140](./ZEP-0140.md) add the predicate/fact IR, checked guarded-newtype construction, and
  comparison and refined-type flow facts.

The [archived release plan](../releases/0.10.0.md) records the selected scope and release
engineering; the [changelog](../../CHANGELOG.md) summarizes user-facing changes.

### `0.11.0` — stabilization, soundness, and developer tooling

`0.11.0` shipped on 2026-12-10 with 21 ZEPs across 26 workstream parts:

- Effect type safety and aliases: [ZEP-0190](./ZEP-0190.md) and
  [ZEP-0191](./ZEP-0191.md); contextual diagnostic suggestions:
  [ZEP-0193](./ZEP-0193.md).
- Scoped resources: [ZEP-0158](./ZEP-0158.md), [ZEP-0162](./ZEP-0162.md),
  [ZEP-0202](./ZEP-0202.md), [ZEP-0222](./ZEP-0222.md), and
  [ZEP-0223](./ZEP-0223.md). Class-pattern stabilization added
  [ZEP-0216](./ZEP-0216.md).
- Numeric stabilization and suffix providers: [ZEP-0217](./ZEP-0217.md) and
  [ZEP-0218](./ZEP-0218.md); operator capabilities and indexing:
  [ZEP-0219](./ZEP-0219.md), [ZEP-0220](./ZEP-0220.md), and lambda inference
  [ZEP-0228](./ZEP-0228.md).
- Lint configuration [ZEP-0221](./ZEP-0221.md) and sound static verification:
  [ZEP-0195](./ZEP-0195.md) and [ZEP-0196](./ZEP-0196.md).
- The stateful REPL [ZEP-0194](./ZEP-0194.md), switch-bootstrapped match dispatch
  [ZEP-0183](./ZEP-0183.md), `Unit`-as-`void` [ZEP-0198](./ZEP-0198.md), and lambda/shape emission
  [ZEP-0199](./ZEP-0199.md).

Bytecode-quality part 1 ([ZEP-0095](./ZEP-0095.md)) was dropped before release because its
compiled-mode measurement and generated matrix were incomplete; it remains `Accepted` and
`Unscheduled`. The [archived release plan](../releases/0.11.0.md) records the complete disposition
and publication checklist; the [changelog](../../CHANGELOG.md) summarizes user-facing changes.

### `0.12.0` — scoped container arc, static verification, aggregate syntax, canonical witnesses, and wall-clock time

`0.12.0` shipped on 2026-12-22 with 17 ZEPs across 17 workstream parts:

- Scoped resources: [ZEP-0197](./ZEP-0197.md), container transformations and equality
  [ZEP-0224](./ZEP-0224.md), mutable containers and projections [ZEP-0225](./ZEP-0225.md),
  origin joins and empty origins [ZEP-0226](./ZEP-0226.md), standard-library admissibility
  [ZEP-0227](./ZEP-0227.md), affine function parameters [ZEP-0235](./ZEP-0235.md), `borrow`
  parameters and filtering [ZEP-0236](./ZEP-0236.md), origin equations and combinators
  [ZEP-0237](./ZEP-0237.md), and read-only collection views [ZEP-0238](./ZEP-0238.md).
- Static verification: predicate functions and call-site fact transfer
  [ZEP-0141](./ZEP-0141.md), interval and difference-bound facts [ZEP-0142](./ZEP-0142.md),
  range-loop facts [ZEP-0143](./ZEP-0143.md), and parameter refinements
  [ZEP-0144](./ZEP-0144.md).
- Language ergonomics: type-directed aggregate literals [ZEP-0229](./ZEP-0229.md) and
  aggregate patterns [ZEP-0230](./ZEP-0230.md).
- Witness coherence: canonical evidence capture [ZEP-0231](./ZEP-0231.md).
- Library breadth: wall-clock timestamps and clocks [ZEP-0248](./ZEP-0248.md).

Bytecode-quality part 1 ([ZEP-0095](./ZEP-0095.md)) was dropped before release because its
compiled-mode measurement and generated matrix were incomplete; it remains `Accepted` and
`Unscheduled`. The [archived release plan](../releases/0.12.0.md) records the complete disposition
and publication checklist; the [changelog](../../CHANGELOG.md) summarizes user-facing changes.

### Future work

Future work is planned in concern-based workstreams. The central
[workstream index](../workstreams/README.md) lists every concern, its parts, statuses, dependencies,
and current focus. The current workstreams include:

- [model metadata](../workstreams/model-metadata/README.md) and
  [scoped resources](../workstreams/scoped-resources/README.md) for declaration/model and resource
  surfaces;
- [Java interop](../workstreams/java-interop/README.md) for the remaining interoperability
  inventory;
- [test infrastructure](../workstreams/test-infrastructure/README.md) and
  [continuation tooling](../workstreams/continuation-tooling/README.md) for development and runtime
  support;
- [bytecode quality](../workstreams/bytecode-quality/README.md) for emission and optimization work;
- [static newtype verification](../workstreams/static-verification/README.md) for the predicate and
  fact program;
- [numeric surface](../workstreams/numeric-surface/README.md) for literals, units, suffixes, and
  operators;
- [effect type safety and aliases](../workstreams/effect-type-simplification/README.md),
  [failure forms and generic handlers](../workstreams/failure-forms/README.md),
  [effectful iteration and push producers](../workstreams/push-producers/README.md),
  [higher-kinded abstractions](../workstreams/higher-kinded-abstractions/README.md), and
  [diagnostic usability](../workstreams/diagnostic-usability/README.md) for the newer proposed
  concerns;
- [value semantics and representation](../workstreams/value-semantics/README.md) for identity-free
  value semantics, explicit value classes, and the future value-class backend policy;
- [interactive REPL](../workstreams/interactive-repl/README.md) for stateful sessions, warning
  control, and transcript validation.

No part is assigned a release version. A release selects parts that are `Ready`; the active
[release plan](../releases/current.md) records candidates and selected scope, and the
[release ledger](../workstreams/README.md#release-ledger) records only what has shipped.

[ZEP-0107](./ZEP-0107.md) is now `Superseded` by [ZEP-0190](./ZEP-0190.md). Its ancestor-aware
runtime descriptor direction for generic effects is incompatible with exact effect identity.
Descriptor work that remains useful for exact applied identity belongs to
[ZEP-0015](./ZEP-0015.md). It was not part of the model metadata workstream.

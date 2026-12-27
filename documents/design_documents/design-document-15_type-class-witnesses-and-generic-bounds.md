# Type-Class Witnesses and Generic Bounds

## Status

This document is a historical design snapshot for applied contract bounds and non-nominal method
witnesses, including witnesses targeting nominal sum types. Generic functions and methods retain
applied contract bounds and pass hidden `MethodHandle` evidence where needed. Witness selection uses
source-level applied types; runtime evidence uses erased JVM descriptors.

ZEP-0059 supersedes the class-side constructor evidence described in this document: contracts no
longer declare constructor requirements, witnesses no longer map factories, and callers pass
non-generic factories explicitly or use HKT collection capabilities.

Constructor-family HKT contracts and conformance use the same compile-time evidence architecture but
are distinct from instance contracts and are specified in
[ZEP-0019](../zeps/ZEP-0019.md).

The API index preserves witness patterns and their implementation metadata across separately
compiled libraries. The current coherence validation rejects overlapping witness patterns it can
identify; a complete overlap solver for all generic patterns remains future hardening.

The witness model makes evidence relationships explicit as a language concept, in the direction of
type classes, while using compiler-passed method handles as the runtime representation. A class's
declared contract conformance remains authoritative for its instance methods. An explicit witness
may provide instance-method evidence for a target that does not declare that contract.

ZEP-0135 refines this snapshot's provision model. A witness provides only the contract it is
declared for; contracts in its `requires` chain are separate requirements resolved to their own
canonical providers. Operations dispatch through the contract that declares them, and inherited
operations are never selected from a child witness. The paragraphs below that describe inherited
methods as part of one witness implementation are superseded by that owner-directed model.

## Applied contract bounds

A generic bound denotes a complete applied contract type, not merely a raw contract name. For
example, `Sink<Int>` and `Sink<String>` are distinct constraints even though both erase to the same
JVM interface. Substitution and generic inference retain all nested contract arguments at source
level. Generic declarations combine invariant-by-default parameters, checked declaration-site
covariance, and use-site projections; see
[design-document-19_generic-type-system.md](design-document-19_generic-type-system.md) for the
current system-wide status.

Generic functions and methods may bind a type parameter to an applied contract. Construction for a
generic family uses an HKT capability such as `CollectionBuilder<C<_>>`, not a behavioral contract:

```zeron
import zeron.collections.CollectionBuilder;

fn collectInto<E admits nullable + mutable, C<_>: CollectionBuilder<C>>(
    source: Iterable<E>
): &C<E> {
    let result = C.empty<E>();
    for (let item in source) C.add(result, item);
    return result;
}
```

Applied bounds such as `C: Sink<E>` retain their type arguments during resolution and conformance
checking, even though those arguments erase in JVM descriptors. Mutating instance operations are
available through a bound when the receiver is a mutable reference. Constructor-family operations
use HKT evidence; a factory for one concrete type is passed explicitly.

The accepted constrained-lambda rule in
[ZEP-0003](../zeps/ZEP-0003.md) uses the same applied-bound and evidence-selection semantics. Bounds
inferred from a directly let-bound lambda body (including substituted bounds of generic callees)
must be discharged statically at each specialization. Selected evidence is captured by that
monomorphic closure variant; it is not looked up at runtime, and an unsatisfied or ambiguous bound
is a compile-time diagnostic tied to the use and the lambda binding. This does not change witness
coherence or API-index metadata, because these schemes are local and are not serialized.

Generic class parameters may also declare applied contract bounds. A class application must satisfy
each bound after substituting all class arguments. Evidence for class parameter bounds is selected
at construction and retained in private final `MethodHandle` fields on the instance; instance
methods load evidence from the receiver. Construction through Zeron uses a hidden evidence-bearing
descriptor. The ordinary erased Java constructor or named-factory entry point throws
`UnsupportedOperationException` when evidence is required, while Java may call instance methods on
objects constructed by Zeron.

Contract type parameters may declare the same bounds. Every generic contract application, required
contract, witness contract, and nominal conformance validates the substituted bounds. A generic
implementer must explicitly bound its type parameters sufficiently to meet those requirements.
Generated contract interfaces expose synthetic evidence accessors for their bounded parameters;
default methods use those accessors, and implementing instances retain the selected handles. This
lets bounded contract defaults work through ordinary interface dispatch without runtime witness
lookup. The library index already records bounds on contract type parameters, so this feature does
not change its binary schema.

## Conformance and witness declarations

An existing class declaration remains the source of nominal instance conformance:

```zeron
class IntList is Sink<Int> {
    public constructor new;
    public mut add(value: Int): Unit { }
}
```

That conformance automatically supplies evidence for `Sink<Int>` instance-method use. A witness
does not create a second instance or replace a declared nominal conformance. Contracts have no
class-side factory requirements; a generic API uses an HKT capability for a type family or accepts
an explicit factory for a concrete type.

Contracts with static method requirements can be implemented nominally, including requirements
inherited through contract composition. A public class-scoped `static fn` satisfies a matching
static requirement directly. A first-order `implementation Contract { ... }` block can supply
`static fn` entries when the requirement refers to the class's type parameters or when the
implementation should be grouped explicitly. Explicit block entries take precedence over class
static functions, and static contract defaults fill the remainder. A witness still supplies the
contract implementation as a whole for non-nominal targets; it cannot be added alongside a nominal
class conformance, including one with static requirements.

For a non-nominal target, witness methods provide contract instance-method evidence:

```zeron
public contract Display {
    toString(): String;
}

witness Display for Int {
    fn toString(): String = intToString(this);
}
```

A sum target is witnessed once as the sum type, not once per case:

```zeron
type Maybe<T> = Just(value: T) | Nothing;
contract Describable {
    describe(): String;
}
witness<T> Describable for Maybe<T> {
    fn describe(): String = match (this) {
        case Maybe.Just(_) -> "just";
        case Maybe.Nothing() -> "nothing";
    };
}
```

The helper receives the sum value, and its body may inspect cases using exhaustive `match` or case
refinement. This supplies evidence only for the sum target; it does not establish contract
conformance for generated case classes or automatically synthesize a witness for each case.
Generic witness target patterns must cover the sum's complete type-parameter pattern.

A non-nominal witness implements the abstract instance methods declared directly by its own
contract. It does not implement methods inherited from a prerequisite contract; those methods
belong to the prerequisite's own witness. If an own-contract method is omitted and the contract
provides a default implementation, the default is lowered as a static witness implementation. It
receives the target and any prerequisite evidence needed by contract calls made within the
default.

A `delegating witness` opts into synthesizing forwarding implementations for abstract,
non-static, non-mutating requirements that match public instance methods declared directly on its
target class. Explicit witness methods take precedence; defaults continue to use their contract
implementations. Requirements without a compatible target method remain missing, and static
requirements must always be implemented explicitly. The witness declaration remains explicit
evidence; matching class members alone never introduce a witness.

Witness method implementations are read-only in this initial design: `mut` requirements are
unsupported, `this` is immutable, and implementations may access only public target members.
Witness bodies are not guaranteed to be effect-free; purity is not a Zeron semantic guarantee.

Generic witness declarations express complete applied patterns and prerequisite bounds:

```zeron
witness<T: Display> Display for Buffer<T> {
    fn toString(): String = render(this);
}
```

Prerequisite bounds are resolved recursively when selecting the witness. Each prerequisite is
resolved as a requirement in its own right: a canonical `default` witness for that contract and
target wins, and a named witness is used only when no default exists and exactly one named provider
is applicable. A witness for a child contract does not also provide its ancestors. Generic contract
methods are supported. The target does not need to declare nominal conformance when witness methods
supply the required behavior.

## Coherence, imports, and selection

Named and anonymous witness candidates are import-scoped. Witnesses declared in the current package
are implicitly active; a `package.*` import activates witnesses from that package. Explicit symbol
imports do not activate them. Canonical evidence—default witnesses, derived witnesses, and
class-scoped implementation blocks—travels with its target type and is active whenever the target
declaration is reachable, without requiring a type import. Separate packages may each define a
witness, but importing both can make a lookup ambiguous.

A contract bound may add the `canonical` qualifier (ZEP-0231). It requires the selected evidence at
every instantiation to come from that owner-scoped canonical provider set: intrinsics, nominal
conformance, derived evidence, `default` witnesses and bundles, and class-scoped `implementation`
blocks. Named witnesses, imports, `using witness`, and call-site `with witness` never satisfy it.
Canonical prerequisites resolve canonically as well, and derived or generic provider canonicality
is decided after type substitution. The obligation propagates through generic declarations, is not
part of type identity, and is exported as one flag per bound in API-index schema 33; older indexes
read bounds as ordinary.

ZEP-0232 adds an opt-in evidence index to class, function, and method type parameters. A binder
`T with w: Contract` appends its contract to the hidden evidence bounds and records the binder
name, canonical flag, and bound index in the type parameter. Applied types attach a witness with
`T with w`; the index is part of source-level applied identity but erased from JVM descriptors and
`AppliedTypeDescriptor`. Canonical binders and omitted witnesses share the canonical index, while
distinct arbitrary binders are distinct. Resolution validates witness lists, forwards binder
variables through generic calls, enforces canonical defaulting and HKT canonical requirements, and
rejects runtime `is`/`as?` tests on witness-indexed applications. API-index schema 39 records binder
metadata and applied witness references; older indexes read them as absent. ZEP-0233 adopts these
binders in `HashMap`, `HashSet`, `SortedMap`, and `SortedSet`, with canonical defaulting and
same-witness operations; the standard-library API version is 35 and the API-index schema stays 39.

For a concrete type and fully applied contract, there must be at most one applicable provider among
the active candidates. A witness provides exactly its declared contract, not every contract in that
contract's `requires` closure. Missing evidence is a compile-time error, and multiple applicable
providers are a compile-time ambiguity; resolution does not prefer the nearest scope or most recent
import. Overlapping patterns within an active witness scope are rejected. Witnesses must obey the
orphan rule: a witness is declared in the package of its contract or target type. Library metadata
must preserve enough information to validate coherence across compilation boundaries.

The compiler validates method signatures against the fully applied contract and checks declared
nominal conformance where present. A witness cannot claim an unrelated contract/type pattern.
Generic prerequisite bounds are part of witness applicability.

## Member lookup and generic body resolution

Direct calls on concrete receivers preserve this precedence:

1. Ordinary instance methods (including nominal contract dispatch).
2. Existing local, explicit-import, and star-import extension lookup tiers.
3. Witness methods in the active witness scope.

An applicable extension owns lookup even when its arguments are invalid; resolution reports the
extension error instead of silently falling back to a witness. An operation exposed by a contract
is selected from the witness for the contract that declares it. If the receiver's bounds reach the
operation through several contracts, resolution follows the declaring contract's prerequisite
evidence rather than choosing among sibling witnesses. A helper with an explicit generic contract
bound is the intended disambiguation mechanism when separate named providers compete.

HKT operations remain statically dispatched. An HKT contract operation whose first parameter is
marked `this: F<A>` may additionally be called as `value.operation(...)`; the marker is preserved
in the API index and receiver syntax supplies that first argument to the selected evidence helper.
The constructor-bound form `F.operation(value, ...)` remains equivalent. The selected helper comes
from the witness for the contract that declares the operation, even when the receiver's bound is a
child contract. Concrete nominal methods win before HKT receiver operations, and HKT operations
without the marker are not exposed as receiver calls.

When compiling a generic function, each applied behavioral or HKT bound contributes hidden evidence
parameters to its implementation signature. Calls through those bounds dispatch using the
corresponding evidence; they do not inspect an erased type parameter or perform runtime witness
lookup. Generic callers forward compatible evidence to other bounded functions. Direct callers
infer source type arguments, recursively select the unique witness or constructor implementation for
each substituted bound, and pass its hidden method handles.

Default contract methods selected for non-nominal targets are statically lowered as witness
implementations. Calls from those defaults to other contract requirements use the target's witness
evidence and any prerequisite evidence. Nominal class conformance continues to own instance-method
behavior; a standalone witness cannot change it.

## Display and string concatenation

Stringification uses the `Display` contract and its `toString` method. `String + T` requires
`Display` evidence for `T`. There is no fallback to host/JVM `Object.toString()`. Generic function
bodies must declare an explicit `Display` bound; the compiler does not infer hidden bounds from an
operator use.

`Display` is a non-generic contract: the witness target identifies the displayed type. It is for
user-facing text, not debugging output or serialization. Implementations should
present a useful textual form, avoid runtime representation details such as object addresses, and be
stable for a given value. There is no round-trip or escaping guarantee. Built-in `String` display is
the string itself, without quotes; consequently a derived enclosing value may not be unambiguously
parseable.

The canonical style for a derived nominal value uses source-level names and declaration order:
products include their type name and labeled fields, while sums include their type and case names
and labeled payloads. For example, a point may display as `Point(x=3, y=4)`, while an option may
display as `Option.Some(value=hello)` or `Option.None`. Generic type arguments and generated JVM
class names are omitted. Nested fields use their own `Display` implementation. Derivation is
opt-in: compiler-known products and sums are suitable candidates, while ordinary classes should
define a presentation intentionally because their internal state need not be their public display.
Types whose fields lack `Display` evidence cannot receive a derived implementation.

For nullable `T?`, stringification is built-in nullable lifting: null renders as `"null"` and a
non-null value uses `Display` evidence for `T`. No `Display` witness for `T?` is needed. Compiler-provided built-in
`Display` evidence covers `Int`, `Float`, `Boolean`, `String`, and `Unit`. `Array<T>` and `Any` are
deferred. `Eq<T>` now provides evidence-driven `==` and `!=` for built-in scalar types and through
explicit bounds, nominal conformance, and witnesses. Nullable lifting and structural equality for
sums, including direct self-recursion, are implemented; mutually recursive sum declarations remain
unsupported. See
[design-document-17_structural-equality-and-hashing.md](design-document-17_structural-equality-and-hashing.md).

## Numeric operator evidence

Operator dispatch now uses the first-order contracts in `zeron.numeric`: `Numeric<T>` enables `+`,
binary `-`, unary `-`, and `*`; `Fractional<T>` enables `/`. Generic code declares these bounds
explicitly, and the compiler selects and forwards static method-handle evidence through the same
contract machinery described above. `Integral<T>` extends `Numeric<T>` with quotient/remainder and
exact integer conversion; `Floating<T>` extends `Fractional<T>` with transcendental operations.

The removed `zeron.algebra` package no longer contributes contracts or standard-library witnesses.
Concrete `Int`, `Long`, and `Float` arithmetic retains intrinsic lowering. String concatenation
uses `Display` evidence. The hierarchy, exact literal carriers, and conversion rules are specified by
[ZEP-0071](../zeps/ZEP-0071.md).

## JVM representation and library metadata

The witness is runtime evidence; generic type arguments are not reified unless a parameter opts
in with `reified`. The implementation passes `java.lang.invoke.MethodHandle` values as hidden
evidence and invokes them with erased signatures; reified parameters add `AppliedTypeDescriptor`
hidden arguments after the evidence slots.
The API index preserves source-level applied bounds, function signatures, witness patterns, HKT
implementation metadata, method signatures, helper owners/names, and prerequisite bounds. Its
schema version must be advanced when the evidence metadata format changes.

Witness methods are emitted as static helpers rather than generated dictionary classes. HKT
declaration-site implementations are also static helpers, emitted in the implementing class so
their bodies can access its private members. Receiver-marked methods keep the receiver as the first
helper parameter; a public synthetic JVM helper does not add an ordinary source-level class method.
Generic signatures and method results use erased JVM descriptors, with casts where required.
Applied types and receiver markers remain available for compile-time resolution and separate
compilation.

For reflection compatibility, bounded generic functions and methods with method-level bounds expose
their ordinary erased descriptor; calling it directly from Java throws
`UnsupportedOperationException` because it has no witness context. Bounded class constructors and
named factories follow the same rule when construction requires evidence. Class instance methods
retain ordinary descriptors and can be called from Java on instances constructed by Zeron because
they load evidence from the receiver. Zeron-generated generic calls and specialized function
references use evidence-bearing descriptors where required.

## Decisions and remaining work

Agreed direction:

1. Applied contract arguments are preserved in bounds and witness identity.
2. Declared nominal conformance automatically supplies instance-method evidence and cannot be
   overridden by a witness.
3. Witnesses supply non-nominal instance-method implementations; constructor-family operations use
   HKT evidence, while a concrete factory is passed explicitly (ZEP-0059).
5. Evidence is selected statically, passed implicitly, and recursively composed from prerequisite
   bounds.
6. Non-nominal witness bodies are read-only, access only public target members, and have no purity
   guarantee. Declaration-site HKT implementation helpers may access private members of their
   implementing class.
7. The orphan rule is based on the package of the contract or target type.
8. The current package is implicitly in witness scope; package-star imports activate other witness
   packages, but explicit symbol imports do not.
9. `Display.toString` supplies `String + T`; nullable lifting and compiler-provided built-ins apply
   as described above. Generic bounds are explicit.
10. `Eq<T>` evidence drives `==` and `!=`; nullable values lift evidence, and sums synthesize
    structural evidence from their payload requirements.

Implementation must include generic and default witness methods, recursive evidence, import-scoped
ambiguity, built-in display, class-instance and bounded-contract-default evidence, API-index round
trips, separately compiled consumers, erased JVM signature checks, and negative diagnostics. A
complete overlap solver for every possible distinct generic-pattern pair remains future hardening.

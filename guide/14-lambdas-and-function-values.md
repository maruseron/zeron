# Lambdas and function values
<- [Previous: Generics](13-generics.md) | [Guide index](README.md) | [Next: Collections and iteration](15-collections-and-iteration.md) ->

Sometimes a function needs to do its main job while letting the caller choose one small part of
the work. For example, a program may need to apply different calculations to a number. Writing a
separate version of the main operation for each calculation would repeat code.

One solution is to pass the calculation itself to a function. In Zeron, functions can be used as
values: you can store one in a variable, pass it to another function, or return it from a
function.

## Passing a function as a value

A function type describes the inputs and result of a callable value. `(Int) -> Int` means a
function that takes an `Int` and produces an `Int`; the unary shorthand `Int -> Int` means the same
thing. A named function with that shape can be stored in a variable:

```zeron
fn double(value: Int): Int = value * 2;

let operation: (Int) -> Int = double;
let result = operation(21);
```

Here, `operation` holds the `double` function, so calling `operation(21)` produces `42`.
Writing down the function's type makes clear what can be passed in and what comes back.

A function can also receive another function as an input:

```zeron
fn apply(value: Int, transform: (Int) -> Int): Int =
    transform(value);

let result = apply(21, double);
```

`apply` does not need to know which calculation it will receive. It calls `transform` with the
value, and the caller chooses the behavior by supplying a function. This pattern is useful when
the surrounding task stays the same but one step varies, such as transforming each item or
checking whether an item meets a condition.

## Writing a lambda where you need it

For a small piece of behavior used in one place, declaring a separate named function can feel like
extra work. A **lambda** is a function written directly where it is needed, without giving it a
declaration name:

```zeron
let result = apply(21, value -> value * 2);
```

The part before `->` names the lambda's input; the expression after it is its result. Here the
lambda does the same calculation as `double`, but it is written right in the call. The expected
function type `(Int) -> Int` tells Zeron that `value` is an `Int`.

Lambdas can have more than one input, or none:

```zeron
let add: (Int, Int) -> Int = (left, right) -> left + right;
let readValue: () -> Int = () -> 42;
```

An expected function type, such as the annotation on each variable above, usually supplies the
input types. It also supplies input types to lambdas in both branches of a conditional expression:

```zeron
fn choose(flag: Boolean): (Int) -> Int {
    return if (flag) then (value -> value + 1) else (value -> value - 1);
}
```

When there is no clear expected type, add a type annotation so Zeron can determine the lambda's
inputs and result.

Lambda parameters may be annotated explicitly when that makes their types clearer:

```zeron
let increment: Int -> Int = (value: Int) -> value + 1;
```

A lambda takes the parameter mode of the expected function type, including `borrow` and `borrow
once`. For example, `list.filter((item) -> item.isEmpty())` on an affine container gives the lambda
parameter the `borrow once` element view. No explicit `borrow` annotation is added to lambda
parameters in this slice.

A lambda that captures a borrowed parameter is **call-scoped**. It may be invoked and passed to
another `borrow` parameter during the call, but it cannot be stored, returned, raised, or passed to
an ordinary or `once` parameter. A lambda that captures a call-scoped closure is call-scoped too.
Ignoring a borrowed parameter is valid, because doing nothing neither consumes nor retains it.

Function-type arrows associate to the right, so `Int -> Int -> Int` means a function from `Int` to
another function from `Int` to `Int`. A function with two inputs is still written `(Int, Int) -> Int`.

When a function parameter is the final argument, its lambda may be written after the ordinary call
arguments, or by itself when it is the only argument:

```zeron
let result = apply(21) { value -> value * 2 };
```

This is equivalent to passing the same lambda inside the call parentheses. For a unary function
parameter, the trailing lambda may omit its parameter list and use the implicit name `it`:

```zeron
let result = apply(21) { it * 2 };
```

The expected function type determines whether an arrowless trailing block has one parameter or
zero. Zero-parameter callbacks keep their existing block form; callbacks with multiple parameters
must name them explicitly.

Explicit call type arguments go before the trailing lambda:

```zeron
fn invokeWith<T>(action: () -> T): T = action();

let value = invokeWith<Int> { 42 };
```

## Property references

A lambda such as `user -> user.name` reads a property, but the value itself carries no
information about *which* property was read. When that matters — sorting, mapping, observing
changes, or describing a field to an API — write a **property reference** instead:

```zeron
class User {
    public property name: String;
    public property age: Int;
    public constructor new;
}

let byName: PropertyRef<User, String> = User::name;
let read: User -> String = User::name;      // implicit conversion
let name = read(User.new("Ada", 36));       // "Ada"
```

`User::name` names a property of a type; the left side of `::` is always a type, so qualified
names and applied generic owners such as `Box<Int>::value` also work. The reference has type
`PropertyRef<T, V>`, where `T` is the property's owner and `V` the property's type. Because it
is also callable as a reader, it converts implicitly to `T -> V` and can be used wherever a
function of that shape is expected:

```zeron
let maybeUser: Option<User> = Option.Some(User.new("Ada", 36));
let maybeName: Option<String> = maybeUser.map(User::name);
```

This works for any parameter typed `(T) -> V`, including generic selector parameters such as
`map`'s `(T) -> R`, so property references are ordinary function values wherever a reader is
expected. APIs whose parameter is not a reader — a comparator like `sortBy(compare: (T, T) -> Ordering)`,
for instance — still need a lambda.

The reference exposes these members:

| Member | Meaning |
| ------ | ------- |
| `get(owner: T): V` | Reads the property from a value of the owner type |
| `name: String` | The property's source name, such as `"name"` |
| `identity: String` | The declaring type's qualified name and the property's name, for example `"example.User#name"` |
| `id: PropertyId` | The declaration's identity as a `PropertyId`; `id.text()` equals `identity` |

`PropertyId` is the standard-library value that names a property declaration. It is not generic in
the owner or the value type, so it survives erasure and can be stored in a map or compared in bulk:
it implements `Eq` and `Hashable`, and its `text()` returns the same string as `PropertyRef.identity`.
Identities belong to declarations, so type arguments are not part of them: `Box<Int>::value` and
`Box<String>::value` denote the same property. Like `PropertyRef`, a `PropertyId` is created only by
the compiler.

Two references are equal when they denote the same declaration, so `User::name == User::name` is
true even when the two are written in different functions or different compiled libraries.
References to a class property and to a contract property with the same name are different
declarations: `User::name` and `Named::name` have different identities, and reading through
`Named::name` calls the getter virtually.

Property references are not constructed by hand: there is no public constructor, and only the
syntax `T::p` creates one. There is no `set` counterpart either; write an ordinary lambda over the
generated property writer when you need to assign. Referring to a property is allowed only where
the property itself is accessible.

Note that `::` keeps its existing meaning after a function name: `parse::<Int>` specializes a
generic function, while `User::name` denotes a property.

## Callable references

When a name after `::` is not a property, it can denote an instance or contract method, a
constructor, or a class-scoped static function:

```zeron
public class User {
    public property name: String;
    public constructor new;
    public constructor from(name: String) = User.new(name);

    public label(): String = this.name;

    public mut rename(name: String): Unit {
        this.name = name;
    }

    public static fn anonymous(): User = User.new("anonymous");
}

let label: MethodRef<User -> String> = User::label;
let rename: MethodRef<(&User, String) -> Unit> = User::rename;
let construct: ConstructorRef<(String) -> &User> = User::from;
let anonymous: StaticMethodRef<() -> &User> = User::anonymous;
```

A method reference's function type includes the receiver as its first parameter. The receiver is
read-only unless the method is `mut`, in which case it is a mutable reference. A constructor
reference has no receiver and returns a mutable reference; `Type::new` and named constructors
share `ConstructorRef<F>`. A static function reference has no receiver, and its declaring class
appears only in the identity.

Each reference exposes `name`, `identity`, `id`, and the underlying `callable` function value:

| Member | Meaning |
| ------ | ------- |
| `callable: F` | The function value; invoking it supplies the receiver first for methods |
| `name: String` | The method, constructor, or static function name |
| `identity: String` | Stable declaration identity, such as `"example.User#method#label"` |
| `id: CallableId` | The identity as a value; `id.text()` equals `identity` |

`CallableId` has `owner`, `name`, and a `kind` of `CallableKind.Method`,
`CallableKind.Static`, or `CallableKind.Constructor`. Type arguments are not part of an identity,
so `Box<Int>::value` and `Box<String>::value` denote the same declaration where applicable. Two
references are equal when their identities match, even across separately compiled libraries.

A reference also converts implicitly to its function type, so it can be passed wherever a function
of that shape is expected:

```zeron
let read: User -> String = User::label;
let make: (String) -> &User = User::from;
```

A contract reference uses the contract as its declaring symbol and dispatches virtually:
`Named::name` reads through the contract even when the value is a concrete implementation.

A generic callable is specialized with the existing `::<...>` form, or from a fully constraining
expected function type:

```zeron
let map: (Box<Int>, (Int) -> Int) -> Int = Box<Int>::map::<Int>;
```

Without either source of type arguments, the reference is rejected. Bound references such as
`user::label`, extension and witness methods, and static contract requirements do not form
callable references; write a lambda instead. A callable reference is a constant, so a model can
assign a constructor reference to a parent-contract property.

## Inferring a bound from operators

A lambda without parameter annotations normally needs an expected function type. One case is
different: a lambda written directly as the initializer of an immutable local `let` can infer a
bounded, generic type from the operators in its body.

```zeron
let add = (a, b) -> a + b;        // <T: Additive<T>> (T, T) -> T
let less = (a, b) -> a < b;       // <T: Comparable<T>> (T, T) -> Boolean
let ratio = (a, b) -> a / b;      // <T: Divisible<T>> (T, T) -> T

let total = add(1, 2);            // Int, using Additive<Int>
let ordered = less(1.5, 2.5);     // Boolean, using Comparable<Float>
```

Each operator contributes a capability requirement instead of fixing a concrete type, following the
same contracts as direct operator resolution:

| Form | Inferred requirement | Types |
| --- | --- | --- |
| `a + b` | `Additive<T>` | operands and result are `T` |
| `a - b` | `Subtractive<T>` | operands and result are `T` |
| `-a` | `Negatable<T>` | operand and result are `T` |
| `a * b` | `Multiplicative<T>` | operands and result are `T` |
| `a / b` | `Divisible<T>` | operands and result are `T` |
| `a < b`, `a <= b`, `a > b`, `a >= b` | `Comparable<T>` | operands are `T`; result is `Boolean` |

A numeric literal operand is the exception: `value -> value + 1` and `(a, b) -> a / 2` keep the
aggregate requirement (`Numeric<T>` for `+`, `-`, `*`, and unary `-`; `Fractional<T>` for `/`),
because the literal still needs aggregate construction evidence and the aggregate entails the
capability. A type that provides only `Additive` therefore works with `(a, b) -> a + b` but not with
`value -> value + 1`.

The inference is rank-1: the lambda becomes a polymorphic function value whose binders are solved
separately at each call, so `add` above works for `Int`, `Long`, `Float`, or any other type with
active `Numeric` evidence. The evidence is not captured once; each use checks the requirements at
its own type. If no evidence is available at a use site, that call is an error even though the lambda
itself was accepted.

For operator inference, all of these must hold: the lambda initializes an immutable local binding,
there is no expected function type, at least one parameter is unannotated, and the body uses a
mapped operator. An expected type wins and is checked without this scheme. A lambda stored in a
reassignable binding is not generalized, because different assignments could require incompatible
instantiations. Annotating one or more parameters also constrains the result, and any parameter that
remains unresolved is diagnosed rather than defaulted.

String concatenation follows the same direction as resolution. `x -> "value: " + x` infers a
`Display` requirement for the parameter, because only a `String` left operand concatenates. A
parameter on the left of a `String` operand is inferred as `String`, so `x -> x + "!"` becomes
`(String) -> String`. Two unresolved operands keep the numeric reading.

Some operators are deliberately outside the mapping. Equality and identity operators do not
contribute a requirement, and mixed operand types are not promoted by this inference. When an
operator's operands are already concrete, ordinary checking applies and no hidden requirement is
added.

### Callable parameters

Invoking a parameter gives it a function type built from the invocation: the arguments become its
parameters and its result is a fresh binder.

```zeron
fn double(value: Int): Int = value * 2;

let apply = (value, f) -> f(value);      // <T, R> (T, (T) -> R) -> R
let total = apply(21, double);           // Int, using (Int) -> Int
let incremented = apply(20, (x: Int) -> x + 1);
```

Only the invocation's argument types and result become binders; the invoked parameter's own binder
disappears, so every binder has something to solve it at the call site. Later operators and callees
constrain the result, and a second invocation at another arity is diagnosed instead of guessed:

```zeron
let combined = (f, value) -> f(value) * 2;  // <T, R: Multiplicative<R>> (T, (T) -> R) -> R
```

The inferred scheme instantiates like any other generic function value: from the arguments at each
call, from an expected function type, or from explicit type arguments (`apply::<Int, Int>(...)`).
A parameter that is never invoked keeps an ordinary unconstrained binder, which caller inference
must supply.

## Polymorphic function values

A function type can quantify its own type parameters. A leading binder list makes it **rank-2**:
the receiver may apply the same function value at several types.

```zeron
fn applyTwice(f: <T> (T) -> T, value: Int): Int = f(f(value));

let identity = <T> (value: T) -> value;
let result = applyTwice(identity, 21);
```

A generic lambda infers its binders from annotated parameters when it is assigned to an immutable
`let` or passed where a polymorphic function type is expected. Bounds and `reified` markers work as
they do on function declarations:

```zeron
let describe: <T: Display> (T) -> String =
    <T: Display> (value: T) -> value.toString();
```

A generic named function can also be used directly where a fully constraining polymorphic type is
expected; each application instantiates its binders. Polymorphic function values cannot be stored
in fields or mutable bindings, and a generic lambda cannot implement a contract whose single
method is generic. Effect-kinded binders and binder-dependent effect rows are not supported in
this version.

## Receiver functions

A receiver function adds a typed receiver context to a function value. Write the receiver type
before the explicit parameter list:

```zeron
Configuration.() -> Unit
Transaction.(Request) -> Result
```

The receiver is separate from the explicit parameters and is supplied when the function is called.
An expected receiver function type contextually types an ordinary lambda literal:

```zeron
contract Counter {
    value(): Int;
}

fn evaluate(counter: Counter, body: Counter.() -> Int): Int =
    counter.body();

fn incremented(counter: Counter): Int =
    evaluate(counter, () -> value() + 1);
```

Inside that lambda, unqualified members resolve against the receiver. Parameters and local
declarations shadow receiver members; `this` refers to the current receiver. In nested receiver
lambdas, qualify an enclosing receiver as `EnclosingType.this`.

Unqualified writes use the same receiver context when it is clear enough: assigning to a public
`mut` property on a mutable receiver such as `&Builder.() -> Unit` updates that property, so
`value = 42` is equivalent to `this.value = 42`. A read-only receiver, a non-`mut` property, or a
private property still uses its ordinary access rules and reports the corresponding error.

Receiver functions remain first-class values: they can be stored, passed, and returned. Invoke a
receiver function with receiver-call syntax, `receiver.callback(arguments)`. A compatible
receiver-function value in scope takes precedence over ordinary member or extension lookup. The
receiver's reference capability is preserved, and receiver functions are distinct from ordinary
functions that happen to take the receiver as their first explicit parameter; there is no implicit
conversion between the two types.

## Using values from the surrounding code

A lambda can also use names that were declared around it. This is called **capturing** those
values:

```zeron
fn addOffset(value: Int, offset: Int): Int {
    let adjust = item -> item + offset;
    return adjust(value);
}
```

The lambda uses `offset` even though `offset` is not one of its own inputs. It captures the value
of `offset` from the surrounding function. The captured value is copied when the lambda is
created, and the lambda cannot change the surrounding variable.

For that reason, a lambda cannot capture a `let mut` local and change or reassign it. If you need
shared changing state, put that state in an object or another explicitly shared value and capture
its reference. The object's reference capability still determines whether the lambda may change
the object; capturing a reference does not grant extra permission.

## Inspecting a predicate with `CodeModel`

Some APIs need to inspect a predicate instead of executing it. For example, a database library
can translate a predicate into a parameterized SQL condition. Give the parameter the
`CodeModel<F>` type and the call site supplies a model instead of a function value:

```zeron
import zeron.compiler.CodeModel;

fn where(
    predicate: CodeModel<(User) -> Boolean>
): Query<User> { ... }

query.where(user -> user.age >= minimumAge);
```

The wrapper type selects model mode. The same lambda with a plain `(User) -> Boolean` parameter
remains an ordinary function value.

The argument is an inline lambda or a property reference such as `User::name`. Both spellings
produce the same model, so a selector can be written either way:

```zeron
users.orderBy(User::name);
users.orderBy(user -> user.name);   // equivalent
```

The compiler resolves and type-checks the argument normally, then builds an immutable model. The
model exposes `parameters`, `body`, `captures`, and `location`. Every node carries a `shape`, a
`sourceType`, and a `location`:

| `shape` variant | Meaning |
| --------------- | ------- |
| `ParameterNode(position)` | A reference to the lambda's parameter at `position` |
| `CaptureNode(slot)` | A captured value, by `slot` in `captures` |
| `LiteralNode(value)` | A literal, tagged as `BooleanLiteral`, `StringLiteral`, `IntegerLiteral`, `DecimalLiteral`, `FloatLiteral`, or `NullLiteral` |
| `PropertyAccessNode(receiver, propertyId)` | Reading `propertyId` from `receiver` |
| `ComparisonNode(comparison, left, right)` | A comparison with one of the `ComparisonOperator` cases |
| `AndNode`, `OrNode`, `NotNode` | Boolean operators |
| `NullTestNode(operand, isNull)` | A null test |

Types are a sealed `CodeType`: a nominal type with its arguments, a nullable type, or a function
type. Matching on shapes and types is exhaustive, so adding a variant later stops a consumer's
`match` from compiling instead of silently falling through. `children()` returns a node's direct
children for generic traversals.

Captured values are evaluated once when the call is made and are available separately from the
expression tree, so a query library can bind them as SQL parameters rather than embedding them in
generated SQL. A capture whose type is `String`, `Boolean`, an integer type, `Float`, or `null` —
including nullable variants — is a `LiteralCapture`, fully typed; any other immutable value is an
`OpaqueCapture` whose meaning comes from the capture's `sourceType`.

Models and nodes compare structurally with `==` and hash consistently. Locations, parameter names,
capture names, and capture values do not take part, so `x -> x.age >= 18` equals
`u -> u.age >= 18`, and two calls that build the same expression with different captured values can
share a translation plan. `selectedProperty(model)` returns the `PropertyId` when the model is
exactly a property read on its only parameter, and `null` otherwise.

The initial model expression subset does not include arithmetic, method calls, mutation, or
control flow; unsupported expressions are rejected rather than executed. Only an inline lambda or a
property-reference literal is accepted: a `PropertyRef` value or a stored function has no source
expression at the call site and is rejected. A `CodeModel<F>` is not an executable function. If an
API needs both the model and a callback, declare separate parameters for them.

## Named functions or lambdas?

Use a named function when its behavior is useful in several places, when its name helps explain
what it does, or when it needs its own generic type parameters. Use a lambda for a short,
one-off operation that is easiest to understand next to the call that uses it. Either way, a
function value has a type that describes its inputs and result.

## Calling a function value expression

An argument list can follow any expression whose type is a non-null function value. This applies to
call results, groupings, conditional expressions, array elements, and function-valued properties:

```zeron
let add: Int -> Int -> Int = (left) -> (right) -> left + right;
let total = add(20)(22);           // curried application

let choose = if (useAdd) then add else subtract;
let value = choose(41)(1);

let callbacks: Array<() -> Int> = [() -> 42];
let answer = callbacks[0]();
```

The callee expression is evaluated exactly once, before its arguments. A nullable function value
can be called with safe invocation, written `?.()`:

```zeron
fn maybe(flag: Boolean): (Int -> Int)? =
    if (flag) then (value -> value + 1) else null;

let result: Int? = maybe(true)?.(41);   // 42
let missing: Int? = maybe(false)?.(41); // null
```

If the callee is `null`, the arguments are not evaluated and the result is `null`; otherwise the
function runs normally. The result is always nullable, even when the function returns a non-null
type. An ordinary call such as `maybe(flag)(41)` still requires the callee to be non-null, so use a
null check or `!!` when that is the intended guarantee.

Calling a receiver function through a bare expression is rejected because there is no receiver.
Generic function values are instantiated from the arguments using the same rules as a generic
function held in a variable. Effects from the callee expression and from the invoked function are
both part of the call.

## How lambdas are represented

At runtime, Zeron represents each distinct function shape with a generated interface that has one
callable method. Lambdas with the same input and result types share that interface, while each
lambda keeps its own behavior. When a lambda captures values, those values are stored with the
function object when it is created.

The exception is a lambda used where the expected parameter type is an explicit Java functional
interface, such as `java.util.function.Function` or `Predicate`. [ZEP-0148](../documents/zeps/ZEP-0148.md)
implements this conversion: the compiler discovers the interface's single abstract method from
class-file metadata, infers the lambda parameters from that method, and uses the Java interface
directly instead of a generated Zeron shape. A top-level function reference converts the same way,
but a stored function value requires an explicit adapter. A converted callback must have an empty
`performs` row, because a Zeron raised effect would otherwise escape into Java.

Receiver functions have a distinct generated shape. Their receiver is the first runtime argument,
followed by their explicit parameters.

These generated names and interfaces are implementation details. In Zeron source, a function type
is described by its inputs and result, not by the name of a generated runtime interface.

## Functions that consume their argument

A `once` marker in a function type means that the function consumes the value. The caller gives up
the value, and the function must not use it again.

```zeron
fn visitAll(items: once AffineList<File>, visit: (once File) -> Unit): Unit =
    items.forEach(visit);
```

The marker is part of the function type. A plain function value cannot go where a `once` parameter
is expected, and a `once` function value cannot go where a plain one is expected. A lambda written
at the call site takes the mode from the expected type, so `(file) -> ...` is enough.

A `once` parameter also changes the return rule. When the function returns the same value it
consumed, write the result as `once` too:

```zeron
fn forward(value: once File): once File = value;
```

<- [Previous: Generics](13-generics.md) | [Guide index](README.md) | [Next: Collections and iteration](15-collections-and-iteration.md) ->

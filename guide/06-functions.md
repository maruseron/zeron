# Functions
<- [Previous: Expressions and control flow](05-expressions-and-control-flow.md) | [Guide index](README.md) | [Next: Arrays and strings](07-arrays-and-strings.md) ->

A function is a named piece of a program that does one job. Give it a name, describe any
information it needs, and then call it whenever you need that job done. For example, this
function adds two numbers:

```zeron
fn add(left: Int, right: Int): Int = left + right;
```

The names `left` and `right` are parameters: they are the inputs the function receives each time
it is called. `Int` says what kind of value each input must be, and the `: Int` after the closing
parenthesis says that the function produces an integer. Call it by writing its name and supplying
the inputs:

```zeron
let total = add(20, 22);
```

Here, `20` and `22` are arguments: the actual values supplied for the parameters. The call
produces `42`, which is stored in `total`.

By convention, function and variable names use **camelCase**, as in `add`, `left`, and `total`.
Types use **PascalCase**, as in `Int` and `String`.

## Two ways to write a function body

When a function's work is one expression, write `=` followed by that expression:

```zeron
fn double(value: Int): Int = value * 2;
```

This is concise and makes the result direct: the expression after `=` is the value returned by
the function. Use this form for a small calculation or a simple choice.

When the work takes several steps, use a block in braces. A block can declare local values, make
decisions, and perform several actions. Use `return` to give back the result:

```zeron
import zeron.io.println;

fn reportTotal(left: Int, right: Int): Unit performs IoFailure {
    let total = add(left, right);
    println(total);
}
```

`Unit` means the function is called for its action rather than for a useful result. Here, the
function calculates a total and prints it; a caller cannot use the call as a number. An explicit
return type may be omitted when it is `Unit`, but writing `: Unit` can make the purpose clearer
when learning or reading a library.

A function that produces a useful value should say what that value's type is and return one on
every path that finishes normally:

```zeron
fn larger(left: Int, right: Int): Int {
    if (left > right) return left;
    return right;
}
```

Choose an expression body when it makes a simple result easier to see. Choose a block body when
the function needs multiple steps, local names, or more than one return path. Both forms declare
ordinary named functions; the difference is how their work is written.

## Calling and organizing functions

Arguments are supplied in parameter order. The compiler checks that each call provides compatible
values for the parameters and that the function's returned value matches its declared result type.
When a call does not fit the declaration, Zeron reports the problem while building the program,
before running it.

Functions are useful for giving repeated work one clear name. Instead of copying the same
calculation into several places, write it once and call it wherever needed. Choose names that
describe the job, and keep each function focused enough that its inputs and result are easy to
understand.

## Predicate functions

A `predicate fn` declares a Boolean function whose expression body the compiler can use as a reusable
fact. Unlike an ordinary Boolean function, a direct call in a condition transfers the formula to the
true path and its exact negation to the false path:

```zeron
predicate fn isInBounds(index: Int, length: Int) =
    index >= 0 and index < length;
```

A predicate can relate several parameters. Its parameters must be non-nullable `Int`, `Long`,
`Boolean`, `String`, a guarded newtype over one of those scalar carriers, or an array or string
reference observed only through `.length`. The body may use comparisons, `and`, `or`, `not`,
supported overflow-safe terms, and direct calls to other acyclic predicates. Ordinary calls,
allocations, mutable reads, effects, type or null tests, and `Float` terms are rejected; use an
ordinary Boolean function for those.

The formula is useful with guarded newtype construction as well as ordinary conditions:

```zeron
public newtype Positive = Int where value > 0;

predicate fn isPositive(value: Int) = value > 0;

fn makePositive(value: Int): Positive {
    if (isPositive(value)) {
        return Positive.new(value); // accepted: the true path knows value > 0
    }
    return Positive.new(1);
}
```

On the false path the negation is available, so the compiler can also reject a guarded construction
that the predicate has disproved. A predicate called with a non-stable argument still returns the
right Boolean, but establishes no fact; calling one through a function value likewise transfers no
fact. Predicates are ordinary static Boolean functions at runtime, and public predicates export
their normalized formula through the compiled library API index.

The compiler also combines `Int` comparison facts as intervals and difference bounds. For example,
`index >= 0 and index < values.length` keeps both bounds in the branch, and
`values.length - 1` is a safe term because a length is never negative. The compiler does not assume
that arbitrary arithmetic such as `x + 1` cannot overflow; such a term establishes no fact unless
earlier facts prove the range. `Long` intervals and disequality ranges are not supported in this
version, and an unproven check keeps its runtime validation rather than reporting a failure.

## Parameter refinements

A parameter type can carry a `where` precondition. The clause is one Boolean expression over the
parameter and earlier parameters of the same declaration:

```zeron
fn at(values: Array<Int>,
      index: Int where 0 <= index and index < values.length): Int = values[index];
```

A call site must establish the substituted predicate before calling the function. The compiler
proves it from constants, comparison facts, intervals, range-loop facts, and other stable
observations. A provably false call is an error. A call the compiler cannot prove is also an error
unless a guard establishes the predicate on the path that reaches the call:

```zeron
fn requirePositive(value: Int where value > 0): Int = value;

fn caller(amount: Int): Int {
    if (0 < amount) {
        return requirePositive(amount); // accepted: the true path knows amount > 0
    }
    return 0;
}
```

Inside the callee the predicate is an entry fact for the whole call. It stays valid across
unrelated local writes, array-element mutation, and nested calls because a predicate may observe
only immutable scalar parameters, earlier parameters, fixed `.length` observations, and
literal-initialized constants. It cannot mention array elements, mutable fields, custom getters,
call results, or `this`; snapshot a mutable observation into an immutable local before the call
when needed. The observation is checked when the predicate is declared, and the entry fact is
assumed on entry.

Range loops discharge index predicates directly. The loop variable's bounds are available in the
body, so the call below needs no extra guard:

```zeron
fn main(): Unit {
    let values = [10, 20, 30];
    for (let i in 0..<values.length) {
        println(at(values, i).toString());
    }
}
```

Predicate functions can appear in `where` clauses. A direct acyclic call is expanded to a closed
formula when the refined declaration is checked, while ordinary functions are not allowed in a
predicate. A predicate fact can also discharge guarded newtype construction, and `tryNew` gives a
fallible `Option` result when the input might be invalid:

```zeron
public newtype Positive = Int where value > 0;

fn requirePositive(value: Int where value > 0): Int = value;

fn store(amount: Int): Unit {
    let checked = Positive.tryNew(amount);
    if (0 < amount) {
        let positive = requirePositive(amount);
    }
}
```

Every externally callable refined function keeps a mandatory runtime entry check before its body
runs, in parameter declaration order. A failed check raises the shared
`zeron.runtime.ValidationException` and names the function and parameter without exposing the raw
argument value. Source callers still prove or guard the call; the runtime check is a backstop for
separately compiled callers and stale library metadata. If a compiled library does not export a
predicate, the call is allowed through that backstop with a `ZR3065` warning that static precision
was lost. A refined function cannot be used as a function value in version 1; write an explicit
guarded wrapper for callbacks instead.

Version 1 defers block predicates, explicit checked-call syntax, deep frozen or immutable
content views, default-argument integration, identity representation accessors, and refinements on
newtype-typed parameters. Return refinements and postconditions are described next.

## Return refinements and postconditions

A function, instance method, or static function with an explicit return type and a body can refine
its result with a `where` predicate between the return type and an optional `performs` clause. The
contextual binder `it` denotes the returned value, and ordinary parameters remain in scope:

```zeron
fn clamp(value: Int, low: Int, high: Int where low <= high): Int
    where low <= it and it <= high
{
    if (value < low) return low;
    if (value > high) return high;
    return value;
}
```

A return refinement is a guarantee on normal return, not a caller obligation. The compiler proves
it at every normal return path and expression-body result using the same facts as parameter
preconditions: constants, comparison guards, intervals, difference bounds, range-loop facts, and
entries established by parameter refinements. Recursive and mutually recursive calls may use
declared postconditions under partial correctness. Unreachable or abortive paths, including an
unhandled effect raise, carry no result obligation. No runtime exit check or `ValidationException`
path is emitted; the compiled body is checked when it is built.

A return predicate may observe `it` when the result is an immutable scalar (`Int`, `Long`,
`Boolean`, or `String`) or use `it.length` for an array or string result. It may also observe
immutable scalar parameters, `param.length` for array or string parameters, literal constants, and
predicate functions, which are expanded to closed formulas. It may not observe elements, fields,
getters, call results, `this`, type or null tests, `Float`, or a newtype-typed result through its
carrier; snapshot a mutable observation into an immutable local before returning. `it` may shadow
a parameter named `it`, and a parameter-only predicate that never mentions `it` is allowed. If the
predicate is provably false at a return, the compiler reports `ZR2063`; an unproven return reports
`ZR2062` with the required predicate and available facts.

When a direct call to a declared function or method has visible return metadata, the compiler can
transfer its postcondition as a call-result fact. The result must be materialized into a fresh
immutable local, and every argument term referenced by the predicate must be a stable path
(immutable local or parameter, constant, or fixed `.length` observation):

```zeron
fn nonNegative(value: Int): Int where it >= 0 =
    if (value < 0) then 0 else value;

fn relay(value: Int): Int where it >= 0 {
    let result = nonNegative(value); // result >= 0 is available
    return result;
}
```

An unstable argument such as a mutable local suppresses the transferred fact, and using a refined
declaration as a function value loses the static fact without being rejected. Generic type
parameters, contract bounds, and `performs` inference are unchanged. Generic scalar and structural
results follow the same observation rules; for example, a generic `Array<T>` result can refine
`it.length` but not its elements. Public declarations export their normalized return predicate in
the API index (schema 37); older metadata without the record yields no fact and no error, and
removing or weakening an exported predicate is a behavioral API change. Return refinements are
not accepted on lambdas, function types, named constructors, external functions, extension
methods, contract methods, predicate functions, pattern declarations, property accessors, or
declarations without an explicit return type.

## Borrowed parameters

A parameter can be marked `borrow` when the function only needs to observe its argument during the
call. Lending does not consume the caller's binding, so the caller can use it again or consume it
later:

```zeron
class Box {
    value: Int;
    public constructor new;
    public borrow fn read(): Int = this.value;
    public once fn take(): Int = this.value;
}

fn observe(box: borrow Box): Int = box.read();

let box = Box.new(4);
let first = observe(box);
let second = box.take();
```

A temporary may be borrowed as well, and borrowing an already consumed binding is rejected. Inside
the callee a borrowed value may be read, passed to another `borrow` parameter, compared, or used
through ordinary and `borrow` members; a `borrow &T` parameter may mutate through its reference.
It cannot be stored, returned, raised as an effect payload, consumed, or passed to an ordinary or
`once` parameter.

`borrow` is a parameter mode, not a value qualifier: it is written before the parameter type, also
for function types such as `(borrow Box) -> Boolean`. Write `borrow once T` when the borrowed view is
an at-most-once element. Parameter modes are part of the caller-visible contract, so contract
members, overrides, and lambdas agree on them. Function types accept `(borrow T) -> U` where
`(T) -> U` is expected, because a borrowing body is also reusable; the reverse is rejected.

## Default arguments

Some inputs have a useful usual value. Give a parameter a default so callers can leave it out
when that value is suitable:

```zeron
fn greet(name: String, greeting: String = "Hello"): String = greeting + ", " + name;

let first = greet("Ada");
let second = greet("Ada", "Welcome");
```

`greet("Ada")` uses `"Hello"` for `greeting`, while the second call supplies `"Welcome"`.
Parameters with defaults must come after parameters without defaults. Calls fill parameters from
left to right, so they can leave off a final group of arguments, but cannot skip an earlier one.
The default is evaluated each time the function is called; it can also use values from parameters
that came before it.

## Variadic functions

A function can accept a varying number of arguments with a variadic parameter. Mark its element
type with `...` after the type:

```zeron
fn count(values: Int...): Int = values.length;

let none = count();
let three = count(4, 7, 9);
```

The function can be called with zero or more integer arguments. Inside the function, `values` is an
array containing those arguments, so the function can use array operations such as `length`.
A variadic parameter must be the last parameter, and a function can have only one. It can follow
ordinary parameters, including ones with defaults.

When the values are already in an array or another collection, spread them into the variadic tail
with `...` instead of listing them one by one:

```zeron
let numbers = [4, 7, 9];
let all = count(...numbers);
let mixed = count(1, ...[2, 3]);
```

The spread must be the final argument, and a call may contain only one. An array passes through as
the packed array the function already receives, without a copy; any other `Iterable` is expanded
through the normal iteration protocol and packed first. The operand is evaluated once, and a
nullable operand is rejected, so check it for null before spreading. A parameter that is not
variadic cannot receive a spread.

This chapter uses top-level functions. A function can also be declared as part of a class, where it
works with an instance; those are called methods and are covered in
[classes and constructors](09-classes-and-constructors.md). Functions can later be passed as
values too; see [lambdas and function values](14-lambdas-and-function-values.md).

<- [Previous: Expressions and control flow](05-expressions-and-control-flow.md) | [Guide index](README.md) | [Next: Arrays and strings](07-arrays-and-strings.md) ->

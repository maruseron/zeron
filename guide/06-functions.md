# Functions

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

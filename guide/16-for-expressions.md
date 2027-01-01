# For-expressions
<- [Previous: Collections and iteration](15-collections-and-iteration.md) | [Guide index](README.md) | [Next: Generators and the iteration protocol](46-generators-and-iteration.md) ->

A for-expression visits values from one or more sources and produces a result. Its clauses are
written in evaluation order: `for` introduces a generator, `let` names an intermediate value, and
`if` filters out paths that do not match. End with `yield` for a lazy stream:

```zeron
let values = for number in [1, 2, 3, 4, 5]
    if number > 2
    yield number * 2;
```

The expression produces a lazy `Stream<Int>`. Constructing it evaluates the outer source expression,
but traversal and per-item clause expressions are deferred until values are requested.

## Generators and local bindings

Each `for name in source` clause introduces a nested generator. Later generators are evaluated for
each path that reaches them, and traversed completely before the earlier generator advances:

```zeron
import zeron.collections.ArrayList;

let expanded = for number in [1, 2]
    for result in ArrayList<Int>.of(number, number * 10)
    yield result;
```

The resulting stream yields `1`, `10`, `2`, and `20` in that order.

Use `let` to compute an intermediate value once for each path reaching that clause. Later clauses
and the result expression can use the binding:

```zeron
let labels = for number in [1, 2, 3]
    let doubled = number * 2
    if doubled > 2
    yield "value: " + doubled.toString();
```

A guard applies at its position. A false `if` skips the rest of the current path, including any later
generators or result expression.

## Lazy streams and stream operations

`yield expression` is the final clause of a lazy for-expression. It selects the value produced for
 each path and returns a one-shot `Stream<T>`; it does not consume that stream. Import the stream
 extension module for the stream-specific operators:

```zeron
import zeron.collections.Stream.*;

let middle = (for number in [1, 2, 3, 4, 5, 6]
    yield number)
    .drop(2)
    .take(3);
```

Here `middle` is a stream of `3`, `4`, and `5`. Operations such as `map`, `filter`, `flatMap`,
`dropWhile`, and `takeWhile` are library methods, not for-expression clauses. They can be composed
with a yielded stream like any other stream.

The pipeline requests iterators from its sources as needed during its one terminal consumption.
To run it again, rebuild it from the sources.

## Collecting into a sink

Use `collect expression into sink` as the final clause when the values should be added to a mutable
sink immediately:

```zeron
import zeron.collections.ArrayList;

let evens = for number in [1, 2, 3, 4, 5, 6]
    if number % 2 == 0
    collect number * 10 into ArrayList<Int>.empty();
```

The expression returns the same sink after adding each projected value, so `evens` is a
`ArrayList<Int>`. The sink is evaluated once before traversal. If a source, clause, projection, or sink
addition fails, evaluation stops; earlier effects and sink mutations are not rolled back.

`yield` and `collect` are alternatives, and exactly one result clause is required at the end. Use
`yield` when you want to keep composing a lazy stream; use `collect` when you need the values stored
in a sink.

For a plain loop with no transformed result, use the `for` statement from
[expressions and control flow](05-expressions-and-control-flow.md).

## Choosing between `for` and `do`

`for` owns ordered iteration and collection. Use it for one or more `Iterable` sources, guards, a
lazy `Stream` result, or an eager `collect ... into` sink. `do` owns monadic sequencing: use it for
`Option` and `Result` chains that short-circuit, and for code generic over a type parameter bounded
by `Monad<F>`.

The forms overlap only when a `do` block targets the concrete `Stream<_>` constructor and has a
direct, single-generator comprehension shape. In that case the block is a collection
comprehension, and the compiler reports warning `ZR3020`, advising a for-expression with `yield`:

```zeron
import zeron.collections.Stream;

fn doubled(): Stream<Int> = do<Stream<_>> {
    let value <- Stream.of(1, 2, 3);
    yield value * 2;
};
```

Prefer the collection form:

```zeron
import zeron.collections.Stream;

fn doubled(): Stream<Int> = for value in Stream.of(1, 2, 3)
    yield value * 2;
```

The warning is advisory for a direct single-generator block like the example. `Stream` does not
implement `Monad`, so nested binds need a `Monad<Stream<_>>` witness that does not exist. Use a
for-expression for nested generators, or chain streams with the stream `flatMap` extension. A block
whose constructor is a type parameter is never warned, even when it is later instantiated at
`Stream`. A final monadic expression instead of `yield` also has no direct for-expression
equivalent and is not warned. See [Option and Result](19-option-and-result.md) and
[functional abstractions](37-functional-abstractions.md) for the sequencing side.

<- [Previous: Collections and iteration](15-collections-and-iteration.md) | [Guide index](README.md) | [Next: Generators and the iteration protocol](46-generators-and-iteration.md) ->

# Collections and iteration
<- [Previous: Lambdas and function values](14-lambdas-and-function-values.md) | [Guide index](README.md) | [Next: For-expressions](16-for-expressions.md) ->

Arrays are useful when a program needs to keep several values of the same type. You can visit
each item in an array with a `for` loop:

```zeron
let scores = [8, 10, 9];
let mut total = 0;

for (let score in scores) {
    total += score;
}
```

The loop runs once for each array element, with `score` holding the current item. You do not have
to manage an index or write the stopping condition yourself.

Arrays can also be passed anywhere an `Iterable<T>` is expected:

```zeron
import zeron.collections.Iterable;

fn sum(values: Iterable<Int>): Int {
    let mut total = 0;
    for (let value in values) {
        total += value;
    }
    return total;
}

let result = sum([8, 10, 9]);
```

The compiler creates a lightweight adapter for each conversion. It keeps the original array rather
than copying its elements, so later writes through a mutable alias remain visible. A `for` loop
directly over an array still uses intrinsic array iteration and does not create an adapter.

## Letting other types work with `for`

Arrays are not the only values that can be visited one item at a time. A list, a range of numbers,
or another type can also work in a `for` loop if it follows Zeron's **iteration protocol**: a
small set of operations that describes how to get items one by one.

The standard protocol is defined by two contracts in the `zeron.collections` package:

```zeron
public type Step<T admits nullable + mutable + scoped> =
      Yield(value: T)
    | Done;

public contract Iterable<T admits mutable + scoped> {
    iterator(): &Iterator<T>;
    scoped fn iterator(): scoped &Iterator<T>;
}

public contract Iterator<T admits nullable + mutable + scoped> {
    scoped mut next(): Step<T>;
    default scoped mut close(): Unit = ();
}
```

An `Iterable<T>` can make an iterator. The iterator's `next()` method returns a `Step<T>`:
`Step.Yield(item)` when there is another item, or `Step<T>.Done()` when it has reached the end.
This iterator-specific result keeps exhaustion separate from `Option<T>`, which represents the
presence or absence of a value and is explained in [Option and Result](19-option-and-result.md).

`Option`, `Step`, `Iterator`, and `Generator` admit `scoped` elements. Their scoped members are
callable through a sealed cursor or carrier, and pattern matching binds the payload at that origin.
A read-only container can opt in with `admits scoped` / `admits once`; see
[generics](13-generics.md) for the supported shape and the `Box<scoped T>` source form. A mutable
collection keeps its base contracts and implements their ordinary variants; it exposes a read-only
view through its `view()` factory, for example `ArrayListView<T>` or `HashMapView<K, V>`. Views
implement the same base contracts (`Iterable`, `List`, `Set`, `Map`, `Sized`, `RandomAccess`, and
`Sequenced`) through their scoped variants. A `for` loop over a view uses a receiver-tied cursor
and binds each payload at the view's origin. Views are live: reads see later writes through the
mutable collection.
The loop takes care of asking for items until there are no more.

### Ordinary and scoped variants

Some contract operations need two forms: one for an ordinary receiver and one for a scoped
receiver. The contract declares both forms with the same name. The ordinary form has no receiver
qualifier. The scoped form adds `scoped` to the method and marks a receiver-tied result with
`scoped`:

```zeron
public contract Iterable<T admits mutable + scoped> {
    iterator(): &Iterator<T>;
    scoped fn iterator(): scoped &Iterator<T>;
}
```

The `admits mutable + scoped` marker on `T` says which argument types the contract accepts. It
does not say which variants a class implements. A class declares only the variants it supports:

```zeron
// Simplified from the standard library; other members are omitted.
public class ArrayList<T admits mutable> is List<T> {
    public iterator(): &Iterator<T> =
        ArrayListIterator<T>.from(this, this.modifications);
}

// Simplified from the standard library; other members are omitted.
public class ArrayListView<T admits mutable + scoped> is List<T> {
    public scoped fn iterator(): scoped &Iterator<T> = this.source.iterator();
}
```

Three rules apply:

- An omitted variant is unsupported. `ArrayList` has no `scoped fn iterator`, so it supports
  ordinary iteration only. `ArrayListView` has no ordinary `iterator`, so it supports scoped
  iteration only.
- A default method belongs to the variant it calls. Ordinary `forEach`, `fold`, `any`, `all`, and
  `count` use the ordinary `iterator`. Their scoped versions use the scoped `iterator`. A class
  receives a default only when the variant it depends on is supported.
- Only operations whose element origin matters need both variants. `iterator` and callback-taking
  defaults do. Scalar observations such as `size` remain ordinary and work on both receivers.

An `Iterable` implementer must supply at least one `iterator` variant. A mutable collection can
supply only the ordinary variant. A scoped view can supply only the scoped variant. It does not
need both.

An iterator is mutable because it remembers its position and moves forward each time `next()` is
called. If you define a type that conforms to `Iterable<T>` and returns an appropriate iterator,
your type can be used in `for` loops too.

`close` releases a cursor's resources. Its default does nothing, so ordinary iterators need no
implementation. `for` calls it on the cursor it owns after exhaustion, `break`, `return`, and an
exceptional exit, and the `Stream` adapters forward it to their upstream iterator. A resource-backed
iterator should make `close` idempotent.

## Pull generators

A generator implements the same protocol from the other direction: you write a body that emits
values with `perform Yield<T>(value)` instead of an iterator class with a stored position.
`generator<T>` returns a replayable `GeneratorSource<T>` whose cursors are `Generator<T>` values.

```zeron
import zeron.collections.generator;
import zeron.lang.Yield;

let numbers = generator<Int> {
    perform Yield<Int>(0);
    perform Yield<Int>(1);
    perform Yield<Int>(2);
};

for (let number in numbers) println(number);
```

The body starts on the first pull and stays suspended between yields. Each `iterator()` call starts
a fresh body, so the source can be traversed repeatedly; the cursor it returns is one-shot and is
not itself an `Iterable`. [Generators and the iteration protocol](46-generators-and-iteration.md)
covers the generator side of the protocol, effects in the body, and cleanup.

## Ranges of integers

Zeron's integer range syntax is a convenient way to visit a series of integers:

```zeron
let mut total = 0;
for (let number in 1..5) {
    total += number;
}
```

The `..` range includes both endpoints, so this loop visits `1`, `2`, `3`, `4`, and `5`. A range
can count down as well:

```zeron
for (let number in 3..1) {
    // visits 3, then 2, then 1
}
```

Both endpoints are ordinary `Int` expressions, evaluated once when the range is created, so a
range can be sized from the data it walks. Use the half-open form `..<` for index loops:

```zeron
let values: Array<Int> = [4, 7, 9];
for (let index in 0..<values.length) {
    println(values[index].toString());
}
```

`0..<values.length` visits each valid index and does nothing when the array is empty. The inclusive
`..` form includes both endpoints and chooses its direction from the values: `3..1` counts down,
and `0..-1` yields `0` then `-1`. For that reason, `0..values.length - 1` is not equivalent for an
empty array; prefer `..<` for index loops.

`..` and `..<` bind more loosely than arithmetic and group to the right, so
`0..<values.length - 1` is `0..<(values.length - 1)`. Parenthesize a range before applying an
operator to it.

Ranges are iterable, so they use the same `for` loop behavior without needing to create an array
of all the numbers first. The `IntRange` type is provided in `zeron.ranges`. Its `start`, `end`,
`step`, and `exclusive` properties are read-only; `halfOpen` sets `exclusive` to `true`. The
compiler recognizes loops over exactly `zeron.ranges.IntRange` and can use proven bounds for
verification, including `0 <= index < values.length` in a half-open index loop. A user-defined type
with the same properties does not receive those range facts.

## Lists and streams

The `zeron.collections` package also provides `ArrayList<T>`, `HashSet<T>`, `HashMap<K, V>`, and
`Stream<T>`. The collections can be visited with a `for` loop; a `Stream<T>` is a one-shot pipeline
consumed by terminal operations instead. They are useful for different jobs.

`List<T>`, `Set<T>`, and `Map<K, V>` are contracts, so a function can accept any implementation.
The standard library ships one implementation of each: `ArrayList<T>` keeps its elements in order
and can be indexed, `HashSet<T>` holds distinct values, and `HashMap<K, V>` associates keys with
values. Build a collection through its class:

```zeron
import zeron.collections.ArrayList;

let mut names: &ArrayList<String> = ArrayList<String>.empty();
names.add("Ada");
names.add("Grace");
let firstName = names.at(0);
```

The list keeps its items so you can add, remove, or look them up later. Use it when you need to
build up a collection or keep one around for repeated access.

When the surrounding context fixes a collection type, a bracket literal constructs it through a
public variadic `of` constructor. The contract companion factories `List.of` and `Set.of` select
the standard `ArrayList` and `HashSet` representations:

```zeron
import zeron.collections.ArrayList;
import zeron.collections.List;
import zeron.collections.Set;

let ordered: List<Int> = [1, 2, 3];
let unique: Set<String> = ["a", "b"];
let buffer: ArrayList<Int> = [];
```

Any nominal class with a public variadic `of` constructor is a sequence-literal target, including
`ArrayList`, `HashSet`, `LinkedList`, `ArrayDeque`, `ConsList`, and `Stream`. Fixed-arity `of`
constructors and ordinary `of` methods do not opt a type in. The literal resolves under the
expected type only: it never infers a collection from its elements and never drives overload
selection. Elements use ordinary argument checking, so the `Hashable` witness bound on `HashSet`
is enforced. Map and map-like targets remain unsupported and report `ZR2061`. An expected
`Array<T>` keeps the existing intrinsic array literal, including its exact-element rule.

A read-only parameter names the contract, so every implementation can be passed:

```zeron
import zeron.collections.List;

fn total(values: List<Int>): Int {
    let mut sum = 0;
    for (let value in values) sum = sum + value;
    return sum;
}
```

Every `Iterable` also offers the terminal operations `forEach`, `fold`, `any`, `all`, `count`, and
`isEmpty`. The callback-taking ones are effect-row-polymorphic: their callback runs during the
call, so its effects become part of the caller's row, and `any`/`all` stop at the first decisive
element.

Mutation is expressed by capability contracts rather than by one mutable collection contract. A
function that adds elements takes `Sink<T>`, one that edits by position takes
`PositionalEditor<T>`, one that writes by key takes `KeyedSink<K, V>`, and one that drops a value
takes `Removable<T>`. `Sized`, `RandomAccess`, `Reversible`, `Sortable`, and `Clearable` describe
the remaining optional capabilities.

### Indexed access

`ArrayList<T>` and the bundled map classes implement the indexing capabilities, so `[]` and `[]=`
work on a concrete receiver:

```zeron
let mut names = ArrayList.of("Ada", "Grace");
let second = names[1];
names[1] = "Hopper";

let mut ages = HashMap.of(Pair.new("Ada", 36));
ages["Alan"] = 41;
let age = ages["Ada"];
```

`[]` is the checked form of `at`/`get`: a missing index or key raises the standard
`IndexOutOfBoundsException` instead of returning `Option`. Use `at` or `get` when the absence is
expected. `[]=` mutates the collection, so it needs a mutable receiver, and it evaluates the
receiver, key, and value once. `ArrayList` bounds-checks against its element count, not its spare
capacity. The contracts `List<T>`, `Map<K, V>`, and `RandomAccess<T>` do not require indexing, so a
function that indexes through `[]` takes a concrete collection type or its own bound.

The standard library also ships baseline alternative implementations, which show that the contracts
do not prescribe storage:

| Type | Representation | Notable capabilities |
| --- | --- | --- |
| `LinkedList<T>` | mutable doubly linked list | `List`, `Sequenced`, `Deque`, `Sink`, `Clearable` |
| `ArrayDeque<T>` | mutable circular array | `List`, `Sequenced`, `Deque`, `RandomAccess`, `Sink`, `Clearable` |
| `ConsList<T>` | persistent singly linked list | `List`, `Sequenced`; `prepend` returns a new list |
| `IdentityHashMap<K, V>` | hash table keyed by reference identity | `Map`, `KeyedSink`, `Sized`, `Clearable` |
| `PriorityQueue<T>` | mutable binary min-heap | `Sized`; `peek`, `add`, `poll`, `remove`, `clear` |
| `SortedSet<T>` | ordered keys of an array-backed map | `Set`, `Sized`, `Sequenced`, `Sink`, `Removable`, `Clearable` |
| `SortedMap<K, V>` | paired ordered key and value arrays | `Map`, `Sized`, `Sequenced`, `Clearable` |

`Deque<T>` is a capability contract requiring `List<T> + Sequenced<T>`, with `addFirst`, `addLast`,
`removeFirst`, and `removeLast`. `LinkedList` and `ArrayDeque` implement it; `ConsList` does not,
because a persistent list cannot mutate its ends. A function that only needs those operations can
take `&Deque<Int>`.

Sorting is split the same way. `Sortable<C<_>>` supplies a sorted copy through `sorted` and
`sortedBy(compare)`, while `InPlaceSortable<C<_>>` supplies `sort` and `sortBy(compare)` for
collections that can reorder themselves. The standard library provides `Sortable` for `ArrayList`,
`LinkedList`, and the persistent `ConsList`, and both capabilities for the mutable `ArrayList` and
`LinkedList`. `sorted` and `sort` require the element type to implement `Comparable`, while
`sortedBy` and `sortBy` accept any comparator. The standard implementations use an unstable sort,
so equal elements may change relative order.

```zeron
import zeron.collections.ArrayList;

let ordered = names.sorted();
let mut values = ArrayList.of(3, 1, 2);
values.sortBy((a, b) -> b.compareTo(a)); // 3, 2, 1
```

`HashMap` and `HashSet` bind `Hashable` witnesses for their keys and elements, and `SortedMap`
and `SortedSet` bind `Comparable` witnesses. The ordinary spellings such as `HashMap<String, Int>`
and `SortedSet<Int>` omit the witness and use canonical evidence: a `default` witness, nominal
conformance, derived implementation, or intrinsic provider. To select a named witness, index the
type parameter with `with`:

```zeron
import zeron.collections.HashMap;

let mut folded = HashMap<String with myHash, Int>.empty();
```

The collection declares the binder contract, so `myHash` names a visible `Hashable<String>`
witness rather than repeating the contract in the type argument. The indexed and defaulted types
have the same erased representation but different source-level witness identities.

Operations that combine two collections keep one witness. `HashMap` and `SortedMap` `putAll`,
`merge`, and `keySet`, plus `HashSet.fromMap`, set `addAll`/`union`/`merge`, and witness-preserving
views and iterators require both operands and the result to share the binder. Mixing two
different witnesses is a type error. `Map<K, V>` and `Set<T>` stay unindexed existential views:
an indexed collection upcasts to them and keeps its runtime witness behavior, but the static
witness relationship is forgotten, and no reverse coercion recovers it.

Builders and collecting helpers use the canonical default; a generic builder that applies an
indexed collection through `CollectionBuilder<C<_>>` also needs canonical evidence. Use
`IdentityHashMap` for reference identity, or give the key type a canonical `default` witness
instead. The public `HashMap.fromOperations` constructor remains removed, and `HashTable` stays
package-internal.

`IdentityHashMap` compares keys with `===`, so its keys need neither `Eq` nor
`Hashable`, and two structurally equal objects are distinct keys.

```zeron
import zeron.collections.ArrayDeque;

let mut deque = ArrayDeque<Int>.empty();
deque.addFirst(1);
deque.addLast(3);
let first = deque.removeFirst();
```

## Ordered collections

Three implementations keep their elements ordered by an ordering witness (`Comparable` by
default) instead of by insertion or hash. `SortedSet<T>` and `SortedMap<K, V>` maintain ascending
order and support `O(log n)` lookup;
`PriorityQueue<T>` is a min-heap where `peek` is constant time and `add`/`poll` are `O(log n)`.

```zeron
import zeron.collections.PriorityQueue;
import zeron.collections.SortedMap;
import zeron.collections.SortedSet;

let queue = PriorityQueue<Int>.empty();
queue.add(3);
queue.add(1);
queue.add(2);
let smallest = queue.poll().getOr(-1); // 1

let ports = SortedMap<String, Int>.empty();
ports.put("http", 80);
ports.put("https", 443);
let firstKey = ports.firstKey().getOr(""); // http

let ids = SortedSet<Int>.empty();
ids.add(3);
ids.add(1);
ids.add(3); // ignored: already present
let first = ids.first().getOr(-1); // 1
```

`SortedSet` and `SortedMap` use the selected `Comparable` witness's `compareTo`, not `Eq`, so two
values that compare equal are the same element or key. `PriorityQueue` is not sorted during iteration: it yields the
backing heap array order, and only `poll` returns ascending values. Use it when the program needs
repeated access to the smallest (or, with a reversed comparator, largest) element rather than a
full ordering.

`SortedMap` iterates its keys in ascending order. Views and iterators are live, not snapshots. A
structural change to a viewed mutable collection invalidates active cursors: the next `next()` call
raises a fixed panic, and the base collection iterators follow the same rule. Replacing a value at
an existing slot or key is not a structural change. `SortedSet` iterates ascending elements.

A `Stream<T>` is useful when you want to describe steps for producing or transforming values. It
is a one-shot lazy pipeline declared as a public `once class`: it is not an `Iterable`, so `for`
loops do not accept it. A stream value is affine, so a binding has at most one consuming use.
Import the stream extension module for the stream-specific operators and terminal operations:

```zeron
import zeron.collections.Stream;
import zeron.collections.Stream.*;

let results = Stream<Int>.fromArray([1, 2, 3])
    .map(value -> value * 2)
    .filter(value -> value > 2)
    .toList();
```

The stream describes the work to do; `map` and `filter` do not immediately build a new list.
Values are requested when a terminal operation consumes the stream, such as `toList()`, `count()`,
or `fold()`. Every terminal operation closes the cursor on every exit path. `map`, `filter`,
`compact`, and `mapFilter` come from the affine `Functor` and `Filterable` witnesses; `flatMap`
(returning a `once Stream`), `flatMapIterable`, `take`, `drop`, `takeWhile`, `dropWhile`, `sortedBy`,
and the terminal operations are extensions. `Stream` does not yet implement `Applicative` or
`Monad`; generic `Applicative`/`Monad` code cannot construct an affine `Stream` because `pure` is
receiverless. [ZEP-0267](../documents/zeps/ZEP-0267.md) records affine `Applicative` and receiverless
constructor variants for that gap.

Stream operators consume their stream binding: a second terminal operation, a second pipeline, a
second pipeline branch, or use after `close()`, `dispose()`, or `cancel()` is rejected. A `once`
binding cannot be captured by an escaping lambda either. The runtime lifecycle remains a backstop
for aliases and fields, and retains its panic messages if an invalid use reaches it. Use a list when
you need to store the resulting values and revisit them.

`Stream.from(source)` and `source.stream()` start from a replayable `Iterable`; the pipeline is
one-shot, so build a new stream from the source for another pass. `close()` consumes the binding
and is effect-free; `dispose()` and `cancel()` consume the binding and report cursor cleanup failure
through `DisposeFailure`. `isClosed()` borrows the stream without consuming it. `sortedBy(compare)`
is a stateful intermediate operation: the first pull buffers every element, sorts the buffer, and
then yields the elements in order, so it costs `O(n)` extra space.

```zeron
let byLength = Stream<String>.fromArray(["ccc", "a", "bb"])
    .sortedBy((a, b) -> a.length().compareTo(b.length()))
    .toList();
```
A stream uses a `borrow` predicate for `filter`, so the predicate observes each pulled element
without consuming it.

`collect` reduces a stream through the operations that build a collector: an initial accumulator, a
step that combines the accumulator with an element, and a conversion of the final accumulator.

```zeron
let total = numbers.collect(0, (sum, value) -> sum + value, (sum) -> sum * 2);
```

`collectWith` takes a collector that is already built: a value that adds items with `add` and
returns its result from `finish`. The collector owns how items accumulate, so the call site passes
no functions at all:

```zeron
let csv = names.collectWith(StringJoiner.withSeparator(", "));
```

A collector is one-shot: `finish` consumes it and returns its result, so use a fresh collector for
each accumulation. Reusing a finished collector is a programming error.

The `Collector` namespace also holds the collectors for the concrete collections and for numeric
summaries, so a stream is gathered without naming the target class at the call site:

```zeron
import zeron.collections.Collector;

let list = values.collectWith(Collector.toArrayList<Int>());
let queue = values.collectWith(Collector.toLinkedList<Int>());
let chain = values.collectWith(Collector.toConsList<Int>());
let set = values.collectWith(Collector.toHashSet<Int>());
let map = entries.collectWith(Collector.toHashMap<String, Int>());
let sum = values.collectWith(Collector.summing<Int>());
```

`toArray`-style collectors fill a mutable collection and hand back a mutable reference to it, so
the result can be read and extended in place. `toHashMap` and `toHashSet` produce canonical
defaulted collections and need canonical `Hashable` keys or elements; `summing` works for any
`Numeric<T>`, starting from its zero.

These are the canonical `Collector.of` implementation wherever the accumulation allows it, and
`Collector.of` also builds a collector from an initial accumulator and two functions when no
dedicated implementation exists:

```zeron
let bracket = Collector.of<String, Int, String>("",
    (text, value) -> text + value.toString(), (text) -> "[" + text + "]");
let text = numbers.collectWith(bracket);
```

## Complexity and ordering guarantees

Contracts describe capabilities, not performance. The guarantees below belong to the implementations
the standard library ships. The hash-based rows state expected cost rather than a documented bound,
because it depends on how `Hashable` distributes keys.

| Type | Access and update | Iteration order |
| --- | --- | --- |
| `ArrayList<T>` | index read and write `O(1)`; append amortized `O(1)`; insert or remove in the middle `O(n)` (shifts the tail) | insertion order |
| `LinkedList<T>` | add or remove at either end `O(1)`; indexed access `O(n)`, walking from the nearer end; no middle editing by index | insertion order |
| `ArrayDeque<T>` | add or remove at either end amortized `O(1)`; index read `O(1)`; no middle removal | insertion order |
| `ConsList<T>` | `prepend` `O(1)`; `size` `O(1)`; `last` `O(n)`; persistent, never mutates | head to tail |
| `HashSet<T>`, `HashMap<K, V>` | hash-based; expected constant time, with cost depending on `Hashable` distribution | not specified |
| `IdentityHashMap<K, V>` | hash-based on identity; expected constant time | not specified |
| `SortedSet<T>`, `SortedMap<K, V>` | lookup `O(log n)`; insertion and removal `O(n)` because the ordered arrays shift | ascending by `Comparable` |
| `PriorityQueue<T>` | `peek` `O(1)`; `add` and `poll` `O(log n)`; remove by value `O(n)` | backing heap order, not sorted; `poll` is ascending |
| `Stream<T>` | one terminal consumption; most stages `O(1)` per element; `sortedBy` `O(n log n)` time and `O(n)` space | source order, except stateful stages |
| `IntRange` | `O(1)` per element | ascending, descending, or half-open; endpoint inclusion follows the constructor |

Ordering rules to keep in mind:

- A contract such as `List<T>` or `Set<T>` promises no iteration order. Only the implementation
you hold does.
- `ArrayList`, `LinkedList`, `ArrayDeque`, and `ConsList` preserve insertion order. `HashSet`,
  `HashMap`, and `IdentityHashMap` iterate in an unspecified order that can differ between runs.
- `SortedSet`, `SortedMap`, and `PriorityQueue` order by `Comparable`. `SortedSet` and `SortedMap`
  treat values that compare equal as the same element or key.
- `sorted` and `sort` are unstable: equal elements may change relative order. Use `sortedBy` with a
  comparator that breaks ties when the order of equal elements matters.
- `Stream` preserves the encounter order of its source during its single consumption. `sortedBy`
  buffers and reorders, so it is the one stage that costs `O(n)` space.
- Do not make structural changes to a mutable collection while iterating it or a view of it. The
  bundled list, deque, linked-list, hash, and sorted collection iterators fail fast on the next
  `next()` call with the fixed panic `A collection was modified during iteration.` Replacing a value
  at an existing slot or key is not a structural change.

## Mutable containers of scoped values

A container can accept writes when its element parameter admits scoped values and it declares one
element write, `mut put(value: T): Unit`:

```zeron
class ScopedBuffer<T admits scoped> {
    head: T;
    tail: Array<T>;

    private constructor new;
    public constructor of(first: T, rest: T...) = ScopedBuffer.new(first, rest);

    public mut put(value: T): Unit { }
    public borrow fn get(index: Int): T = this.head;
    public borrow fn size(): Int = this.tail.length + 1;
}
```

The shape is strict. Apart from the write, a member may read the element only through a
`borrow` member. A mutable container also admits `mut fn clear(): Unit`, which empties it in place,
and one removal `mut fn remove(): T?`, which returns the empty form. Both keep the receiver's
origin and need the sealed `&` view. The shape still rejects a second write, a mutable property, and
a member that takes and returns the element.

A write needs a sealed `&` view, and the value must come from the same scope as the container:

```zeron
fn write(file: scoped File): Unit {
    let buffer: &ScopedBuffer<scoped File> = ScopedBuffer.of(file);
    buffer.put(file);          // accepted: the same origin
}
```

An unscoped value, or a value from another scope, is rejected. A mutable container of affine
elements (`admits once`) stays rejected, because an affine element cannot be read and written in
place.

## Joining containers from different scopes

An `if` or `match` can join containers from different scopes. The result keeps one scope that no
branch can widen, and it stays a local value:

```zeron
fn pick(flag: Boolean, first: scoped File, second: scoped File): Unit {
    let chosen = if (flag) then FrozenList.of(first) else FrozenList.of(second);
    let size = chosen.size();   // allowed; the joined value cannot leave
}
```

A join that mixes a scoped container with an unscoped one takes the scoped side:

```zeron
fn promote(flag: Boolean, scopedPart: FrozenList<scoped File>,
           plain: FrozenList<File>): Boolean {
    let chosen = if (flag) then scopedPart else plain;
    return chosen.isEmpty();
}
```

Construction is not a join. `FrozenList.of(first, second)` with two different scopes stays
rejected, because construction has no merge point to justify a joined scope.

## Combining two scoped containers

A read-only container may declare the two multi-source combinators `concat` and `zip`. Each takes one
container of the same element and returns the container itself:

```zeron
// members of FrozenList<T admits scoped>
public borrow fn concat(other: FrozenList<scoped T>): FrozenList<scoped T>
public borrow fn zip(other: FrozenList<scoped T>): FrozenList<scoped T>
```

`concat` joins the two input origins with the join rule, so the result cannot leave either input's
scope. `zip` pairs elements positionally, so both inputs must come from one scope; a mismatch reports
`ZR2048`. An empty input has no origin, so the result takes the other input's origin. A combinator
body builds the result as a fresh instance of the container from the receiver and its one argument;
returning that construction is accepted, while the call site still assigns the joined or equal
origin. Only these two names are admitted; another member that takes the container stays rejected.
The affine shapes stay out of this rule, because combining affine inputs needs a transfer rule they
do not have.

## Consuming containers of affine elements

A container can admit values that may be used once, written `class AffineList<T admits once>`. The
container holds its elements in a chain, and a call that reads an element consumes the container.
Each element then moves out exactly once:

```zeron
let list: once AffineList<String> = AffineList.of("ada", "grace");
let copies = list.map((text) -> text + "!");
```

`map` returns a new container. With a plain transform, the result is a plain `AffineList<U>`. With
a `once` transform, written `(once T) -> once U`, the result stays affine. `forEach` and `fold`
consume the container and observe each element once.

`filter` keeps a derived container of the receiver's elements and preserves its qualifier and
origin. On plain and scoped read-only containers the predicate is the ordinary pure `(T) -> Boolean`.
On an affine container the predicate must borrow the at-most-once element view:

```zeron
// on AffineList<T admits once>
once fn filter(predicate: (borrow once T) -> Boolean): AffineList<T>

let kept = list.filter((text) -> text != "drop");
```

The filter result may be empty; an empty result still belongs to the receiver's scope rather than
becoming a fresh origin. On an affine receiver every element is consumed exactly once, either moved
into the result when the predicate is true or abandoned when it is false. An ordinary reusable
predicate on an affine container is rejected with a diagnostic naming `borrow`. Mutable containers
do not admit filtering.

Structural equality and structural hashing are not available on a multi-element affine container.
Both would read every element, and a read is not a consuming transformation. The compiler reports
that use with its own error code instead of asking for an equality witness.

## Collections of anonymous existential elements

A collection element type can be a stored anonymous existential. Each element then keeps its own
hidden contract evidence or `reified` descriptor:

```zeron
import zeron.collections.ArrayList;

public contract Render {
    render(): String;
}

public class Text is Render {
    public constructor new;
    public render(): String = "text";
}

public class Box<T> {
    public property value: T;
    public constructor new;
}

let mut boxes: &ArrayList<Box<: Render>> =
        ArrayList.of(Box.new(Text.new()));
boxes.add(Box.new(Text.new()));
for (let box in boxes) {
    let rendered = box.value.render();
}
```

`ArrayList` stores one holder per element; construction, `add`, `at`, iteration, nested
collections, and separately compiled collection fields pack and unpack those holders. A
marker-only element existential keeps the erased payload. On collections of stored anonymous
existential elements, callback operations such as `map` and `filter` are not part of this first
slice because their callback parameter would itself carry a stored existential.

Both are designed to be used with iteration, but they do not have the same purpose: a list is
storage, while a stream describes a way to produce values. The next chapter introduces
[for-expressions](16-for-expressions.md), which combine iteration with transformations and
collection.

<- [Previous: Lambdas and function values](14-lambdas-and-function-values.md) | [Guide index](README.md) | [Next: For-expressions](16-for-expressions.md) ->

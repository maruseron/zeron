# References and mutation
<- [Previous: Arrays and strings](07-arrays-and-strings.md) | [Guide index](README.md) | [Next: Classes and constructors](09-classes-and-constructors.md) ->

An array is an object that can be referred to by a name. Assigning that reference to another
name does not make a second array; both names can refer to the same one. This is called sharing
or aliasing:

```zeron
let values: &Array<Int> = [10, 20, 30];
let sameValues: &Array<Int> = values;
```

Now `values` and `sameValues` refer to the same array. If the array is changed through one name,
the change is visible when it is read through the other name:

```zeron
values[0] = 99;
let first = sameValues[0];
```

After the assignment, `first` is `99`. No array was copied when `sameValues` was created.

## Permission to change an array

The `&` before a type means that code using this reference is allowed to change the referenced
value. For example, `&Array<Int>` allows writing to array slots. Without `&`, `Array<Int>` can
read array elements but cannot replace them:

```zeron
let values: &Array<Int> = [10, 20, 30];
let readable: Array<Int> = values;

values[0] = 99;           // allowed
let first = readable[0];  // allowed; first is 99
```

`readable` and `values` still refer to the same array. The difference is permission: code using
`readable` may read an element, but cannot write one. A mutable reference can be used where a
read-only reference is expected. The reverse is not allowed: a read-only reference does not
carry permission to change the array, so it cannot be made mutable simply by adding `&`.

This permission is separate from whether the name itself can be reassigned:

```zeron
let mut current: Array<Int> = [1, 2, 3];
current = [4, 5, 6];       // the name can refer to another array
```

Here `let mut` allows `current` to be assigned a different array, but the type `Array<Int>` still
does not allow changing an element in either array. Conversely, `let values: &Array<Int>` would
make the name fixed while still allowing changes to the array's slots. In short, `let mut`
controls whether the name can be reassigned; `&` controls whether the referenced array can be
changed through that name.

## Shared references are not exclusive

The `&` marker grants permission to mutate; it does not mean that only one reference to the array
exists. Other names may refer to the same array, and they may observe changes made through a
mutable reference. A read-only reference therefore means that code using that particular reference
cannot write—not that the array is guaranteed never to change.

Zeron does not promise exclusive access or provide a borrow checker. Do not assume that `&Array<T>`
is the only reference to its array, or that a read-only reference prevents some other reference
from changing it. The same permission distinction applies to class instances and to methods marked
`mut`; classes and methods are introduced in
[classes and constructors](09-classes-and-constructors.md).

## Scoped values

`scoped` is a declaration attribute, not a type. It promises that a callee will not let its argument
escape, so a caller can lend a value without publishing it:

```zeron
fn checksum(file: scoped &File): Long = file.checksum();
```

A scoped value is sealed. It may be passed to another `scoped` parameter, used as the receiver of a
`scoped` method, tested for null or type, compared by reference identity, or bound to an immutable
local. Reading a field or property, indexing it, iterating it, and calling an ordinary method are
rejected. A `var` cannot be initialized from a scoped value.

```zeron
fn inspect(file: scoped &File): Long {
    let alias = file;          // alias inherits the scoped origin
    return alias.checksum();   // checksum must be a scoped method
}
```

A conditional or `match` result may carry a scoped value only when every branch keeps the same
origin; a scoped branch cannot be joined with an ordinary value or with a value from another origin.
A lambda cannot capture a scoped value, and a raised effect cannot carry one as a payload, because
both would outlive the origin.

The modifier is allowed on parameters of functions, methods, lambdas, and function types. Version 1
restricts the base to a non-generic class or contract, optionally under `&` or `?`; scoped
parameters cannot cross the host boundary.

A class can declare a `scoped fn` or `scoped mut fn`. Inside its body, `this` keeps ordinary member
access but cannot escape, be stored, captured by an escaping closure, or passed to an unscoped
parameter. A receiver-tied result is written `scoped Self`, `scoped &Self`, `scoped Self?`, or
`scoped &Self?`; a plain `Self` result means an ordinary same-type value and may not be `this`.

```zeron
class File {
    public scoped fn view(): scoped Self = this;
    public scoped fn checksum(): Long = 0L;
}
```

A receiver-tied result stays sealed and carries the receiver's origin. Contract requirements,
contract defaults, overrides, and extension methods may declare `scoped` members; an implementation
or extension must keep the marker, and may not drop it.

## Once values

`once` is the multiplicity sibling of `scoped`: a declaration attribute, not a type. A `once`
binding is affine, so it may be consumed at most once on any execution path.

```zeron
class Stream {
    public constructor new;
    public once fn forEach(action: (Int) -> Unit): Unit = ();
    public borrow fn isClosed(): Boolean = false;
}

fn drain(stream: once Stream): Unit = stream.forEach(value -> ());
```

`once` is written before a parameter or result type, and `once fn` or `borrow fn` declares a
consuming or non-consuming method. `once` and `scoped` compose in the order `scoped once`. A
constructor writes `once` before `constructor`, as in `public once constructor new;`, to make
construction return a fresh sealed value; see [classes and constructors](09-classes-and-constructors.md).

A `once` value is sealed. Only `once` and `borrow` members are callable through it; reading a field
or property, indexing it, iterating it, storing it in a field, global, or array slot, capturing it
in a lambda, and raising it as an effect payload are rejected. Passing it to an ordinary parameter is
rejected as well, because that would lose the at-most-once restriction; passing a plain value to a
`once` parameter is allowed, since the restriction only strengthens.

The rule applies to plain locals too, not only to `once`-declared bindings. A local that a consuming
call uses is consumed, and a second consuming use is rejected:

```zeron
fn drainAll(): Unit {
    let stream = Stream.new();
    stream.forEach(value -> ());
    stream.forEach(value -> ()); // rejected: already consumed
}
```

A conditional or `match` result that joins an affine branch is affine, so consuming it twice is
rejected even though the other branch was ordinary. A binding that one path consumes stays consumed
after the join, and a binding declared outside a loop cannot be consumed inside it, because the body
may run again. A binding declared and consumed inside one iteration is ordinary and accepted.

A `once` value may initialize only an immutable `let`, may leave through a `once` result, and is
consumed by that return. Inside a `once` or `borrow` method, `this` starts unconsumed, so the body may
forward the receiver once. Consuming and borrowing methods are recorded in the API index, are honored
by contracts, defaults, and extensions, and are rejected on host signatures, array types, primitives,
and function values. `Stream` declares its operators and terminals this way under its one-shot
lifetime surface; see [Collections and iteration](15-collections-and-iteration.md).

## Lending values to `borrow` parameters

A `borrow` parameter lends an argument for one call instead of moving it. The caller keeps the
binding, its consumption state is unchanged, and a temporary argument is legal:

```zeron
fn inspect(box: borrow Box): Int = box.read();

let box = Box.new(4);
let first = inspect(box);   // box is still usable
let second = box.take();   // the one permitted consumption still works
```

Borrowing an already consumed binding is rejected, because there is no value to lend. Lending a
`once` binding does not consume it. Inside the callee the borrowed value is sealed: it may be read,
passed to another `borrow` parameter, compared, and used through ordinary or `borrow` members, and a
`borrow &T` may mutate through its reference. It cannot be stored in a field, container, or global,
returned through an ordinary or `once` result, raised as an effect payload, consumed, or passed to a
`once` parameter.

A lambda that captures a borrowed value is call-scoped: it may be invoked or lent during the call,
but not stored, returned, raised, or passed to an ordinary or `once` parameter. The restriction
propagates when another lambda captures that closure. Parameter modes compare invariantly, except
that `(borrow T) -> U` is usable where `(T) -> U` is expected; the reverse is rejected. Contracts
and overrides must declare the same mode as the requirement.

<- [Previous: Arrays and strings](07-arrays-and-strings.md) | [Guide index](README.md) | [Next: Classes and constructors](09-classes-and-constructors.md) ->

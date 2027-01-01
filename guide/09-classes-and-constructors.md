# Classes and constructors
<- [Previous: References and mutation](08-references-and-mutation.md) | [Guide index](README.md) | [Next: Contracts and conformance](10-contracts-and-conformance.md) ->

A class describes a kind of object. It says what information each object remembers and what
operations can be performed on it. For example, a program that works with counters can make a
separate `Counter` object for each count, rather than keeping the counter's data as an unrelated
number elsewhere.

```zeron
public class Counter {
    count: Int;
}
```

This declaration describes the `Counter` type; it does not create a counter by itself. `public`
means code outside this class can use the class. Create an object by calling its constructor:

```zeron
let counter = Counter.new(0);
```

This creates one counter whose `count` starts at zero. A second call to `Counter.new(0)` creates
a separate object with its own count. Classes are useful when a program needs several things of
the same kind, each with its own data and behavior.

By convention, class and other type names use **PascalCase**, like `Counter` and `Greeter`.
Fields, properties, methods, and variables use **camelCase**, like `count`, `current`, and
`counter`.

## Fields and starting values

A field is information stored in each object. In the example, `count` is a field of type `Int`.
Every counter has its own `count`, initialized when the counter is created. The field is private:
code outside `Counter` cannot read or change it directly. Later in this chapter, we will add a
public way to read it and an operation that updates it.

A field can also have an initializer: an expression that supplies its starting value whenever a
new object is made:

```zeron
public class Greeter {
    greeting: String = "Hello";
    name: String;
}
```

An initializer is written after `=` on the field declaration. It gives every new object the same
starting value for that field. Fields without initializers instead get their starting values from
the constructor.

Here, `greeting` starts as `"Hello"` and does not need to be supplied when constructing a
`Greeter`. `name` has no initializer, so construction must provide it. Initializers can use simple
expressions and earlier fields, but they are not a place for arbitrary setup code.

## The main constructor

Every class has one main constructor, called the canonical constructor. It initializes all fields
that do not have initializers, in the order they are declared. When no constructor is declared,
Zeron supplies a public canonical constructor automatically. Omitting the canonical constructor
is the usual Zeron convention when the constructor should be public.
Write `public constructor new;` only when you want to state that choice explicitly.

For `Counter`, the canonical constructor takes the `count` field as its argument:

```zeron
let counter = Counter.new(0);
```

If a field has an initializer, it is left out of these arguments. There is no separate body for
the canonical constructor: Zeron creates and initializes the object from its fields and their
initial values. A class can declare `private constructor new;` to prevent other code from calling
the canonical constructor directly.

The word “canonical” just distinguishes this one main constructor from any extra named
constructors. It is the constructor that actually creates and initializes the object.

## Named constructors

All constructors in Zeron have a name, and a class can have any amount of constructors. While the
canonical constructor *must* be called `new`, all other constructors are free to use any name
of your liking, and are called named constructors. It allows you to use a descriptive name to create
objects and may choose the arguments to pass to the canonical constructor:

```zeron
public class Counter {
    count: Int;
    private constructor new;

    public constructor zero() = Counter.new(0);
    public constructor startingAt(value: Int) = Counter.new(value);
}
```

Other code can now write `Counter.zero()` or `Counter.startingAt(10)`, but cannot call
`Counter.new(...)` directly. Each named constructor delegates actual object creation to the
canonical constructor; it does not allocate a different kind of object. Use named constructors
when their names make common starting choices easier to understand or when they need to prepare
values before construction.

## Once constructors

Write `once` after visibility and before `constructor` to make construction return a fresh `once`
value. Both the explicit canonical constructor and named constructors accept the qualifier:

```zeron
public class Stream {
    count: Int;
    public once constructor new;
    public borrow fn isOpen(): Boolean = true;
    public once fn drain(): Unit = ();
    public measure(): Long = 0L;
}

fn open(): Unit {
    let stream = Stream.new(3);
    let alias = stream;
    alias.drain();
}
```

`stream` starts sealed and affine. `let alias = stream` moves the value instead of copying it, so
using `stream` again is rejected after the move. A `once` value accepts only immutable `let`
bindings and only `once` or `borrow` members; it cannot be passed to an ordinary parameter, stored
in a field, array, or global, captured by a lambda, or returned through an ordinary result. A named
`once` constructor body must return a fresh instance rooted in construction or delegation; an
ordinary constructor cannot discard a `once` result from an inner construction.

`once` is the only accepted constructor qualifier. `scoped`, `nullable`, `readonly`, and duplicate
qualifiers are rejected, and `once` constructors are not accepted on data classes, effect classes,
anonymous objects, or external/host declarations. Constructor references preserve the result mode,
so `Stream::new` cannot be assigned to an ordinary function type.

## Class-level constructor guarantees

When every constructor of a class should carry the same construction-result guarantee, place
`once`, `scoped`, or `scoped once` (in that canonical order) before `class`:

```zeron
public once class Stream {
    public constructor new;
    public constructor of(value: Int) = Stream.new();
    public once fn drain(): Unit = ();
}

public scoped class FrozenListView<T admits scoped> is ScopedView<T> {
    source: FrozenList<T>;
    private constructor new;
    public constructor from(source: FrozenList<scoped T>) = FrozenListView<T>.new(source);
    public borrow fn size(): Int = 1;
}

public scoped once class OnceView<T admits scoped> is ScopedView<T> {
    source: FrozenList<T>;
    private constructor new;
    public constructor from(source: FrozenList<scoped T>) = OnceView<T>.new(source);
    public borrow fn size(): Int = 1;
}
```

These are class-level invariants rather than overridable defaults:

- In a `once class`, every constructor—including an eligible implicit canonical constructor and
  private constructors—returns a fresh affine value. Omitting `once` on a constructor inherits it;
  writing `once` redundantly is allowed and removed by the formatter.
- In a `scoped class`, the class must declare at least one `admits scoped` type parameter, cannot
  rely on an implicit canonical constructor, and every explicit constructor must have a unique
  parameter mentioning each admitted scoped parameter in the result. Source-free and ambiguous
  constructors are rejected; there is no per-constructor `scoped` keyword.
- `scoped once class` enforces both guarantees together. Classes with mixed construction needs omit
  the class marker and keep per-constructor `once` where required.

Class-level guarantees apply only to construction results; methods, fields, properties, receivers,
and contracts are unchanged. Data classes, effect classes, and external/host classes do not accept
them.

## Checked immutable classes

An ordinary or data class can declare a checked commitment to deep immutability with the
contextual `immutable` modifier. Write it after visibility and before `once`, `scoped`, `data`, or
`class`: visibility, `immutable`, constructor guarantees, then `data`/`class`:

```zeron
public immutable class Point {
    x: Int;
    y: Int;
    public constructor new;
}

public immutable data class Coordinate(x: Int, y: Int) {}

public immutable scoped once class View<T admits scoped> {
    value: T;
    private constructor new;
}
```

`immutable class C` reuses the deep-immutability derivation from `admits immutable` exactly. The
compiler accepts the declaration when the class is unconditionally or conditionally deeply
immutable through its type parameters. A generic `immutable class Box<T>` is still immutable only
when `T` is immutable, so `Box<Int>` is deeply immutable and `Box<&Widget>` is not. A mutable
field, a `mut` member, a writable property, or a member exposing `&` fails compilation with ZR2068
at the `immutable` modifier and related labels at the offending field or member. Static members and
fresh computed mutable results do not by themselves disqualify a class, matching the existing
derivation.

A class with an open contract surface can still be marked `immutable`; the concrete class keeps the
fact, and an upcast to the open contract loses it. Duplicate `immutable` modifiers and placement
after `once` or `scoped` are rejected with ZR2069. Effect classes, external/host classes, newtypes,
contracts, products, and sums do not accept the modifier. Adding or removing `immutable` does not
change the derived deep-immutability fact or runtime representation when the class still satisfies
the derivation; it changes the build-time regression check and the API-index commitment flag.

## Static functions

A class can group a receiver-free helper with its instance API by declaring it `static`. The
function is called through the class name, has no `this`, and cannot read instance state:

```zeron
public class Box<T admits mutable> {
    public property value: T;
    public constructor new;

    public static fn of<U admits mutable>(value: U): Box<U> = Box<U>.new(value);
    public static fn twice(value: Int): Int = value * 2;
}
```

`Box.of("x")` and `Box.twice(4)` are ordinary namespace-function calls. A static function is
equivalent to declaring `of` or `twice` in `namespace Box`, and it follows the same visibility,
import, API-index, and separate-compilation rules. It can declare its own type parameters, but it
does not capture the class's type parameters. A static function cannot share its name with an
instance member or an applicable extension.

## Methods and `this`

A method is an operation declared inside a class. It can use that object's fields and can be
called with dot syntax. Add a method that reads the counter's private field:

```zeron
public class Counter {
    count: Int;
    public current(): Int = this.count;
}
```

Now `counter.current()` gives the value of the counter without exposing the field itself.
Within a method, `this` means the particular object on which the method was called. Here,
`this.count` is the `count` field belonging to that counter. Methods can calculate and return a
value, as `current` does, or perform an action.

Inside an instance body, an unqualified field or property read also uses the implicit `this`
receiver when ordinary lookup finds no local, parameter, or top-level declaration with that name:

```zeron
public class Counter {
    count: Int;
    public constructor new;
    public current(): Int = count;
}
```

This works in methods, property accessors, initializers, contract default methods, and extension
bodies. A local, parameter, or pattern binding with the same name still wins, and so does a
top-level declaration. Implicit lookup is a fallback for an otherwise unresolved field or property
read; it does not apply to method calls, type names, or namespace members. Reading an unqualified
property calls its getter normally, so a custom getter is still reevaluated on each read.

Only reads are implicit. Assigning to a field or property still requires the receiver:

```zeron
this.count = 0;       // required
count = 0;            // rejected, or the local named count
```

### `Self`

Inside a class body, `Self` is another name for the enclosing class applied to its own type
parameters. It is useful when a method should return or accept the receiver's type without
repeating a long generic name:

```zeron
public class Box<T> {
    public property value: T;
    public constructor new;

    public put(value: T): Self = this;
    public copy(source: Self): Self = source;
    public maybe(): Self? = null;
}
```

For `Box<T>`, every `Self` means `Box<T>`; for a concrete `Box<String>`, its `put` method returns
`Box<String>`. `Self` expands before type checking and API export, so it has no runtime
representation and can appear in fields, parameters, results, locals, arrays, and type arguments.
It may also be used in static member signatures, where it still names the enclosing class.

`Self` is contextual: it is a type name only inside a class or contract body. Extensions have no
single enclosing type and must name their receiver explicitly. A class, contract, or type
parameter cannot be named `Self`.

## Public and private members

`public` means other code may use the class member; `private` means it is reserved for use inside
the class. Fields are private automatically, so they do not have a visibility modifier. Methods,
properties, and constructors state their visibility explicitly. The class itself can also be
declared `public` when it should be usable from elsewhere.

These choices let a class hide details that callers should not depend on. A public class can be
created and used from outside; its private fields remain internal, while its public members form
the set of operations available to other code.

Data-class components are a readable structural surface rather than incidental implementation
state. They remain readable from any declaration that can name the data class, even when the data
class itself is not `public`; the type's visibility still decides who can name it. Ordinary class
fields and properties keep the access rules above. See
[products and data classes](17-sum-types-and-products.md#data-classes).

## Methods that can change an object

By default, a method can read the object's fields but cannot change them. Mark a method `mut`
when its job is to update the object:

```zeron
public mut increment(): Unit {
    this.count += 1;
}
```

Calling a `mut` method requires a mutable reference to the object. For example,
`Counter.new(0)` produces a reference that can call `increment()`. A read-only reference can
still call a method that does not change the object, such as `current()`, but cannot call
`increment()`.

This permission belongs to the reference, not to the variable name. `let mut counter = ...`
allows the name `counter` to be assigned a different reference; it does not by itself let the
current reference change its object. Conversely, an ordinary `let counter = Counter.new(0)`
binding cannot be reassigned, but it can still call `mut` methods because the constructed
reference is mutable. The difference between these two permissions, including how references may
be shared, is explained in [references and mutation](08-references-and-mutation.md).

## Properties

A property lets callers read or update information using member syntax, such as
`counter.current`, rather than calling a method like `counter.current()`. A property declaration
can spell out exactly what should happen on a read and on a write:

```zeron
public class Label {
    labelText: String;

    public constructor new;

    public mut property label: String {
        get = this.labelText;
        set(value) {
            this.labelText = value;
        }
    }
}
```

The `get` block runs when code reads `item.label`; the `set(value)` block runs when code assigns
to it, such as `item.label = "Welcome"`. `value` is the new value being assigned. This property
uses the private `labelText` field to store its value, so the getter and setter decide how outside
code accesses that field. Because the property can be assigned, it is declared `mut`, and
assigning to it requires a mutable reference to the object, just as calling a `mut` method does.

These are custom accessors: Zeron runs the code in the getter or setter and does not create
separate storage for the property. If the property needs to remember a value, the class declares
a field for that purpose, as `labelText` does above.

### Automatic properties

For a simple stored value, you do not need to write the getter and setter yourself. An automatic
property omits the accessor blocks, and Zeron supplies private storage and a getter. A `public`
property acquires an automatic getter, and adding `mut` to it supplies an automatic setter as well:

```zeron
public property name: String;
public mut property label: String = "new";
```

The first property can be read but not assigned to by callers. The second can be read and
assigned, and its initializer gives it the starting value `"new"`. An automatic property without
an initializer is supplied to the canonical constructor after uninitialized fields, in property
declaration order. A property with an initializer already has a starting value and is omitted
from those constructor arguments.

### Computed properties

A computed property calculates its value when it is read instead of storing a separate value.
Write a getter that uses other class data:

```zeron
public property current: Int {
    get = this.count;
}
```

Each time code reads `counter.current`, the getter evaluates `this.count` again. There is no
separate stored value for `current`, and it does not add a constructor argument. The property is
useful when a value should be derived from the object's current state rather than saved
separately.

A computed property can also define a setter, but it must declare `mut` and provide that setter
logic itself. In this case, the getter computes the value on each read, and the setter decides
how an assigned value changes the object's stored fields. Choose an automatic property for a
simple stored value, and a computed property when reads or writes need custom behavior.

Classes give related data and behavior one name and one place to maintain. They are especially
useful when a program needs multiple objects of the same kind, each with its own state and
operations. Classes do not inherit from other classes; they can instead conform to contracts,
introduced in [contracts and conformance](10-contracts-and-conformance.md). For classes whose
canonical components define structural equality, see
[products, data classes, and sum types](17-sum-types-and-products.md).

<- [Previous: References and mutation](08-references-and-mutation.md) | [Guide index](README.md) | [Next: Contracts and conformance](10-contracts-and-conformance.md) ->

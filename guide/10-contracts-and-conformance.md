# Contracts and conformance
<- [Previous: Classes and constructors](09-classes-and-constructors.md) | [Guide index](README.md) | [Next: Packages, namespaces, and imports](11-packages-namespaces-and-imports.md) ->

Imagine a program that can work with many kinds of shapes. Each shape stores different
information: a rectangle has a width and height, while a circle has a radius. But the program
may only need to ask each shape for its area. How can one piece of code use both kinds of objects
without needing a separate version for every class?

A contract describes operations that a type promises to provide. A class lists the contracts it
conforms to in its declaration. Conforming means that the class agrees to provide the operations
the contract requires.

Contracts are types, so their names follow the same **PascalCase** convention as class names:
`Measurable`, `Named`, and `TokenFactory`. Function and member names such as `area` and `name`
use **camelCase**.

## Required methods

A contract can start by requiring a method. A method declaration ending in `;` names an operation
and its result type, but does not provide its implementation. We call these methods abstract:

```zeron
contract Measurable {
    area(): Float;
}
```

A class that conforms to `Measurable` must provide a matching public method:

```zeron
class Rectangle is Measurable {
    width: Float;
    height: Float;

    public area(): Float = this.width * this.height;
}
```

Code can then accept any value that conforms to `Measurable` and call the required operation:

```zeron
fn measure(shape: Measurable): Float = shape.area();
```

`measure` can be used with a `Rectangle` or another class that conforms to `Measurable`. The
function only needs to know that the object provides `area`; it does not need to know how that
class stores its data or calculates the result. Conformance is written on the class declaration,
so a class does not conform just because it happens to have a method with the same name.
This limitation can be bridged, as we'll see in next lessons.

## Required properties

Contracts can also require properties. A read-only property requirement promises that code can
read a value; a `mut property` promises that it can also be changed through a mutable reference:

```zeron
contract Named {
    property name: String;
}

class Person is Named {
    public property name: String;
}
```

Here the automatic property on `Person` supplies the required `name`. A class can also meet a
property requirement with custom accessors. A writable requirement needs a writable property;
a read-only requirement can be met by either a read-only or writable property.

Contracts describe what an object lets other code do, not how it stores its information. They
cannot add fields to a class.

## `Self` results

A contract can use `Self` as the complete result of a method or read-only property. The type means
the final class that declares conformance:

```zeron
contract Cloneable {
    duplicate(): Self;
    property copy: Self;
}

class File is Cloneable {
    public constructor new;
    public duplicate(): Self = this;
    public property copy: Self;
}
```

For `File`, the requirement becomes `File duplicate()` and `File copy`. The generated contract
interface still returns `Cloneable`, because it cannot name the implementing class; the class
method returns `File` and the ordinary covariant-return bridge supplies the interface method. A
call through a `Cloneable` value therefore sees a `Cloneable` result, while a call through `File`
sees `File`.

`Self` may appear under `&` or `?` at the top level: `&Self`, `Self?`, and `&Self?` are accepted.
It is not allowed in parameters, nested type arguments such as `Array<Self>`, mutable property
setters, or static contract members in version 1. A contract default method may return `this` for
a `Self` result:

```zeron
contract Readable {
    default view(): Self = this;
}
```

The body still sees only the contract's members, so `Self` does not expose the concrete class's
private API.

## Scoped requirements

A contract can promise that a method does not let its receiver escape with `scoped fn` or
`scoped mut fn`:

```zeron
contract Readable {
    scoped fn checksum(): Long;
    default scoped fn view(): scoped Self = this;
}
```

An implementation may add the restriction when the requirement does not ask for it, but it may not
remove one: an unscoped class method cannot satisfy a `scoped` requirement. A scoped result must
match exactly, because a caller relies on getting a receiver-tied value back. Inside a `scoped`
default, `this` is receiver-tied: returning it as `scoped Self` is the canonical view, while
returning it as plain `Self` is rejected as an escape. In this slice `scoped` is not allowed on
contract properties or static members, or on generic contracts; see
[references and mutation](08-references-and-mutation.md) for the underlying rules.

## Default methods

Sometimes every conforming class should share the same implementation of an operation. A contract
can provide that implementation with `default`:

```zeron
contract Labelled {
    property name: String;

    default label(): String = "Name: " + this.name;
}
```

A class conforming to `Labelled` must provide `name`, but it can use the contract's `label`
implementation without writing that method itself. This isn't authoritative: a class may choose to
provide its own `label` method instead. Code using a `Labelled` value can call `label()` either way.

## Combining contracts

Contracts can include other contracts with `requires`. This lets one contract describe a larger
set of capabilities by combining smaller ones:

```zeron
contract Printable {
    text(): String;
}

contract Labelled {
    label(): String;
}

contract Described requires Printable + Labelled {
    summary(): String;
}
```

A class that conforms to `Described` must provide the required operations from all three
contracts. It also conforms to `Printable` and `Labelled`, so code that needs only one of those
smaller capabilities can use the same object.

A class can conform to several contracts directly as well. Contracts do not make one class inherit
another class; they let different classes promise the same useful operations.

## Receiver-context variants

One contract operation can have variants with different receiver qualifications. The qualifiers
are the existing `borrow`, `once`, `scoped`, and `scoped once` forms; an unqualified member is the
ordinary variant. Variants share the operation name and keep the same non-receiver parameter count,
type-parameter count, and variadic form. A contract may give each variant its own default:

```zeron
contract Counter {
    borrow fn read(): Int;
    once fn read(): Int;
    default label(): Int = 100;
    default once fn label(): Int = 200;
}
```

A call uses the variant for the receiver's exact context first. If that variant is missing, it
falls back through `borrow`, `ordinary`, `scoped`, `once`, and `scoped once`, rejecting ties.
Implementations support only the variants they declare; an omitted variant is unsupported. A
generic callable requires the slots its body calls. Non-ordinary variants use stable JVM method
names (`read$borrow`, `label$once`, `op$scoped`, `op$scoped$once`), while the ordinary variant keeps
its unsuffixed name. Ad-hoc same-name families on classes are allowed only when they satisfy
contract variants. For the ordinary and scoped collection variants, see
[Collections and iteration](15-collections-and-iteration.md).

`Stream` adopts the affine variants of `Functor` and `Filterable` and is a `once class`. It does
not currently implement `Applicative` or `Monad`, because `Applicative.pure` is receiverless and
cannot select a variant from receiver context. [ZEP-0267](../documents/zeps/ZEP-0267.md) tracks result-context
variants for receiverless operations; until then, use the stream-specific `flatMap` extension
instead of generic `Monad` code.

<- [Previous: Classes and constructors](09-classes-and-constructors.md) | [Guide index](README.md) | [Next: Packages, namespaces, and imports](11-packages-namespaces-and-imports.md) ->

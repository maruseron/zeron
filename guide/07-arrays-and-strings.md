# Strings and arrays
<- [Previous: Functions](06-functions.md) | [Guide index](README.md) | [Next: References and mutation](08-references-and-mutation.md) ->

## Text with `String`

Text values use the type `String` and are written between double quotation marks:

```zeron
let greeting: String = "Hello, Ada!";
let language = "Zeron";
```

Text can contain characters that are awkward to type or that would otherwise end the literal. Use a
backslash escape: `\n` for a newline, `\r` for a carriage return, `\t` for a tab, `\\` for a
backslash, `\"` for a double quote, `\'` for a single quote, and `\u{...}` for any Unicode scalar
value:

```zeron
let twoLines = "first\nsecond";
let quoted = "She said \"hello\".";
let windowsPath = "C:\\temp";
```

`Char` literals accept the same escapes, so `'\n'`, `'\t'`, and `'\u{1F600}'` are character
values. A string can still span lines without an escape.

A backslash immediately before a line break continues the string on the next source line without
adding a line break to the value, so a long literal can stay readable:

```zeron
let message = "This sentence continues \
on the next source line.";
```

You can combine strings with `+`:

```zeron
let message = "Hello, " + "Ada!";
```

Strings are immutable: once a string value has been created, its text does not change in place.
An operation that combines text produces a new string value, which you can give a new name.

Strings also provide a few simple operations. `length()` gives the length of the text,
`isEmpty()` tells you whether it has any text, and `contains`, `startsWith`, and `endsWith` check
for text within or at the edges of a string:

```zeron
let title = "Zeron Guide";
let titleLength = title.length();
let hasGuide = title.contains("Guide");
let startsWithZ = title.startsWith("Z");
```

These operations let you ask basic questions about text without treating it as a number or
modifying it.

`at` reads one character by UTF-16 code-unit index and returns `Option<Char>`, so an
out-of-range index is `None` rather than a failure. `charAt` remains as a compatibility bridge. `toLowerCase` and `toUpperCase` ignore the host
locale, `trim`, `trimStart`, and `trimEnd` remove surrounding whitespace, `isBlank` reports text
that is empty or only whitespace, and `replace` replaces literal text:

```zeron
let initial = title.at(0).getOr('?');
let normalized = "  Zeron Guide  ".trim().toLowerCase();
let noSpaces = "a b c".replace(" ", "");
```

`toInt` and `toFloat` parse the whole string and return `Option`, so invalid or out-of-range text
is `None`:

```zeron
let limit = "42".toInt().getOr(0);
```

## Splitting, lines, and joining

Operations that produce several strings return a `Stream<String>`, so they compose with map,
filter, and the other stream operations without building a temporary array:

```zeron
let fields = "a,b,".split(",");   // "a", "b", ""
let words = "a b c".split(" ");   // one-character separator
let rows = text.lines();
```

`split` takes literal text, not a pattern, and keeps empty fields, including a leading, repeated,
or trailing one. A single-character separator is written as that text. An empty separator splits
into individual characters. `lines` ends a line at `\n`, `\r\n`, or `\r`, and a
terminal line break does not add an empty line. Neither `split` nor `lines` consumes the stream, so
`count`, `map`, or a `for` loop decides how much work happens.

`splitWhitespace` splits on runs of Unicode whitespace and ignores leading and trailing whitespace,
so an empty or whitespace-only string has no parts:

```zeron
let words = "  alpha \t beta\n gamma  ".splitWhitespace(); // "alpha", "beta", "gamma"
```

`splitRegex` takes a regular expression and reports an invalid one instead of failing:

```zeron
match (text.splitRegex("[0-9]+")) {
    case Result.Ok(parts) -> println(parts.count());
    case Result.Err(RegexError.InvalidPattern(message)) -> println(message);
}
```

`String.join` puts values back together, and `StringJoiner` is the dedicated collector behind it:

```zeron
let csv = String.join(", ", headers);
let path = StringJoiner.withSeparator("/").join(segments);
```

A joiner is a `Collector`, so a stream can be joined directly with `collectWith`; see
[collections and iteration](15-collections-and-iteration.md) for collecting.

## A fixed sequence with `Array<T>`

An array stores several values of one type in a fixed-size sequence. Zeron writes its array type
as `Array<T>`, where `T` is the type of each element. For example, `Array<Int>` is an array of
integers. Write an array literal in a context that supplies its element type:

```zeron
let values: Array<Int> = [10, 20, 30];
let first = values[0];
```

Array indices start at zero. For the three-element value above, valid indices are `0`, `1`, and
`2`; use `values.length` to query its size. An array's length does not grow or shrink after it is
created.

This chapter uses arrays for reading values. The next chapter explains when an array's elements
can be changed, and the difference between a read-only and mutable view. A `for` statement can
visit an array's elements one at a time; see
[expressions and control flow](05-expressions-and-control-flow.md).

Strings are immutable text, while arrays are typed storage. Use the one that fits the
data: a `String` for text, and an array for a fixed number of same-typed elements. Neither is a
growable list; the standard-library `List<T>` is introduced in
[collections and iteration](15-collections-and-iteration.md).

## Indexing capabilities

Arrays keep intrinsic indexing: their bounds check is part of the intrinsic lowering and no evidence
is required. Other types can support the same syntax by providing the indexing capabilities:

```zeron
import zeron.lang.Index;
import zeron.lang.MutableIndex;
import zeron.lang.indexingFailure;

witness Index<Int, Int> for Grid {
    fn fetch(key: Int): Int {
        if (key >= 0 and key < this.cells.length) return this.cells[key];
        return indexingFailure<Int>("No cell at index " + key.toString() + ".");
    }
}

witness MutableIndex<Int, Int> for Grid {
    fn set(this: &Grid, key: Int, value: Int): Unit {
        if (key >= 0 and key < this.cells.length) this.cells[key] = value;
    }
}
```

`Index<K, V>` provides `receiver[key]` through `fetch`, the checked form: a missing key raises the
standard indexing failure instead of returning an absence value. The optional forms keep their own
names, such as `get` and `at`, which return `Option`. `indexingFailure` is the standard failure
helper; its result type lets `fetch` fail in an expression that must produce a value.

`MutableIndex<K, V>` adds a mutating `set` and enables `receiver[key] = value`. Indexed assignment
requires a mutable receiver, evaluates the receiver, key, and value once, and yields the assigned
value, matching arrays. Because `set` is mutating, a witness implements it with an explicit
reference receiver (`this: &Grid`).

Read-only types provide only `Index`. Arrays do not provide these witnesses, so generic code that
needs array indexing continues to use a concrete array type.

The bundled collections provide the capability themselves: `ArrayList<T>` and the map classes take
`[]` reads and `[]=` writes. See
[Collections and iteration](./15-collections-and-iteration.md#indexed-access).

<- [Previous: Functions](06-functions.md) | [Guide index](README.md) | [Next: References and mutation](08-references-and-mutation.md) ->

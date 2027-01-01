# Java interoperability
<- [Previous: Text processing](45-text-processing.md) | [Guide index](README.md) | [Next: Libraries and separate compilation](24-libraries-and-separate-compilation.md) ->

Zeron can resolve a deliberately small Java API surface from explicit class-directory/JAR roots and
from public classes in JDK packages exported to the generated unnamed module. In a manifest project,
list non-JDK class directories or JARs under `[dependencies].java-classpath`; a command-line project
build can supply `--java-classpath`. Generated code also needs non-JDK implementation roots on its
runtime classpath, which `zeron run` arranges from the manifest.

Resolution is based on explicitly imported or qualified Java binary names. Classpath roots are
searched in order and looked up directly; Zeron does not scan packages or create implicit imports.
JDK metadata is read directly from exported system modules without loading or initializing the
classes. The compile-time classpath and runtime classpath have related but distinct purposes:
compilation needs type signatures, while generated code needs the implementation classes when it
runs.

## Local Java sources in project builds

A manifest project can compile its own local Java sources as part of `zeron build`, `zeron run`, and
`zeron test`. Declare the source roots under `[dependencies].java-build-sources`:

```toml
[dependencies]
java-classpath = ["lib/host-api.jar"]
java-build-sources = ["java-src"]
java-sources = ["vendor/host-api-sources"]
```

Each `java-build-sources` entry must be an existing directory and must not overlap a target output
directory. All `.java` files under those roots are compiled in deterministic order with the
in-process JDK compiler before Zeron source resolution and compilation. Annotation processing is
disabled. The compile classpath is the configured `java-classpath` roots plus the JDK's platform
classes; use `java-sources` only for navigation-only source attachments, which are never compiled.

Compiled classes are written to `<target-output>/java`, which becomes the first entry of the
effective Java classpath for Zeron resolution, generated-program runtime launch, test compilation,
and `@CompileFailure` fixture compilation. Local classes therefore take precedence over duplicate
classes in configured `java-classpath` entries. Each target has its own generated Java directory,
and repeated builds fully recompile the declared roots without an incremental cache. A configured
root with no `.java` files is a success no-op. Single-file command-line builds and Zeron library
artifacts do not compile Java sources.

Java compiler errors report the Java source path, line, column, and compiler message with code
`ZR4002`. They fail the build with exit status 70 before Zeron compilation starts, and they appear
in `--diagnostics json` output. The build clean sequence runs before the Java stage; later Zeron
output cleaning preserves the generated `java` directory.

The language server treats `java-build-sources` roots as Java navigation roots in addition to
`java-sources`. It also adds any existing generated `<target-output>/java` directory to its Java
analysis classpath, so local types resolve after a build without duplicating that directory in
`java-classpath`. Opening a workspace does not compile Java sources.

The supported subset includes selected public declared constructors and methods, the supported
field-access forms, and expanded Java varargs calls when the component type is supported. Curated
external-class facades may expose static methods and may intentionally bind a fixed-argument call to
a Java varargs method while hiding its optional tail. Imports and signatures are checked during
resolution. Passing a prebuilt Java array as a varargs argument is not generally supported.

A Java `void` method and a Zeron `Unit` result are the same ordinary boundary: the wrapper for a host
`void` binding is emitted with a `void` result, and a Zeron `Unit` function exposed to Java is a
`void` method. A host method whose Java signature literally returns a `zeron.lang.Unit` object is
not that ordinary mapping and is bound through an explicit adapter rather than declared `void`.

Interop is not Java reflection or a general Java type system. Raw generic types, inherited-member
search, Java fields beyond the implemented subset, arbitrary Java arrays, and implicit conversion
of already-typed function values are unsupported. Effect-free lambdas and top-level function
references can implement Java functional interfaces discovered from class-file metadata, as
described below. The
standard library also supplies an allowlisted `java.io.File` facade:

```zeron
import java.io.File;

fn isFile(path: String): Boolean = File.new(path).isFile();
```

The facade exposes only its declared `File(String)` constructor and selected methods; calls to other
Java `File` members are rejected through the facade. External-class facade declarations are currently
included in compiled-library API indexes, so this allowlist also applies when consuming a compiled
standard library. When a Java surface is awkward or unsupported, a small Java adapter can expose a
simpler declared API to Zeron.

Treat interop as an explicit host boundary rather than a transparent import of the whole Java
object model. A small adapter can hide unsupported signatures and expose only the operations the
Zeron program needs. Direct Java invocations, constructor calls, and field accesses require an
`unsafe` expression:

```zeron
import java.util.UUID;

fn token(): String = unsafe (UUID.randomUUID().toString());
```

Curated external-class facades need no marker. `unsafe` acknowledges that unchecked host failures
and observable side effects are outside the typed Zeron effect signature; it does not bypass
descriptor support, visibility, module exports, overload checking, or generic-signature validation.
A public `static final` Java field with a class-file `ConstantValue` is a compile-time constant and
may be read without `unsafe`.

Java exceptions retain ordinary JVM behavior by default. Under `unsafe`, a direct call may let
checked Java exceptions escape without a mapping; those exceptions do not acquire a Zeron raised
effect. An external-class method can instead map its declared checked exceptions explicitly:

```zeron
public effect FileFailure {
    public property cause: java.io.IOException;
    public constructor fromIOException(cause: java.io.IOException) =
        FileFailure.new(cause);
}

public external class Reader = "java.io.Reader" {
    public read(): Int
        throws java.io.IOException -> FileFailure::fromIOException;
}
```

The mapping's public effect constructor must take one payload matching the mapped Java exception
type. Every checked exception in the Java method's declared exception list must be mapped. If
multiple types match, the most-specific mapping is selected. `RuntimeException` descendants and
`Error`s always propagate unchanged, and checked-exception constructors are not yet supported.
Mappings and the derived raised-effect signatures are preserved in compiled-library API indexes.

A direct Java call that declares no checked exception contributes no raised effect. The compiler
cannot verify that such a call is pure or that it cannot throw an unchecked exception, and the same
is true of calls through a facade beyond the facade's declared mappings. `unsafe` is not a purity
cast: a Zeron effect raised inside its operand still escapes and must be handled or declared by the
enclosing function. Prefer curated facades for reusable operations, and review each direct Java call
inside `unsafe` as an unchecked host boundary.

An effect-free Zeron lambda or top-level function reference may implement a Java functional
interface when the target parameter type is explicitly that interface
([ZEP-0148](../documents/zeps/ZEP-0148.md)). The compiler discovers the interface from class-file
metadata, including inherited abstract methods, so `Function`, `Predicate`, `Consumer`, `Supplier`,
`Comparator`, `Runnable`, `Callable`, the primitive specializations, and classpath SAMs use one path.
Parameter and return types are inferred from the SAM method after the interface's type arguments are
substituted:

```zeron
import java.util.function.Function;
import java.util.function.Predicate;

// Illustrative classpath facade.
public external class Mapper = "example.Mapper" {
    public static transform(values: Array<String>, function: Function<String?, String?>): Array<String>;
    public static keep(values: Array<String>, predicate: Predicate<String?>): Array<String>;
}

fn trimmed(values: Array<String>): Array<String> =
    Mapper.transform(values, (value) -> value!!.trim());
fn present(values: Array<String>): Array<String> =
    Mapper.keep(values, (value) -> value != null);
```

The target is the expected argument type, whether it is a direct Java call, a curated facade, or a
Zeron function parameter whose type is a Java interface. A Zeron function parameter is preferred when
both forms apply. Java overload resolution defers lambda and function-reference arguments and
reports an ambiguity rather than guessing when several SAM targets remain possible. SAM conversion
itself does not require `unsafe`; a direct Java call still does.

A converted callback is also a runtime suspension boundary. The emitted call that passes the
callback enters `SuspensionGuard`, and a level-3 handler outside that host frame rejects a suspension
with a program error instead of attempting to capture across Java, JNI, or native code. A handler
installed inside the callback records the marker depth and still suspends normally. The static rule
is stricter still: a converted callback may not declare a non-empty `performs` row.

Lowering reuses `LambdaMetafactory` with the Java interface as the call-site return type, so it adds
no runtime class, generated interface, or API-index field. A converted callback may not carry a
non-empty `performs` row; handle or map the effect inside the callback. Java reference types keep their
ordinary nullability mapping, so a callback parameter may receive `null` even when written as a
non-null Zeron reference. Java may retain the callback and invoke it later or on another thread; this
slice makes no lifetime, identity, serialization, or thread-safety promise. Only an inline lambda or
a top-level function reference converts; a stored Zeron function value requires an explicit adapter.

## Editor support

The language server surfaces the same interop boundary the compiler resolves. Hover on a Java type
shows its binary name and supported signature. A Java member that an external facade declares shows
only the facade's declaration, because it already names the source parameters and uses source type
names; a member without a facade shows its binary signature instead, and a call site that has no
facade falls back to the call-site shape. Completion after a qualified type offers its supported
constructors, static methods, and
static fields; completion after a value offers instance methods and fields. When a facade exists,
only its declared members are suggested, because the resolver rejects the rest. Each hover ends
with a `Go to definition` link to the same target as definition navigation.

Go-to-definition on a Zeron external function or facade member navigates to that Zeron declaration.
A direct Java reference navigates to Java source. The language server discovers the running JDK's
`lib/src.zip` and a `<name>-sources.jar` next to each `java-classpath` JAR, and also reads explicit
`[dependencies].java-sources` directories and `[dependencies].java-build-sources` roots. Sources
inside an archive are extracted once into a temporary cache so the editor can open them; the
extracted file keeps the original line positions. Existing generated `<target-output>/java`
directories are included in analysis classpaths after a build.
Without any source it falls back to the external declaration, or returns no target. Lookup is by
binary name and reads only the matching file, so no packages are scanned.

The exact supported signatures and limitations are tracked in
[design document 11](../documents/design_documents/design-document-11_compilation-libraries-and-host-integration.md).

<- [Previous: Text processing](45-text-processing.md) | [Guide index](README.md) | [Next: Libraries and separate compilation](24-libraries-and-separate-compilation.md) ->

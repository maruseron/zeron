package com.maruseron.zeron.verify;

import com.maruseron.zeron.scan.Token;

import java.util.List;

/**
 * A typed scalar term. Terms are structural values: two terms are equal when their constructors,
 * scalar types, root bindings, member segments, and constants are equal.
 */
public sealed interface Term permits Term.Constant, Term.Path, Term.Carrier, Term.Length,
        Term.Add, Term.Sub, Term.Neg {

    ScalarType type();

    /** A literal or compile-time constant. */
    record Constant(ScalarType type, Object value) implements Term {
        public Constant {
            if (value == null) throw new IllegalArgumentException("A scalar constant needs a value.");
        }
    }

    /** A stable path: a binding root plus read-only storage-backed member segments. */
    record Path(Token root, List<String> segments, ScalarType type) implements Term {
        public Path {
            if (root == null) throw new IllegalArgumentException("A scalar path needs a root.");
            if (type == null) throw new IllegalArgumentException("A scalar path needs a type.");
            segments = List.copyOf(segments);
        }

        public boolean startsWith(final Path prefix) {
            return root.equals(prefix.root)
                    && segments.size() >= prefix.segments.size()
                    && segments.subList(0, prefix.segments.size()).equals(prefix.segments);
        }

        String key() {
            return "p:" + type + ":" + root.lexeme() + ":" + root.hashCode()
                    + ":" + String.join(".", segments);
        }
    }

    /** The representation view of a guarded newtype value. */
    record Carrier(Term value) implements Term {
        @Override
        public ScalarType type() {
            return value.type();
        }
    }

    /** The immutable length of a stable array or string reference. */
    record Length(Term value) implements Term {
        @Override
        public ScalarType type() {
            return ScalarType.INT;
        }
    }

    record Add(Term left, Term right) implements Term {
        @Override
        public ScalarType type() {
            return left.type();
        }
    }

    record Sub(Term left, Term right) implements Term {
        @Override
        public ScalarType type() {
            return left.type();
        }
    }

    record Neg(Term value) implements Term {
        @Override
        public ScalarType type() {
            return value.type();
        }
    }

    static Term path(final Token root, final List<String> segments, final ScalarType type) {
        return new Path(root, segments, type);
    }

    static Term constant(final ScalarType type, final Object value) {
        return new Constant(type, value);
    }

    static Term carrier(final Term value) {
        return new Carrier(value);
    }

    static Term length(final Term value) {
        return new Length(value);
    }

    default String canonicalKey() {
        return switch (this) {
            case Constant constant -> "c:" + constant.type() + ":"
                    + (constant.value() instanceof String text
                        ? text.length() + ":" + text
                        : constant.value().toString());
            case Path path -> path.key();
            case Carrier carrier -> "carrier(" + carrier.value().canonicalKey() + ")";
            case Length length -> "len(" + length.value().canonicalKey() + ")";
            case Add add -> "add(" + add.left().canonicalKey() + ","
                    + add.right().canonicalKey() + ")";
            case Sub sub -> "sub(" + sub.left().canonicalKey() + ","
                    + sub.right().canonicalKey() + ")";
            case Neg neg -> "neg(" + neg.value().canonicalKey() + ")";
        };
    }
}

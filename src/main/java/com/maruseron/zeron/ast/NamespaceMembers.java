package com.maruseron.zeron.ast;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class NamespaceMembers {
    public record Member(String namespaceName, Stmt declaration,
                         List<Stmt.AnnotationApplication> annotations) {
        public Member {
            annotations = List.copyOf(annotations);
        }

        public Member(final String namespaceName, final Stmt declaration) {
            this(namespaceName, declaration, List.of());
        }
    }

    private static final ReferenceQueue<List<Stmt>> FLATTEN_QUEUE = new ReferenceQueue<>();
    private static final Map<Integer, List<WeakFlattenEntry>> FLATTEN_CACHE = new HashMap<>();

    private NamespaceMembers() {}

    /// Flattens namespace, bundle, witness, and class companion members. The result is cached by
    /// list identity; callers must pass an immutable declaration snapshot, as `CompilationUnit`
    /// and namespace declarations do.
    public static List<Member> flatten(final List<Stmt> declarations) {
        final var hash = System.identityHashCode(declarations);
        synchronized (FLATTEN_CACHE) {
            purgeClearedEntries();
            final var cached = cachedMembers(declarations, hash);
            if (cached != null) return cached;
        }
        final var flattened = flattenUncached(declarations);
        synchronized (FLATTEN_CACHE) {
            purgeClearedEntries();
            final var cached = cachedMembers(declarations, hash);
            if (cached != null) return cached;
            FLATTEN_CACHE.computeIfAbsent(hash, _ -> new ArrayList<>())
                    .add(new WeakFlattenEntry(declarations, hash, flattened));
            return flattened;
        }
    }

    static void invalidateCache() {
        synchronized (FLATTEN_CACHE) {
            FLATTEN_CACHE.clear();
        }
    }

    private static List<Member> cachedMembers(final List<Stmt> declarations, final int hash) {
        final var entries = FLATTEN_CACHE.get(hash);
        if (entries == null) return null;
        for (final var entry : entries) {
            if (entry.get() == declarations) return entry.members;
        }
        return null;
    }

    private static void purgeClearedEntries() {
        while (true) {
            final var cleared = FLATTEN_QUEUE.poll();
            if (cleared == null) return;
            final var entry = (WeakFlattenEntry) cleared;
            final var entries = FLATTEN_CACHE.get(entry.hash);
            if (entries == null) continue;
            entries.remove(entry);
            if (entries.isEmpty()) FLATTEN_CACHE.remove(entry.hash);
        }
    }

    private static List<Member> flattenUncached(final List<Stmt> declarations) {
        final var members = new ArrayList<Member>();
        for (final var declaration : declarations) {
            final var annotations = declaration instanceof Stmt.AnnotatedDeclaration annotated
                    ? annotated.annotations() : List.<Stmt.AnnotationApplication>of();
            final var unwrapped = declaration instanceof Stmt.AnnotatedDeclaration annotated
                    ? annotated.declaration() : declaration;
            if (unwrapped instanceof Stmt.Namespace namespace) {
                for (final var member : namespace.members()) {
                    add(members, namespace.name().lexeme(), member,
                            annotations.isEmpty() ? List.of() : annotations);
                }
            } else {
                add(members, null, unwrapped, annotations);
            }
        }
        return List.copyOf(members);
    }

    private static void add(final List<Member> members, final String namespaceName, final Stmt declaration) {
        add(members, namespaceName, declaration, List.of());
    }

    private static void add(final List<Member> members, final String namespaceName, final Stmt declaration,
                            final List<Stmt.AnnotationApplication> annotations) {
        final var unwrapped = declaration instanceof Stmt.AnnotatedDeclaration annotated
                ? annotated.declaration() : declaration;
        final var combinedAnnotations = declaration instanceof Stmt.AnnotatedDeclaration annotated
                ? annotated.annotations() : annotations;
        members.add(new Member(namespaceName, unwrapped, combinedAnnotations));
        if (unwrapped instanceof Stmt.WitnessBundle bundle) {
            for (final var member : bundle.members()) {
                add(members, namespaceName, member, List.of());
            }
        } else if (unwrapped instanceof Stmt.Witness witness) {
            for (final var method : witness.methods()) {
                members.add(new Member(namespaceName, method.implementation()));
            }
        } else if (unwrapped instanceof Stmt.ClassDecl classDeclaration) {
            final var companionName = simpleName(classDeclaration.name().lexeme());
            for (final var function : classDeclaration.staticFunctions()) {
                members.add(new Member(companionName, function));
            }
            for (final var witness : classDeclaration.higherKindedImplementations()) {
                members.add(new Member(namespaceName, witness));
                for (final var method : witness.methods()) {
                    members.add(new Member(namespaceName, method.implementation()));
                }
            }
        }
    }

    private static final class WeakFlattenEntry extends WeakReference<List<Stmt>> {
        final int hash;
        final List<Member> members;

        WeakFlattenEntry(final List<Stmt> declarations, final int hash, final List<Member> members) {
            super(declarations, FLATTEN_QUEUE);
            this.hash = hash;
            this.members = members;
        }
    }

    private static String simpleName(final String qualifiedName) {
        final var separator = qualifiedName.lastIndexOf('.');
        return separator < 0 ? qualifiedName : qualifiedName.substring(separator + 1);
    }

    public static String qualifiedName(final String packageName, final String namespaceName,
                                       final String memberName) {
        final var prefix = packageName == null || packageName.isEmpty()
                ? namespaceName
                : packageName + "." + namespaceName;
        return prefix + "." + memberName;
    }

    public static String storageName(final String namespaceName, final String memberName) {
        return namespaceName == null ? memberName : "$zeron$ns$" + namespaceName + "$" + memberName;
    }
}

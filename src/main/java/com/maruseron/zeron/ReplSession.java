package com.maruseron.zeron;

import com.maruseron.zeron.analize.ResolutionResult;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.scan.Scanner;
import com.maruseron.zeron.scan.TokenType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/// The REPL session's registry. Declarations, imports, and values share one name space: a name has
/// exactly one active provider, and replacing it marks dependent snippets stale instead of silently
/// changing what the name means.
final class ReplSession {
    enum Kind { DECLARATION, VALUE, IMPORT }

    enum State { ACTIVE, UNRESOLVED, STALE, REPLACED, REJECTED, DROPPED }

    static final class Snippet {
        final int id;
        final String source;
        final List<String> names;
        final Kind kind;
        final Set<String> dependencies = new LinkedHashSet<>();
        State state = State.UNRESOLVED;
        TypeDescriptor type;
        boolean mutable;

        private Snippet(final int id, final String source, final List<String> names,
                        final Kind kind, final TypeDescriptor type, final boolean mutable) {
            this.id = id;
            this.source = source;
            this.names = List.copyOf(names);
            this.kind = kind;
            this.type = type;
            this.mutable = mutable;
        }

        String label() {
            return "s" + id;
        }
    }

    record Commit(List<String> activated, List<String> replaced, List<String> stale) {}

    private final List<Snippet> snippets = new ArrayList<>();
    private final LinkedHashMap<String, Snippet> active = new LinkedHashMap<>();
    private int nextId = 1;

    Snippet stageDeclaration(final String source, final List<String> names) {
        final var snippet = new Snippet(nextId++, terminated(source), names,
                Kind.DECLARATION, null, false);
        snippets.add(snippet);
        return snippet;
    }

    Snippet stageValue(final String source, final String name, final TypeDescriptor type,
                       final boolean mutable) {
        final var snippet = new Snippet(nextId++, source.stripTrailing(), List.of(name),
                Kind.VALUE, type, mutable);
        snippets.add(snippet);
        return snippet;
    }

    Snippet stageImport(final String source, final String localName) {
        final var names = localName == null || localName.isEmpty() ? List.<String>of() : List.of(localName);
        final var snippet = new Snippet(nextId++, source.stripTrailing(), names,
                Kind.IMPORT, null, false);
        snippets.add(snippet);
        return snippet;
    }

    /// A declaration is joined to the next synthetic-unit declaration by a statement boundary.
    /// Block-bodied declarations already end with `}`, so only expression-bodied ones need `;`.
    private static String terminated(final String source) {
        final var stripped = source.stripTrailing();
        if (stripped.endsWith(";") || stripped.endsWith("}")) return stripped;
        return stripped + ";";
    }

    /// The candidate declaration source: active and pending declarations, excluding any provider
    /// whose names the candidate redeclares, plus the candidate exactly once.
    String trialSource(final Snippet candidate) {
        final var source = new StringBuilder();
        for (final var snippet : snippets) {
            if (snippet == candidate) continue;
            if (snippet.state != State.ACTIVE && snippet.state != State.UNRESOLVED
                    && snippet.state != State.STALE) continue;
            if (snippet.kind != Kind.DECLARATION) continue;
            if (snippet.names.stream().anyMatch(candidate.names::contains)) continue;
            source.append(snippet.source).append('\n');
        }
        source.append(candidate.source).append('\n');
        return source.toString();
    }

    String activeDeclarations() {
        return activeDeclarationsExcluding(Set.of());
    }

    String activeDeclarationsExcluding(final Set<String> excluded) {
        final var source = new StringBuilder();
        for (final var snippet : snippets) {
            if (snippet.kind != Kind.DECLARATION) continue;
            if (snippet.state != State.ACTIVE && snippet.state != State.STALE) continue;
            if (snippet.names.stream().anyMatch(excluded::contains)) continue;
            source.append(snippet.source).append('\n');
        }
        return source.toString();
    }

    String activeImports() {
        return activeImportsExcluding(Set.of());
    }

    String activeImportsExcluding(final Set<String> excluded) {
        final var source = new StringBuilder();
        for (final var snippet : snippets) {
            if (snippet.kind != Kind.IMPORT) continue;
            if (snippet.state != State.ACTIVE && snippet.state != State.STALE) continue;
            if (snippet.names.stream().anyMatch(excluded::contains)) continue;
            source.append(snippet.source).append('\n');
        }
        return source.toString();
    }

    boolean hasImport(final String source) {
        return snippets.stream().anyMatch(snippet -> snippet.kind == Kind.IMPORT
                && (snippet.state == State.ACTIVE || snippet.state == State.STALE)
                && snippet.source.equals(source.stripTrailing()));
    }

    /// Values that can be read and passed to the next submission. Stale values stay in the registry
    /// for `:list` and diagnostics but are not injected into generated code.
    List<Snippet> activeValues() {
        return snippets.stream()
                .filter(snippet -> snippet.kind == Kind.VALUE && snippet.state == State.ACTIVE)
                .toList();
    }

    Set<String> activeNames() {
        return Set.copyOf(active.keySet());
    }

    Snippet provider(final String name) {
        return active.get(name);
    }

    boolean hasValue(final String name) {
        final var provider = active.get(name);
        return provider != null && provider.kind == Kind.VALUE;
    }

    void keepPending(final Snippet candidate) {
        candidate.state = State.UNRESOLVED;
    }

    void reject(final Snippet candidate) {
        candidate.state = State.REJECTED;
    }

    /// Activates every pending declaration after a successful trial. Dependencies are resolved from
    /// the trial's compiler result; when that is unavailable, the identifier fallback is used.
    Commit commitPending(final ResolutionResult resolution) {
        final var activated = new ArrayList<String>();
        final var replaced = new ArrayList<String>();
        final var replacedSnippets = new LinkedHashSet<Snippet>();
        final var knownNames = new LinkedHashSet<>(active.keySet());
        for (final var snippet : snippets) {
            if (snippet.kind == Kind.DECLARATION && snippet.state == State.UNRESOLVED) {
                knownNames.addAll(snippet.names);
            }
        }

        for (final var snippet : List.copyOf(snippets)) {
            if (snippet.state != State.UNRESOLVED) continue;
            if (snippet.kind != Kind.DECLARATION) continue;
            snippet.dependencies.clear();
            snippet.dependencies.addAll(dependencies(snippet.source, resolution, knownNames));
            for (final var name : snippet.names) {
                final var previous = active.get(name);
                if (previous != null && previous != snippet) {
                    previous.state = State.REPLACED;
                    replaced.add(name);
                    replacedSnippets.add(previous);
                }
                active.put(name, snippet);
            }
            snippet.state = State.ACTIVE;
            activated.add(snippet.label());
        }
        final var stale = markDependentsStale(replaced, replacedSnippets);
        return new Commit(List.copyOf(activated), List.copyOf(replaced), List.copyOf(stale));
    }

    Commit commitValue(final Snippet candidate, final ResolutionResult resolution) {
        candidate.dependencies.clear();
        candidate.dependencies.addAll(dependencies(candidate.source, resolution, active.keySet()));
        candidate.dependencies.removeAll(candidate.names);
        candidate.state = State.ACTIVE;
        final var replaced = new ArrayList<String>();
        final var replacedSnippets = new LinkedHashSet<Snippet>();
        for (final var name : candidate.names) {
            final var previous = active.get(name);
            if (previous != null && previous != candidate) {
                previous.state = State.REPLACED;
                replaced.add(name);
                replacedSnippets.add(previous);
            }
            active.put(name, candidate);
        }
        final var stale = markDependentsStale(replaced, replacedSnippets);
        return new Commit(List.of(candidate.label()), List.copyOf(replaced), List.copyOf(stale));
    }

    Commit commitImport(final Snippet candidate) {
        candidate.state = State.ACTIVE;
        final var replaced = new ArrayList<String>();
        final var replacedSnippets = new LinkedHashSet<Snippet>();
        for (final var name : candidate.names) {
            final var previous = active.get(name);
            if (previous != null && previous != candidate) {
                previous.state = State.REPLACED;
                replaced.add(name);
                replacedSnippets.add(previous);
            }
            active.put(name, candidate);
        }
        final var stale = markDependentsStale(replaced, replacedSnippets);
        return new Commit(List.of(candidate.label()), List.copyOf(replaced), List.copyOf(stale));
    }

    /// A generation change invalidates every live value. Names remain in the registry so they are
    /// visible as stale, but they are no longer passed to later submissions.
    List<String> invalidateValues() {
        final var stale = new ArrayList<String>();
        for (final var snippet : snippets) {
            if (snippet.kind != Kind.VALUE || snippet.state != State.ACTIVE) continue;
            snippet.state = State.STALE;
            stale.add(snippet.label());
        }
        return List.copyOf(stale);
    }

    void reset() {
        snippets.clear();
        active.clear();
        nextId = 1;
    }

    String pendingNames() {
        final var names = new LinkedHashSet<String>();
        for (final var snippet : snippets) {
            if (snippet.state == State.UNRESOLVED) names.addAll(snippet.names);
        }
        return String.join(", ", names);
    }

    boolean hasPendingDeclarations() {
        return snippets.stream().anyMatch(snippet -> snippet.kind == Kind.DECLARATION
                && snippet.state == State.UNRESOLVED);
    }

    String pendingTrialSource() {
        final var source = new StringBuilder();
        for (final var snippet : snippets) {
            if (snippet.kind != Kind.DECLARATION) continue;
            if (snippet.state != State.ACTIVE && snippet.state != State.STALE
                    && snippet.state != State.UNRESOLVED) continue;
            source.append(snippet.source).append('\n');
        }
        return source.toString();
    }

    /// Resolution-backed dependency extraction. Reference targets cover calls and variable uses;
    /// reference type keys cover type names. The identifier scan limits the result to names this
    /// snippet actually mentions, so a resolved name elsewhere in the trial unit is not attributed
    /// to every snippet.
    static Set<String> dependencies(final String source,
                                    final ResolutionResult resolution,
                                    final Collection<String> knownNames) {
        final var mentioned = new LinkedHashSet<String>();
        for (final var token : Scanner.from(source).scanWithDiagnostics().tokens()) {
            if (token.type() == TokenType.IDENTIFIER && knownNames.contains(token.lexeme())) {
                mentioned.add(token.lexeme());
            }
        }
        if (resolution == null) return mentioned;

        final var resolved = new LinkedHashSet<String>();
        resolution.referenceTargets().values()
                .forEach(token -> resolved.add(token.lexeme()));
        resolution.referenceTypes().keySet()
                .forEach(token -> resolved.add(token.lexeme()));
        mentioned.retainAll(resolved);
        return mentioned;
    }

    private static boolean mentions(final String source, final String name) {
        return Scanner.from(source).scanWithDiagnostics().tokens().stream()
                .anyMatch(token -> token.type() == TokenType.IDENTIFIER
                        && token.lexeme().equals(name));
    }

    private List<String> markDependentsStale(final List<String> replaced,
                                             final Set<Snippet> replacedSnippets) {
        if (replaced.isEmpty()) return List.of();
        final var stale = new ArrayList<String>();
        for (final var snippet : active.values()) {
            if (replacedSnippets.contains(snippet)) continue;
            if (snippet.names.stream().anyMatch(replaced::contains)) continue;
            if (snippet.state == State.REPLACED || snippet.kind == Kind.IMPORT) continue;
            if (snippet.dependencies.stream().anyMatch(replaced::contains)
                    || replaced.stream().anyMatch(name -> mentions(snippet.source, name))) {
                if (snippet.state != State.STALE) stale.add(snippet.label());
                snippet.state = State.STALE;
            }
        }
        return List.copyOf(stale);
    }
}

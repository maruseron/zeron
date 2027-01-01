package com.maruseron.zeron.repl;

import com.maruseron.zeron.analize.ResolutionResult;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.scan.Scanner;
import com.maruseron.zeron.scan.TokenType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// The REPL session's registry. Declarations, imports, and values share one name space: a name has
/// exactly one active provider, and replacing it marks dependent snippets stale instead of silently
/// changing what the name means.
final class ReplSession {
    enum Kind {
        DECLARATION,
        VALUE,
        IMPORT
    }

    enum State {
        ACTIVE,
        UNRESOLVED,
        STALE,
        REPLACED,
        REJECTED,
        DROPPED
    }

    static final class Snippet {
        final int id;
        final int initialGroupId;
        final String source;
        final List<String> names;
        final Kind kind;
        final Set<String> dependencies = new LinkedHashSet<>();
        int groupId;
        State state = State.UNRESOLVED;
        TypeDescriptor type;
        boolean mutable;

        private Snippet(
                final int id,
                final int groupId,
                final String source,
                final List<String> names,
                final Kind kind,
                final TypeDescriptor type,
                final boolean mutable) {
            this.id = id;
            this.initialGroupId = groupId;
            this.groupId = groupId;
            this.source = source;
            this.names = List.copyOf(names);
            this.kind = kind;
            this.type = type;
            this.mutable = mutable;
        }

        String label() {
            return "s" + id;
        }

        String groupLabel() {
            return "g" + groupId;
        }
    }

    record Commit(List<String> activated, List<String> replaced, List<String> stale) {}

    static final class Scratch {
        final int number;
        final TypeDescriptor type;
        State state = State.ACTIVE;

        private Scratch(final int number, final TypeDescriptor type) {
            this.number = number;
            this.type = type;
        }

        String label() {
            return "$" + number;
        }

        /// Legal source identifier used to inject the scratch value into a wrapper.
        String parameterName() {
            return "_" + number;
        }
    }

    record DropResult(String label, List<String> stale, String error) {}

    private final List<Snippet> snippets = new ArrayList<>();
    private final List<Scratch> scratches = new ArrayList<>();
    private final LinkedHashMap<String, Snippet> active = new LinkedHashMap<>();
    private int nextId = 1;
    private int nextGroupId = 1;
    private int nextScratch = 1;

    Snippet stageDeclaration(final String source, final List<String> names) {
        final var snippet =
                new Snippet(nextId++, nextGroupId++, terminated(source), names, Kind.DECLARATION, null, false);
        snippets.add(snippet);
        return snippet;
    }

    Snippet stageValue(final String source, final String name, final TypeDescriptor type, final boolean mutable) {
        final var snippet =
                new Snippet(nextId++, nextGroupId++, source.stripTrailing(), List.of(name), Kind.VALUE, type, mutable);
        snippets.add(snippet);
        return snippet;
    }

    Snippet stageImport(final String source, final String localName) {
        final var names = localName == null || localName.isEmpty() ? List.<String>of() : List.of(localName);
        final var snippet =
                new Snippet(nextId++, nextGroupId++, source.stripTrailing(), names, Kind.IMPORT, null, false);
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
            if (snippet.state != State.ACTIVE && snippet.state != State.UNRESOLVED && snippet.state != State.STALE)
                continue;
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
        return snippets.stream()
                .anyMatch(snippet -> snippet.kind == Kind.IMPORT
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

    List<Snippet> allSnippets() {
        return List.copyOf(snippets);
    }

    List<Scratch> allScratches() {
        return List.copyOf(scratches);
    }

    List<Scratch> activeScratches() {
        return scratches.stream()
                .filter(scratch -> scratch.state == State.ACTIVE)
                .toList();
    }

    int nextScratchNumber() {
        return nextScratch;
    }

    Scratch commitScratch(final int number, final TypeDescriptor type) {
        final var scratch = new Scratch(number, type);
        scratches.add(scratch);
        nextScratch = number + 1;
        return scratch;
    }

    Scratch scratch(final int number) {
        for (final var scratch : scratches) {
            if (scratch.number == number) return scratch;
        }
        return null;
    }

    Scratch latestScratch() {
        for (var index = scratches.size() - 1; index >= 0; index--) {
            final var scratch = scratches.get(index);
            if (scratch.state == State.ACTIVE) return scratch;
        }
        return null;
    }

    List<String> invalidateScratches() {
        final var stale = new ArrayList<String>();
        for (final var scratch : scratches) {
            if (scratch.state != State.ACTIVE) continue;
            scratch.state = State.STALE;
            stale.add(scratch.label());
        }
        return List.copyOf(stale);
    }

    DropResult drop(final String reference) {
        if (reference.startsWith("$")) {
            final int number;
            try {
                number = Integer.parseInt(reference.substring(1));
            } catch (final NumberFormatException exception) {
                return new DropResult(reference, List.of(), "Unknown scratch reference: " + reference);
            }
            final var scratch = scratch(number);
            if (scratch == null || scratch.state == State.DROPPED) {
                return new DropResult(reference, List.of(), "Unknown scratch reference: " + reference);
            }
            scratch.state = State.DROPPED;
            final var stale = new ArrayList<String>();
            for (final var snippet : snippets) {
                if (snippet.kind == Kind.IMPORT) continue;
                if (snippet.state != State.ACTIVE && snippet.state != State.STALE) continue;
                if (snippet.dependencies.contains(scratch.parameterName())
                        || snippet.source.contains(scratch.parameterName())) {
                    snippet.state = snippet.kind == Kind.DECLARATION ? State.UNRESOLVED : State.STALE;
                    stale.add(snippet.label());
                }
            }
            return new DropResult(scratch.label(), List.copyOf(stale), null);
        }
        Snippet target = null;
        Integer groupId = null;
        if (reference.startsWith("s")) {
            try {
                final var id = Integer.parseInt(reference.substring(1));
                target = snippets.stream()
                        .filter(snippet -> snippet.id == id)
                        .findFirst()
                        .orElse(null);
            } catch (final NumberFormatException _) {
                target = null;
            }
        } else if (reference.startsWith("g")) {
            try {
                groupId = Integer.parseInt(reference.substring(1));
            } catch (final NumberFormatException _) {
                groupId = null;
            }
        }
        if (target == null && groupId == null) target = active.get(reference);
        if (target == null && groupId == null) {
            return new DropResult(reference, List.of(), "Unknown snippet or name: " + reference);
        }
        if (groupId == null && (target.state == State.DROPPED || target.state == State.REPLACED)) {
            return new DropResult(target.label(), List.of(), "Snippet is no longer active: " + reference);
        }
        final var group = groupId != null ? groupId : target.groupId;
        final var targets = snippets.stream()
                .filter(snippet -> snippet.groupId == group)
                .filter(snippet -> snippet.state == State.ACTIVE
                        || snippet.state == State.UNRESOLVED
                        || snippet.state == State.STALE)
                .toList();
        if (targets.isEmpty()) {
            return new DropResult(reference, List.of(), "Compilation group is no longer active: " + reference);
        }
        for (final var member : targets) member.state = State.DROPPED;
        final var droppedNames = new ArrayList<String>();
        for (final var member : targets) {
            for (final var name : member.names) {
                if (active.get(name) == member) {
                    active.remove(name);
                    droppedNames.add(name);
                }
            }
        }
        final var stale = new ArrayList<String>();
        for (final var snippet : snippets) {
            if (targets.contains(snippet) || snippet.kind == Kind.IMPORT) continue;
            if (snippet.state != State.ACTIVE && snippet.state != State.STALE) continue;
            if (snippet.dependencies.stream().anyMatch(droppedNames::contains)
                    || droppedNames.stream().anyMatch(name -> mentions(snippet.source, name))) {
                snippet.state = snippet.kind == Kind.DECLARATION ? State.UNRESOLVED : State.STALE;
                stale.add(snippet.label());
            }
        }
        final var label = targets.size() == 1
                ? targets.getFirst().label()
                : "g" + group + " ("
                        + String.join(", ", targets.stream().map(Snippet::label).toList()) + ")";
        return new DropResult(label, List.copyOf(stale), null);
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
        final var knownNames = knownNames();
        snippets.stream()
                .filter(snippet -> snippet.kind == Kind.DECLARATION
                        && (snippet.state == State.ACTIVE
                                || snippet.state == State.STALE
                                || snippet.state == State.UNRESOLVED))
                .forEach(snippet -> knownNames.addAll(snippet.names));

        for (final var snippet : List.copyOf(snippets)) {
            if (snippet.state != State.UNRESOLVED) continue;
            if (snippet.kind != Kind.DECLARATION) continue;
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
        refreshCompilationGroups(resolution, knownNames);
        return new Commit(List.copyOf(activated), List.copyOf(replaced), List.copyOf(stale));
    }

    Commit commitValue(final Snippet candidate, final ResolutionResult resolution) {
        candidate.dependencies.clear();
        candidate.dependencies.addAll(dependencies(candidate.source, resolution, knownNames()));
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
        scratches.clear();
        active.clear();
        nextId = 1;
        nextGroupId = 1;
        nextScratch = 1;
    }

    String pendingNames() {
        final var names = new LinkedHashSet<String>();
        for (final var snippet : snippets) {
            if (snippet.state == State.UNRESOLVED) names.addAll(snippet.names);
        }
        return String.join(", ", names);
    }

    boolean hasPendingDeclarations() {
        return snippets.stream()
                .anyMatch(snippet -> snippet.kind == Kind.DECLARATION && snippet.state == State.UNRESOLVED);
    }

    String pendingTrialSource() {
        final var source = new StringBuilder();
        for (final var snippet : snippets) {
            if (snippet.kind != Kind.DECLARATION) continue;
            if (snippet.state != State.ACTIVE && snippet.state != State.STALE && snippet.state != State.UNRESOLVED)
                continue;
            source.append(snippet.source).append('\n');
        }
        return source.toString();
    }

    /// Resolution-backed dependency extraction. Reference targets cover calls and variable uses;
    /// reference type keys cover type names. The identifier scan limits the result to names this
    /// snippet actually mentions, so a resolved name elsewhere in the trial unit is not attributed
    /// to every snippet.
    static Set<String> dependencies(
            final String source, final ResolutionResult resolution, final Collection<String> knownNames) {
        final var mentioned = new LinkedHashSet<String>();
        for (final var token : Scanner.from(source).scanWithDiagnostics().tokens()) {
            if (token.type() == TokenType.IDENTIFIER && knownNames.contains(token.lexeme())) {
                mentioned.add(token.lexeme());
            }
        }
        if (resolution == null) return mentioned;

        final var resolved = new LinkedHashSet<String>();
        resolution.referenceTargets().values().forEach(token -> resolved.add(token.lexeme()));
        resolution.referenceTypes().keySet().forEach(token -> resolved.add(token.lexeme()));
        mentioned.retainAll(resolved);
        return mentioned;
    }

    private Set<String> knownNames() {
        final var names = new LinkedHashSet<>(active.keySet());
        for (final var scratch : activeScratches()) names.add(scratch.parameterName());
        return names;
    }

    private void refreshCompilationGroups(final ResolutionResult resolution, final Set<String> knownNames) {
        final var declarations = snippets.stream()
                .filter(snippet -> snippet.kind == Kind.DECLARATION)
                .filter(snippet -> snippet.state == State.ACTIVE)
                .toList();
        final var providers = new LinkedHashMap<String, Snippet>();
        for (final var snippet : declarations) {
            for (final var name : snippet.names) {
                if (active.get(name) == snippet) providers.put(name, snippet);
            }
            snippet.groupId = snippet.initialGroupId;
            snippet.dependencies.clear();
            snippet.dependencies.addAll(dependencies(snippet.source, resolution, knownNames));
        }

        final var edges = new LinkedHashMap<Snippet, Set<Snippet>>();
        for (final var snippet : declarations) {
            final var targets = new LinkedHashSet<Snippet>();
            for (final var dependency : snippet.dependencies) {
                final var provider = providers.get(dependency);
                if (provider != null) targets.add(provider);
            }
            edges.put(snippet, targets);
        }
        for (final var component : new StrongComponents(declarations, edges).components()) {
            if (component.size() < 2) continue;
            final var group = component.stream()
                    .mapToInt(snippet -> snippet.initialGroupId)
                    .min()
                    .orElseThrow();
            component.forEach(snippet -> snippet.groupId = group);
        }
    }

    private static final class StrongComponents {
        private final List<Snippet> nodes;
        private final Map<Snippet, Set<Snippet>> edges;
        private final Map<Snippet, Integer> indexes = new LinkedHashMap<>();
        private final Map<Snippet, Integer> lowLinks = new LinkedHashMap<>();
        private final java.util.ArrayDeque<Snippet> stack = new java.util.ArrayDeque<>();
        private final Set<Snippet> onStack = new LinkedHashSet<>();
        private final List<List<Snippet>> components = new ArrayList<>();
        private int nextIndex;

        private StrongComponents(final List<Snippet> nodes, final Map<Snippet, Set<Snippet>> edges) {
            this.nodes = nodes;
            this.edges = edges;
        }

        List<List<Snippet>> components() {
            for (final var node : nodes) {
                if (!indexes.containsKey(node)) visit(node);
            }
            return components;
        }

        private void visit(final Snippet node) {
            indexes.put(node, nextIndex);
            lowLinks.put(node, nextIndex++);
            stack.push(node);
            onStack.add(node);
            for (final var target : edges.getOrDefault(node, Set.of())) {
                if (!indexes.containsKey(target)) {
                    visit(target);
                    lowLinks.put(node, Math.min(lowLinks.get(node), lowLinks.get(target)));
                } else if (onStack.contains(target)) {
                    lowLinks.put(node, Math.min(lowLinks.get(node), indexes.get(target)));
                }
            }
            if (!lowLinks.get(node).equals(indexes.get(node))) return;
            final var component = new ArrayList<Snippet>();
            Snippet member;
            do {
                member = stack.pop();
                onStack.remove(member);
                component.add(member);
            } while (member != node);
            components.add(List.copyOf(component));
        }
    }

    private static boolean mentions(final String source, final String name) {
        return Scanner.from(source).scanWithDiagnostics().tokens().stream()
                .anyMatch(token ->
                        token.type() == TokenType.IDENTIFIER && token.lexeme().equals(name));
    }

    private List<String> markDependentsStale(final List<String> replaced, final Set<Snippet> replacedSnippets) {
        if (replaced.isEmpty()) return List.of();
        final var stale = new ArrayList<String>();
        final var replacedGroups =
                replacedSnippets.stream().map(snippet -> snippet.groupId).collect(java.util.stream.Collectors.toSet());
        for (final var snippet : active.values()) {
            if (replacedSnippets.contains(snippet)) continue;
            if (snippet.names.stream().anyMatch(replaced::contains)) continue;
            if (snippet.state == State.REPLACED || snippet.kind == Kind.IMPORT) continue;
            if (replacedGroups.contains(snippet.groupId)
                    || snippet.dependencies.stream().anyMatch(replaced::contains)
                    || replaced.stream().anyMatch(name -> mentions(snippet.source, name))) {
                if (snippet.state != State.STALE) stale.add(snippet.label());
                snippet.state = State.STALE;
            }
        }
        return List.copyOf(stale);
    }
}

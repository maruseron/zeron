package com.maruseron.zeron.cli;

import com.maruseron.zeron.analize.ReceiverVariants;
import com.maruseron.zeron.analize.ResolutionResult;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.diagnostic.SourcePosition;
import com.maruseron.zeron.diagnostic.SourceSpan;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.domain.ZeronVersions;
import com.maruseron.zeron.project.ProjectAnalysisWorkspace;
import com.maruseron.zeron.scan.Token;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/// Read-only source mapping for `zeron dump bytecode`. Mapping comes only from existing
/// class-file debug attributes and from a discoverable project manifest or Zeron API index.
final class BytecodeMapping {
    record SourceSpan(
            String sourceUri,
            int startLine,
            int startColumn,
            int startOffset,
            int endLine,
            int endColumn,
            int endOffset) {}

    record Mapping(
            String status,
            String detail,
            String declaration,
            String sourceUri,
            SourceSpan range,
            Integer line,
            String origin,
            String sourceType) {
        static final String DECLARATION = "declaration";
        static final String LINE = "line";
        static final String CATALOG = "catalog";
        static final String UNAVAILABLE = "unavailable";

        boolean available() {
            return !UNAVAILABLE.equals(status);
        }

        static Mapping unavailable() {
            return new Mapping(UNAVAILABLE, "unavailable", null, null, null, null, null, null);
        }
    }

    private record Resolved(Span span, String declaration, String sourceType) {}

    private record Span(
            String sourceUri,
            int startLine,
            int startColumn,
            int startOffset,
            int endLine,
            int endColumn,
            int endOffset) {
        SourceSpan toPublic() {
            return new SourceSpan(sourceUri, startLine, startColumn, startOffset, endLine, endColumn, endOffset);
        }
    }

    private final Map<String, Resolved> classMappings = new HashMap<>();
    private final Map<String, Resolved> fieldMappings = new HashMap<>();
    private final Map<String, Resolved> methodMappings = new HashMap<>();
    private final Map<String, Resolved> globalFields = new HashMap<>();
    private final Map<String, Resolved> globalMethods = new HashMap<>();
    private final Set<String> ambiguousGlobalFields = new HashSet<>();
    private final Set<String> ambiguousGlobalMethods = new HashSet<>();
    private boolean hasCatalog;

    private BytecodeMapping(final boolean hasCatalog) {
        this.hasCatalog = hasCatalog;
    }

    static BytecodeMapping forTarget(final Path target, final Consumer<String> debug) {
        final var mapper = new BytecodeMapping(false);
        final var manifest = findManifest(target);
        if (manifest.isPresent()) {
            try {
                final var workspace = ProjectAnalysisWorkspace.open(manifest.get(), debug);
                final var snapshot = workspace.analyze(Map.of());
                snapshot.resolution().ifPresent(mapper::addResolution);
            } catch (final Exception ignored) {
                // A missing or invalid manifest must not prevent structural inspection.
            }
        }
        mapper.addLibraryIndexes(target);
        return mapper;
    }

    boolean hasCatalog() {
        return hasCatalog;
    }

    Mapping mapClass(final String internalName) {
        final var resolved = classMappings.get(normalize(internalName));
        if (resolved != null) return fromResolved(resolved);
        return Mapping.unavailable();
    }

    Mapping mapField(final String internalName, final String fieldName, final String sourceType) {
        final var owner = normalize(internalName);
        final var direct = fieldMappings.get(fieldKey(owner, fieldName));
        final var global = globalField(fieldName);
        if (direct != null && direct.span() != null) return fromResolved(direct, sourceType);
        if (global != null && global.span() != null) return fromResolved(global, sourceType);
        if (direct != null) return fromResolved(direct, sourceType);
        if (global != null) return fromResolved(global, sourceType);
        return Mapping.unavailable();
    }

    Mapping mapMethod(
            final String internalName,
            final String methodName,
            final String descriptor,
            final String sourceFile,
            final Integer debugLine,
            final String sourceType) {
        final var owner = normalize(internalName);
        final var direct = methodMappings.get(methodKey(owner, methodName));
        final var global = globalMethod(methodName);
        if (direct != null && direct.span() != null) return fromResolved(direct, sourceType);
        if (global != null && global.span() != null) return fromResolved(global, sourceType);
        if (direct != null) return fromResolved(direct, sourceType);
        if (global != null) return fromResolved(global, sourceType);
        if (debugLine != null) {
            return new Mapping(Mapping.LINE, "line_only", null, sourceFile, null, debugLine, "classfile_debug", null);
        }
        return Mapping.unavailable();
    }

    private Resolved globalField(final String name) {
        final var key = normalize(name);
        if (ambiguousGlobalFields.contains(key)) return null;
        return globalFields.get(key);
    }

    private Resolved globalMethod(final String name) {
        final var key = normalize(name);
        if (ambiguousGlobalMethods.contains(key)) return null;
        return globalMethods.get(key);
    }

    private static Mapping fromResolved(final Resolved resolved, final String sourceType) {
        if (resolved.span() != null) {
            return new Mapping(
                    Mapping.DECLARATION,
                    "declaration_span",
                    resolved.declaration(),
                    resolved.span().sourceUri(),
                    resolved.span().toPublic(),
                    null,
                    "project_catalog",
                    sourceType != null ? sourceType : resolved.sourceType());
        }
        return new Mapping(
                Mapping.CATALOG,
                "catalog_metadata",
                resolved.declaration(),
                null,
                null,
                null,
                "catalog",
                sourceType != null ? sourceType : resolved.sourceType());
    }

    private static Mapping fromResolved(final Resolved resolved) {
        return fromResolved(resolved, null);
    }

    private void addResolution(final ResolutionResult resolution) {
        final var packageName = resolution.packageName();

        for (final var declaration : resolution.classes().values()) {
            final var qname = qualify(resolution, declaration.name());
            final var owner = internal(qname);
            addClass(owner, tokenSpan(declaration.name()), qname, null);
            for (final var field : declaration.fields()) {
                addField(owner, field.name().lexeme(), tokenSpan(field.name()), qname, field.type());
                addGlobalField(
                        field.name().lexeme(), tokenSpan(field.name()), qname, TypeFormatter.format(field.type()));
            }
            for (final var property : declaration.properties()) {
                addProperty(owner, property.name().lexeme(), tokenSpan(property.name()), qname, property.type());
            }
            final var constructorName = declaration.constructor().name();
            if (constructorName != null) {
                addMethod(owner, "<init>", tokenSpan(constructorName), qname, null);
            }
            for (final var constructor : declaration.namedConstructors()) {
                addMethod(
                        owner,
                        constructor.name().lexeme(),
                        tokenSpan(constructor.name()),
                        qname,
                        TypeFormatter.format(constructor.typeDescriptor()));
            }
            for (final var method : declaration.methods()) {
                final var jvmName = safeJvmName(resolution, qname, method.name().lexeme(), method.typeDescriptor());
                addMethod(
                        owner, jvmName, tokenSpan(method.name()), qname, TypeFormatter.format(method.typeDescriptor()));
                if (!jvmName.equals(method.name().lexeme())) {
                    addMethod(
                            owner,
                            method.name().lexeme(),
                            tokenSpan(method.name()),
                            qname,
                            TypeFormatter.format(method.typeDescriptor()));
                }
            }
            for (final var pattern : declaration.patterns()) {
                final var helper = Stmt.Pattern.helperName(pattern.name().lexeme());
                final var typed = Stmt.Pattern.typedHelperName(pattern.name().lexeme());
                final var span = tokenSpan(pattern.name());
                addMethod(owner, helper, span, qname + "." + pattern.name().lexeme(), null);
                addMethod(owner, typed, span, qname + "." + pattern.name().lexeme(), null);
                final var resultClass =
                        Stmt.Pattern.resultClassName(qname, pattern.name().lexeme());
                addClass(
                        internal(resultClass),
                        span,
                        qname + "." + pattern.name().lexeme(),
                        null);
                for (var index = 0; index < pattern.outputs().size(); index++) {
                    final var output = pattern.outputs().get(index);
                    addField(
                            internal(resultClass),
                            Stmt.Pattern.resultFieldName(index),
                            tokenSpan(output.name()),
                            qname + "." + pattern.name().lexeme(),
                            null);
                }
            }
        }

        for (final var declaration : resolution.contracts().values()) {
            final var qname = qualify(resolution, declaration.name());
            final var owner = internal(qname);
            addClass(owner, tokenSpan(declaration.name()), qname, null);
            for (final var method : declaration.methods()) {
                final var jvmName = safeJvmName(resolution, qname, method.name().lexeme(), method.typeDescriptor());
                addMethod(
                        owner, jvmName, tokenSpan(method.name()), qname, TypeFormatter.format(method.typeDescriptor()));
                if (!jvmName.equals(method.name().lexeme())) {
                    addMethod(
                            owner,
                            method.name().lexeme(),
                            tokenSpan(method.name()),
                            qname,
                            TypeFormatter.format(method.typeDescriptor()));
                }
            }
            for (final var property : declaration.properties()) {
                addProperty(owner, property.name().lexeme(), tokenSpan(property.name()), qname, property.type());
            }
        }

        for (final var declaration : resolution.sums().values()) {
            final var qname = qualify(resolution, declaration.name());
            addClass(internal(qname), tokenSpan(declaration.name()), qname, null);
            for (final var sumCase : declaration.cases()) {
                final var caseClass = qname + "$$sum$" + sumCase.name().lexeme();
                final var caseSpan = tokenSpan(sumCase.name());
                addClass(
                        internal(caseClass),
                        caseSpan,
                        qname + "." + sumCase.name().lexeme(),
                        null);
                for (var index = 0; index < sumCase.payloads().size(); index++) {
                    final var payload = sumCase.payloads().get(index);
                    final var name = "$zeron$payload$" + index;
                    addField(
                            internal(caseClass),
                            name,
                            tokenSpan(payload.name()),
                            qname + "." + sumCase.name().lexeme(),
                            payload.type());
                    addMethod(
                            internal(caseClass),
                            name,
                            tokenSpan(payload.name()),
                            qname + "." + sumCase.name().lexeme(),
                            payload.type().name());
                    addField(
                            internal(caseClass),
                            payload.name().lexeme(),
                            tokenSpan(payload.name()),
                            qname + "." + sumCase.name().lexeme(),
                            payload.type());
                }
            }
        }

        for (final var declaration : resolution.products().values()) {
            final var qname = qualify(resolution, declaration.name());
            final var owner = internal(qname);
            addClass(owner, tokenSpan(declaration.name()), qname, null);
            addMethod(owner, "<init>", tokenSpan(declaration.name()), qname, null);
            for (final var component : declaration.components()) {
                addProperty(owner, component.name().lexeme(), tokenSpan(component.name()), qname, component.type());
            }
        }

        for (final var declaration : resolution.newtypes().values()) {
            final var qname = qualify(resolution, declaration.name());
            final var owner = internal(qname);
            addClass(owner, tokenSpan(declaration.name()), qname, null);
            addMethod(owner, "<init>", tokenSpan(declaration.name()), qname, null);
        }

        for (final var entry : resolution.topLevelValueSymbols().entrySet()) {
            final var variable = entry.getKey();
            final var token = entry.getValue();
            final var qname = qualify(resolution.packageName(), variable.name().lexeme());
            final var type = variable.type() == null ? null : TypeFormatter.format(variable.type());
            addGlobalField(variable.name().lexeme(), tokenSpan(token), qname, type);
            addGlobalField("$zeron$get$" + variable.name().lexeme(), tokenSpan(token), qname, type);
            addGlobalField("$zeron$init$" + variable.name().lexeme(), tokenSpan(token), qname, null);
        }

        for (final var entry : resolution.functionNamesByDeclaration().entrySet()) {
            final var token = entry.getKey();
            final var qname = entry.getValue();
            if (token == null || qname == null) continue;
            addGlobalMethod(token.lexeme(), tokenSpan(token), qname, null);
        }

        for (final var extension : resolution.extensions()) {
            final var qname = resolution.functionNamesByDeclaration().get(extension.name());
            final var span = tokenSpan(extension.name());
            final var type = TypeFormatter.format(extension.typeDescriptor());
            addGlobalMethod(
                    extension.name().lexeme(),
                    span,
                    qname == null ? extension.name().lexeme() : qname,
                    type);
            if (extension.property()) {
                final var propertyName = extension.name().lexeme();
                addGlobalMethod("$zeron$get$" + propertyName, span, qname == null ? propertyName : qname, type);
            }
        }

        // Record that mapping came from real project analysis even if a particular declaration
        // has no span (for example, a source declaration without location data).
        hasCatalog = true;
    }

    private void addLibraryIndexes(final Path target) {
        final var indexes = new ArrayList<ZeronLibraryIndex>();
        try {
            if (Files.isRegularFile(target)) {
                final var name = target.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
                if (name.endsWith(".jar")) {
                    indexes.add(ZeronLibraryIndex.readFromJar(target));
                } else {
                    final var ancestor =
                            indexAncestor(target.toAbsolutePath().normalize().getParent());
                    if (ancestor != null) indexes.add(ancestor);
                }
            } else if (Files.isDirectory(target)) {
                final var direct = tryReadDirectory(target);
                if (direct != null) indexes.add(direct);
                final var ancestor =
                        indexAncestor(target.toAbsolutePath().normalize().getParent());
                if (ancestor != null) indexes.add(ancestor);
            }
        } catch (final Exception ignored) {
            // An absent or unreadable index only reduces mapping detail.
        }
        for (final var index : indexes) addIndex(index);
    }

    private static ZeronLibraryIndex tryReadDirectory(final Path directory) {
        try {
            if (Files.isRegularFile(directory.resolve(ZeronVersions.API_INDEX_RELATIVE_PATH))) {
                return ZeronLibraryIndex.readFromDirectory(directory);
            }
        } catch (final Exception ignored) {
            // Ignore malformed or incompatible indexes; structural data is still available.
        }
        return null;
    }

    private static ZeronLibraryIndex indexAncestor(Path directory) {
        while (directory != null) {
            final var index = tryReadDirectory(directory);
            if (index != null) return index;
            directory = directory.getParent();
        }
        return null;
    }

    private void addIndex(final ZeronLibraryIndex index) {
        for (final var exported : index.declarations()) {
            switch (exported) {
                case ZeronLibraryIndex.ClassExport declaration -> {
                    final var owner = internal(declaration.qualifiedName());
                    addCatalogClass(owner, declaration.qualifiedName());
                    addCatalogClass(owner + "$$effect", declaration.qualifiedName());
                    addMethod(owner, "<init>", null, declaration.qualifiedName(), null);
                    for (final var method : declaration.methods()) {
                        addMethod(
                                owner,
                                method.name(),
                                null,
                                declaration.qualifiedName() + "." + method.name(),
                                TypeFormatter.format(method.signature()));
                    }
                    for (final var constructor : declaration.namedConstructors()) {
                        addMethod(
                                owner,
                                constructor.name(),
                                null,
                                declaration.qualifiedName() + "." + constructor.name(),
                                TypeFormatter.format(constructor.signature()));
                    }
                    for (final var property : declaration.properties()) {
                        addCatalogProperty(owner, property.name(), declaration.qualifiedName(), property.type());
                    }
                    for (final var field : declaration.fields()) {
                        addCatalogField(
                                owner, field.name(), declaration.qualifiedName(), TypeFormatter.format(field.type()));
                    }
                    for (final var pattern : declaration.patterns()) {
                        final var helper = Stmt.Pattern.helperName(pattern.name());
                        addMethod(owner, helper, null, declaration.qualifiedName() + "." + pattern.name(), null);
                        addMethod(
                                owner,
                                Stmt.Pattern.typedHelperName(pattern.name()),
                                null,
                                declaration.qualifiedName() + "." + pattern.name(),
                                null);
                        final var resultClass =
                                Stmt.Pattern.resultClassName(declaration.qualifiedName(), pattern.name());
                        addCatalogClass(internal(resultClass), declaration.qualifiedName() + "." + pattern.name());
                    }
                }
                case ZeronLibraryIndex.ContractExport declaration -> {
                    final var owner = internal(declaration.qualifiedName());
                    addCatalogClass(owner, declaration.qualifiedName());
                    for (final var method : declaration.methods()) {
                        addMethod(
                                owner,
                                method.name(),
                                null,
                                declaration.qualifiedName() + "." + method.name(),
                                TypeFormatter.format(method.signature()));
                    }
                    for (final var property : declaration.properties()) {
                        addCatalogProperty(owner, property.name(), declaration.qualifiedName(), property.type());
                    }
                }
                case ZeronLibraryIndex.SumExport declaration -> {
                    final var qname = declaration.qualifiedName();
                    final var owner = internal(qname);
                    addCatalogClass(owner, qname);
                    for (final var sumCase : declaration.cases()) {
                        final var caseOwner = owner + "$$sum$" + sumCase.name();
                        addCatalogClass(caseOwner, qname + "." + sumCase.name());
                        for (var payloadIndex = 0;
                                payloadIndex < sumCase.payloads().size();
                                payloadIndex++) {
                            final var payload = sumCase.payloads().get(payloadIndex);
                            final var name = "$zeron$payload$" + payloadIndex;
                            addCatalogField(
                                    caseOwner,
                                    name,
                                    qname + "." + sumCase.name() + "." + payload.name(),
                                    TypeFormatter.format(payload.type()));
                            addMethod(
                                    caseOwner,
                                    name,
                                    null,
                                    qname + "." + sumCase.name() + "." + payload.name(),
                                    TypeFormatter.format(payload.type()));
                        }
                    }
                }
                case ZeronLibraryIndex.ProductExport declaration -> {
                    final var owner = internal(declaration.qualifiedName());
                    addCatalogClass(owner, declaration.qualifiedName());
                    addMethod(owner, "<init>", null, declaration.qualifiedName(), null);
                    for (final var component : declaration.components()) {
                        addCatalogProperty(owner, component.name(), declaration.qualifiedName(), component.type());
                    }
                }
                case ZeronLibraryIndex.NewtypeExport declaration -> {
                    final var owner = internal(declaration.qualifiedName());
                    addCatalogClass(owner, declaration.qualifiedName());
                    addMethod(owner, "<init>", null, declaration.qualifiedName(), null);
                }
                case ZeronLibraryIndex.FunctionExport function -> {
                    final var simple = simpleName(function.qualifiedName());
                    addMethod(
                            internal(function.jvmOwner()),
                            simple,
                            null,
                            function.qualifiedName(),
                            TypeFormatter.format(function.signature()));
                    addMethod(
                            internal(function.jvmOwner()),
                            function.qualifiedName(),
                            null,
                            function.qualifiedName(),
                            TypeFormatter.format(function.signature()));
                }
                case ZeronLibraryIndex.ExtensionExport extension -> {
                    final var simple = simpleName(extension.qualifiedName());
                    final var owner = internal(extension.jvmOwner());
                    addMethod(
                            owner,
                            simple,
                            null,
                            extension.qualifiedName(),
                            TypeFormatter.format(extension.signature()));
                    if (extension.property()) {
                        addMethod(owner, "$zeron$get$" + simple, null, extension.qualifiedName(), null);
                    }
                }
                case ZeronLibraryIndex.ValueExport value -> {
                    final var simple = simpleName(value.qualifiedName());
                    final var owner = internal(value.jvmOwner());
                    addCatalogField(owner, simple, value.qualifiedName(), TypeFormatter.format(value.type()));
                    addMethod(
                            owner,
                            "$zeron$get$" + simple,
                            null,
                            value.qualifiedName(),
                            TypeFormatter.format(value.type()));
                }
                case ZeronLibraryIndex.WitnessExport witness -> {
                    for (final var method : witness.methods()) {
                        addMethod(
                                internal(method.helperJvmOwner()),
                                method.helperName(),
                                null,
                                witness.qualifiedName(),
                                TypeFormatter.format(method.helperType()));
                        addMethod(
                                internal(method.helperJvmOwner()),
                                simpleName(method.helperQualifiedName()),
                                null,
                                witness.qualifiedName(),
                                TypeFormatter.format(method.helperType()));
                    }
                }
                default -> {}
            }
        }
    }

    private void addProperty(
            final String owner,
            final String name,
            final Span span,
            final String declaration,
            final TypeDescriptor type) {
        final var sourceType = type == null ? null : TypeFormatter.format(type);
        addField(owner, "$zeron$property$" + name, span, declaration + "." + name, type);
        addMethod(owner, "$zeron$get$" + name, span, declaration + "." + name, sourceType);
        addMethod(owner, "$zeron$set$" + name, span, declaration + "." + name, sourceType);
        addField(owner, name, span, declaration + "." + name, type);
        addGlobalField("$zeron$get$" + name, span, declaration + "." + name, sourceType);
        addGlobalField("$zeron$property$" + name, span, declaration + "." + name, sourceType);
    }

    private void addCatalogProperty(
            final String owner, final String name, final String declaration, final TypeDescriptor type) {
        final var sourceType = TypeFormatter.format(type);
        addCatalogField(owner, "$zeron$property$" + name, declaration + "." + name, sourceType);
        addMethod(owner, "$zeron$get$" + name, null, declaration + "." + name, sourceType);
        addMethod(owner, "$zeron$set$" + name, null, declaration + "." + name, sourceType);
        addCatalogField(owner, name, declaration + "." + name, sourceType);
    }

    private void addClass(final String owner, final Span span, final String declaration, final String sourceType) {
        classMappings.putIfAbsent(normalize(owner), new Resolved(span, declaration, sourceType));
    }

    private void addCatalogClass(final String owner, final String declaration) {
        classMappings.putIfAbsent(normalize(owner), new Resolved(null, declaration, null));
        hasCatalog = true;
    }

    private void addField(
            final String owner,
            final String name,
            final Span span,
            final String declaration,
            final TypeDescriptor type) {
        final var sourceType = type == null ? null : TypeFormatter.format(type);
        putField(fieldKey(normalize(owner), name), new Resolved(span, declaration + "." + name, sourceType));
    }

    private void addCatalogField(
            final String owner, final String name, final String declaration, final String sourceType) {
        putField(fieldKey(normalize(owner), name), new Resolved(null, declaration, sourceType));
    }

    private void addGlobalField(final String name, final Span span, final String declaration, final String sourceType) {
        final var key = normalize(name);
        final var existing = globalFields.get(key);
        final var candidate = new Resolved(span, declaration, sourceType);
        if (existing == null) {
            globalFields.put(key, candidate);
        } else if (!sameResolved(existing, candidate)) {
            ambiguousGlobalFields.add(key);
        }
    }

    private void addMethod(
            final String owner, final String name, final Span span, final String declaration, final String sourceType) {
        putMethod(methodKey(normalize(owner), name), new Resolved(span, declaration, sourceType));
    }

    private void addGlobalMethod(
            final String name, final Span span, final String declaration, final String sourceType) {
        final var key = normalize(name);
        final var existing = globalMethods.get(key);
        final var candidate = new Resolved(span, declaration, sourceType);
        if (existing == null) {
            globalMethods.put(key, candidate);
        } else if (!sameResolved(existing, candidate)) {
            ambiguousGlobalMethods.add(key);
        }
    }

    private void putField(final String key, final Resolved value) {
        final var existing = fieldMappings.get(key);
        if (existing != null && existing.span() == null && value.span() != null) {
            fieldMappings.put(key, value);
        } else {
            fieldMappings.putIfAbsent(key, value);
        }
    }

    private void putMethod(final String key, final Resolved value) {
        final var existing = methodMappings.get(key);
        if (existing != null && existing.span() == null && value.span() != null) {
            methodMappings.put(key, value);
        } else {
            methodMappings.putIfAbsent(key, value);
        }
    }

    private static boolean sameResolved(final Resolved left, final Resolved right) {
        return java.util.Objects.equals(left.declaration(), right.declaration())
                && java.util.Objects.equals(left.span(), right.span());
    }

    private String qualify(final ResolutionResult resolution, final Token name) {
        final var simple = name.lexeme();
        if (simple.contains(".")) return simple;
        final var ownerPackage = resolution.typePackages().getOrDefault(simple, resolution.packageName());
        return qualify(ownerPackage, simple);
    }

    private static String qualify(final String packageName, final String simple) {
        return packageName == null || packageName.isEmpty() || simple.contains(".")
                ? simple
                : packageName + "." + simple;
    }

    private static String safeJvmName(
            final ResolutionResult resolution,
            final String owner,
            final String sourceName,
            final FunctionDescriptor descriptor) {
        try {
            return ReceiverVariants.jvmName(resolution, owner, sourceName, descriptor.receiverContext());
        } catch (final RuntimeException ignored) {
            return sourceName;
        }
    }

    private static Span tokenSpan(final Token token) {
        if (token == null || token.span() == null) return null;
        final com.maruseron.zeron.diagnostic.SourceSpan span = token.span();
        final SourcePosition start = span.start();
        final SourcePosition end = span.end();
        final var path = span.sourcePath();
        if (path == null) return null;
        final var sourceUri = path.replace('\\', '/');
        return new Span(
                sourceUri,
                start.line(),
                start.column() == null ? 0 : start.column(),
                start.offset() == null ? 0 : start.offset(),
                end.line(),
                end.column() == null ? 0 : end.column(),
                end.offset() == null ? 0 : end.offset());
    }

    private static String simpleName(final String qualifiedName) {
        final var separator = qualifiedName.lastIndexOf('.');
        return separator < 0 ? qualifiedName : qualifiedName.substring(separator + 1);
    }

    private static String internal(final String name) {
        return normalize(name);
    }

    private static String normalize(final String name) {
        return name == null ? "" : name.replace('.', '/');
    }

    private static String fieldKey(final String owner, final String name) {
        return owner + "#field#" + name;
    }

    private static String methodKey(final String owner, final String name) {
        return owner + "#method#" + name;
    }

    private static Optional<Path> findManifest(final Path target) {
        final var absolute = target.toAbsolutePath().normalize();
        var directory = Files.isDirectory(absolute) ? absolute : absolute.getParent();
        while (directory != null) {
            final var candidate = directory.resolve("zeron.toml");
            if (Files.isRegularFile(candidate)) return Optional.of(candidate);
            directory = directory.getParent();
        }
        var cwd = Path.of("").toAbsolutePath().normalize();
        while (cwd != null) {
            final var candidate = cwd.resolve("zeron.toml");
            if (Files.isRegularFile(candidate)) return Optional.of(candidate);
            cwd = cwd.getParent();
        }
        return Optional.empty();
    }
}

package com.maruseron.zeron.lsp;

import com.maruseron.zeron.analize.ResolutionResult;
import com.maruseron.zeron.api.PublicMemberCatalog;
import com.maruseron.zeron.ast.CompilationUnit;
import com.maruseron.zeron.ast.Expr;
import com.maruseron.zeron.ast.ImportDeclaration;
import com.maruseron.zeron.ast.NamespaceMembers;
import com.maruseron.zeron.ast.Parser;
import com.maruseron.zeron.ast.StandardLibrary;
import com.maruseron.zeron.ast.Stmt;
import com.maruseron.zeron.domain.AppliedConstructorDescriptor;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.BuiltinTypes;
import com.maruseron.zeron.domain.EffectRowDescriptor;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.JavaClassPath;
import com.maruseron.zeron.domain.JavaTypeMapping;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.TypeConstructorDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeFormatter;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeProjectionDescriptor;
import com.maruseron.zeron.domain.TypeSubstitution;
import com.maruseron.zeron.domain.ZeronLibraryIndex;
import com.maruseron.zeron.project.ProjectAnalysisWorkspace;
import com.maruseron.zeron.scan.Scanner;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionItemKind;
import org.eclipse.lsp4j.CompletionList;
import org.eclipse.lsp4j.DefinitionParams;
import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.HoverParams;
import org.eclipse.lsp4j.Location;
import org.eclipse.lsp4j.MarkupContent;
import org.eclipse.lsp4j.MarkupKind;
import org.eclipse.lsp4j.ParameterInformation;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.SignatureHelp;
import org.eclipse.lsp4j.SignatureHelpParams;
import org.eclipse.lsp4j.SignatureInformation;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.jsonrpc.messages.Either;

import java.lang.constant.ClassDesc;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

final class LspFeatures {
    private static final int TYPE_HOVER_CHARACTER_LIMIT = 180;
    private static final int SIGNATURE_HOVER_LINE_LIMIT = 100;
    private static final Pattern QUALIFIED_TYPE_NAME =
            Pattern.compile("(?<![A-Za-z0-9_$])(?:[a-z_][A-Za-z0-9_$]*\\.)+([A-Z][A-Za-z0-9_$]*)");
    private static final List<String> KEYWORDS = List.of(
            "as",
            "and",
            "break",
            "case",
            "class",
            "contract",
            "constructor",
            "continue",
            "default",
            "else",
            "effect",
            "extension",
            "external",
            "false",
            "fn",
            "for",
            "handle",
            "if",
            "implement",
            "import",
            "in",
            "is",
            "let",
            "loop",
            "match",
            "mut",
            "namespace",
            "newtype",
            "not",
            "null",
            "object",
            "or",
            "package",
            "pattern",
            "predicate",
            "property",
            "public",
            "perform",
            "performs",
            "responds",
            "return",
            "sealed",
            "scoped",
            "once",
            "borrow",
            "super",
            "this",
            "throw",
            "true",
            "try",
            "type",
            "unsafe",
            "using",
            "var",
            "while",
            "witness");

    private LspFeatures() {}

    static CompletionList completion(
            final ProjectAnalysisWorkspace.Snapshot snapshot, final Path path, final Position position) {
        final var text = snapshot.sourceText().get(path);
        final var tokens = snapshot.tokens().get(path);
        if (text == null || tokens == null) return new CompletionList(false, List.of());
        final var offset = DocumentCoordinates.offsetAt(text, position);
        if (insideComment(tokens, offset)) return new CompletionList(false, List.of());
        final var prefix = identifierPrefix(text, offset);
        final var prefixStart = offset - prefix.length();
        final var beforeCursor = tokens.stream()
                .filter(token -> token.span().end().offset() != null
                        && token.span().end().offset() <= prefixStart
                        && token.type() != TokenType.EOF)
                .toList();
        final var symbols = new SymbolIndex(snapshot, path);
        final var completionResolution = snapshot.resolution().orElse(null);
        if (!beforeCursor.isEmpty() && beforeCursor.getLast().type() == TokenType.AT) {
            final var annotations = symbols.visibleAnnotations(path).stream()
                    .filter(symbol -> symbol.name().startsWith(prefix))
                    .map(symbol -> completionItem(symbol, completionResolution))
                    .toList();
            return new CompletionList(false, annotations);
        }
        final var importItems = extensionImportMembers(snapshot, path, beforeCursor, prefix, symbols);
        if (importItems != null) return new CompletionList(false, importItems);
        final var items = receiverMembers(snapshot, path, beforeCursor, prefix, symbols);
        if (items != null) return new CompletionList(false, items);
        if (!beforeCursor.isEmpty() && beforeCursor.getLast().type() == TokenType.DOT) {
            return new CompletionList(false, List.of());
        }

        final var unique = new LinkedHashMap<String, CompletionItem>();
        for (final var item : symbols.lexicalCompletions(path, tokens, offset, prefix)) {
            unique.putIfAbsent("lexical:" + item.getLabel(), item);
        }
        for (final var symbol : symbols.visibleSymbols(path)) {
            if (!symbol.name().startsWith(prefix)) continue;
            unique.putIfAbsent(symbol.qualifiedName(), completionItem(symbol, completionResolution));
        }
        for (final var keyword : KEYWORDS) {
            if (keyword.startsWith(prefix)) {
                final var item = new CompletionItem(keyword);
                item.setKind(CompletionItemKind.Keyword);
                unique.putIfAbsent("keyword:" + keyword, item);
            }
        }
        if ("where".startsWith(prefix) && afterRefinableType(beforeCursor)) {
            final var item = new CompletionItem("where");
            item.setKind(CompletionItemKind.Keyword);
            item.setDetail("Value refinement clause");
            item.setSortText("0where");
            unique.putIfAbsent("contextual:where", item);
        }
        for (final var type : BuiltinTypes.COMPLETION_CANDIDATES) {
            if (type.startsWith(prefix)) {
                final var item = new CompletionItem(type);
                item.setKind(CompletionItemKind.Class);
                unique.putIfAbsent("builtin:" + type, item);
            }
        }
        return new CompletionList(false, List.copyOf(unique.values()));
    }

    private static List<CompletionItem> extensionImportMembers(
            final ProjectAnalysisWorkspace.Snapshot snapshot,
            final Path path,
            final List<Token> beforeCursor,
            final String prefix,
            final SymbolIndex symbols) {
        var importIndex = -1;
        for (var index = beforeCursor.size() - 1; index >= 0; index--) {
            final var type = beforeCursor.get(index).type();
            if (type == TokenType.SEMICOLON) break;
            if (type == TokenType.IMPORT) {
                importIndex = index;
                break;
            }
        }
        if (importIndex < 0 || beforeCursor.getLast().type() != TokenType.DOT) return null;

        final var qualifiedNamespace = new StringBuilder();
        var expectIdentifier = true;
        for (var index = importIndex + 1; index < beforeCursor.size(); index++) {
            final var token = beforeCursor.get(index);
            if (expectIdentifier && token.type() == TokenType.IDENTIFIER) {
                if (!qualifiedNamespace.isEmpty()) qualifiedNamespace.append('.');
                qualifiedNamespace.append(token.lexeme());
                expectIdentifier = false;
            } else if (!expectIdentifier && token.type() == TokenType.DOT) {
                expectIdentifier = true;
            } else {
                return null;
            }
        }
        if (qualifiedNamespace.isEmpty() || !expectIdentifier) return null;

        final var resolution = snapshot.resolution().orElse(null);
        final var unit = symbols.unitFor(path);
        if (resolution == null) return List.of();
        final var namespaceTarget = unit == null
                ? null
                : resolveNamespaceTarget(qualifiedNamespace.toString(), unit, snapshot.units(), resolution);
        final var packageTarget =
                isKnownPackage(qualifiedNamespace.toString(), snapshot) ? qualifiedNamespace.toString() : null;
        final var items = new LinkedHashMap<String, CompletionItem>();
        if (namespaceTarget != null || packageTarget != null) {
            final var wildcard = new CompletionItem("*");
            wildcard.setKind(CompletionItemKind.Keyword);
            wildcard.setInsertText("*");
            items.put("*", wildcard);
        }
        if (namespaceTarget != null) {
            final var separator = namespaceTarget.lastIndexOf('.');
            final var packageName = separator < 0 ? "" : namespaceTarget.substring(0, separator);
            final var memberNamespace = separator < 0 ? namespaceTarget : namespaceTarget.substring(separator + 1);
            for (final var candidates : symbols.byName.values()) {
                for (final var symbol : candidates) {
                    if ((symbol.isPublic() || symbol.packageName().equals(unit.packageName()))
                            && symbol.packageName().equals(packageName)
                            && Objects.equals(symbol.namespaceName(), memberNamespace)
                            && symbol.kind() != CompletionItemKind.Method
                            && symbol.kind() != CompletionItemKind.Property
                            && symbol.kind() != CompletionItemKind.Constructor
                            && symbol.name().startsWith(prefix)) {
                        items.putIfAbsent(symbol.qualifiedName(), completionItem(symbol, resolution));
                    }
                }
            }
        } else if (packageTarget != null) {
            for (final var candidates : symbols.byName.values()) {
                for (final var symbol : candidates) {
                    if (!symbol.isPublic()
                            || !symbol.packageName().equals(packageTarget)
                            || symbol.namespaceName() != null
                            || symbol.kind() == CompletionItemKind.Method
                            || symbol.kind() == CompletionItemKind.Property
                            || symbol.kind() == CompletionItemKind.Constructor
                            || !symbol.name().startsWith(prefix)) continue;
                    items.putIfAbsent(symbol.qualifiedName(), completionItem(symbol, resolution));
                }
            }
        }
        for (final var extension : resolution.extensions()) {
            final var qualifiedName = resolution.functionNamesByDeclaration().get(extension.name());
            final var separator = qualifiedName == null ? -1 : qualifiedName.lastIndexOf('.');
            final var extensionNamespace = separator < 0 ? null : qualifiedName.substring(0, separator);
            final var namespaceSeparator = namespaceTarget == null ? -1 : namespaceTarget.lastIndexOf('.');
            final var namespacePackage = namespaceSeparator < 0 ? "" : namespaceTarget.substring(0, namespaceSeparator);
            final var namespaceMatch = namespaceTarget != null && namespaceTarget.equals(extensionNamespace);
            final var packageMatch = namespaceTarget == null
                    && packageTarget != null
                    && extensionNamespace != null
                    && extensionNamespace.startsWith(packageTarget + ".");
            if ((!namespaceMatch && !packageMatch)
                    || !extension.isPublic()
                            && (!namespaceMatch || unit == null || !namespacePackage.equals(unit.packageName()))
                    || !extension.name().lexeme().startsWith(prefix)) continue;
            if (items.containsKey(extension.name().lexeme())) continue;
            if (extension.property()) {
                final var item = new CompletionItem(extension.name().lexeme());
                item.setDetail(TypeFormatter.format(extension.typeDescriptor().returnType()));
                item.setKind(CompletionItemKind.Property);
                item.setInsertText(extension.name().lexeme());
                item.setSortText("1" + extension.name().lexeme());
                items.putIfAbsent(qualifiedName, item);
                continue;
            }
            final var methodType = extension.typeDescriptor();
            final var parameters = methodType.parameters().isEmpty()
                    ? List.<TypeDescriptor>of()
                    : methodType.parameters().subList(1, methodType.parameters().size());
            final var visibleType = TypeDescriptor.functionWithEffectsOf(
                    methodType.name(),
                    methodType.returnType(),
                    parameters,
                    methodType.typeParameters(),
                    methodType.raisedEffects());
            final var parameterNames =
                    extension.parameters().stream().skip(1).map(Token::lexeme).toList();
            final var item = new CompletionItem(callableLabel(extension.name().lexeme(), visibleType, parameterNames));
            item.setInsertText(extension.name().lexeme());
            item.setDetail(TypeFormatter.format(visibleType.returnType()));
            item.setKind(CompletionItemKind.Method);
            item.setSortText("1" + extension.name().lexeme());
            items.putIfAbsent(
                    qualifiedName == null
                            ? "extension:" + extension.receiverType().name() + "."
                                    + extension.name().lexeme()
                            : qualifiedName,
                    item);
        }
        return List.copyOf(items.values());
    }

    private static List<CompletionItem> receiverMembers(
            final ProjectAnalysisWorkspace.Snapshot snapshot,
            final Path path,
            final List<Token> beforeCursor,
            final String prefix,
            final SymbolIndex symbols) {
        if (beforeCursor.size() < 2 || beforeCursor.getLast().type() != TokenType.DOT) return null;
        final var receiver = beforeCursor.get(beforeCursor.size() - 2);
        final var resolution = snapshot.resolution().orElse(null);
        final var catalog = snapshot.memberCatalog().orElse(null);
        final var type = resolution == null ? null : receiverType(beforeCursor, resolution);
        if (type == null && receiver.type() == TokenType.IDENTIFIER) {
            final var sourceType = symbols.sourceTypeOfValue(path, beforeCursor, receiver);
            if (sourceType != null) return sourceTypeMembers(snapshot, path, sourceType, symbols, prefix);
            final var continuation = continuationCaseArgumentType(snapshot, beforeCursor);
            if (continuation != null) return runtimeContMemberCompletions(continuation, prefix);
        }
        if (resolution == null || catalog == null) return List.of();
        if (type == null) {
            final var typeToken = typeReceiverToken(beforeCursor);
            final var sourceType = typeToken == null ? null : symbols.sourceType(path, typeToken.lexeme());
            if (sourceType instanceof Stmt.ExternalClass externalClass) {
                final var items = new LinkedHashMap<String, CompletionItem>();
                for (final var item : externalClassCompletion(externalClass, true, prefix)) {
                    items.putIfAbsent(item.getLabel(), item);
                }
                if (receiver.type() == TokenType.IDENTIFIER) {
                    for (final var symbol : symbols.namespaceMembers(path, receiver.lexeme())) {
                        if (symbol.name().startsWith(prefix)) {
                            items.putIfAbsent(symbol.qualifiedName(), completionItem(symbol, resolution));
                        }
                    }
                }
                return List.copyOf(items.values());
            }
            if (sourceType != null) {
                final var items = new LinkedHashMap<String, CompletionItem>();
                for (final var item : sourceTypeConstructors(sourceType)) {
                    if (item.getLabel().startsWith(prefix)) items.putIfAbsent(item.getLabel(), item);
                }
                if (receiver.type() == TokenType.IDENTIFIER) {
                    for (final var symbol : symbols.namespaceMembers(path, receiver.lexeme())) {
                        if (symbol.name().startsWith(prefix)) {
                            items.putIfAbsent(symbol.qualifiedName(), completionItem(symbol, resolution));
                        }
                    }
                }
                return List.copyOf(items.values());
            }
            final var javaClass =
                    typeToken == null ? null : javaClassForTypeToken(snapshot, path, symbols, beforeCursor, typeToken);
            if (javaClass != null) return javaMemberCompletion(snapshot, javaClass, true, prefix);
            final var typeSymbol = typeToken == null ? null : symbols.resolve(path, typeToken);
            if (typeSymbol != null && typeSymbol.kind() == CompletionItemKind.Class) {
                final var view = catalog.findType(typeSymbol.qualifiedName()).orElse(null);
                if (view != null) {
                    return view.directMembers().stream()
                            .filter(member -> member.kind() == PublicMemberCatalog.MemberKind.CONSTRUCTOR)
                            .filter(member -> member.name().startsWith(prefix))
                            .map(LspFeatures::memberCompletionItem)
                            .toList();
                }
            }
        }
        if (type == null && receiver.type() == TokenType.IDENTIFIER) {
            return symbols.namespaceMembers(path, receiver.lexeme()).stream()
                    .filter(symbol -> symbol.name().startsWith(prefix))
                    .map(symbol -> completionItem(symbol, resolution))
                    .toList();
        }
        if (type == null) return List.of();
        final var generic = unwrap(type);
        final var javaTypeName = switch (generic) {
            case GenericDescriptor applied -> applied.baseType().name();
            case NominalDescriptor nominal -> nominal.name();
            default -> null;
        };
        final var javaClass = findJavaClass(snapshot, javaTypeName);
        if (javaClass != null) {
            return javaMemberCompletion(snapshot, javaClass, false, prefix);
        }
        final var sourceTypeName = switch (generic) {
            case GenericDescriptor applied -> applied.baseType().name();
            case NominalDescriptor nominal -> nominal.name();
            default -> null;
        };
        final var sourceType = sourceTypeName == null ? null : symbols.sourceType(path, sourceTypeName);
        if (sourceType != null) {
            return sourceTypeMembers(snapshot, path, sourceType, symbols, prefix);
        }
        if (generic instanceof GenericDescriptor cont && cont.baseType().name().equals("zeron.runtime.Cont")) {
            return runtimeContMemberCompletions(cont, prefix);
        }
        final String typeName;
        final List<PublicMemberCatalog.TypeRef> arguments;
        if (generic instanceof GenericDescriptor applied) {
            typeName = qualifiedTypeName(resolution, applied.baseType().name(), symbols.packageFor(path));
            arguments =
                    applied.typeParameters().stream().map(LspFeatures::typeRef).toList();
        } else if (generic instanceof NominalDescriptor nominal) {
            typeName = qualifiedTypeName(resolution, nominal.name(), symbols.packageFor(path));
            arguments = List.of();
        } else {
            return List.of();
        }
        final var view = catalog.findType(typeName, arguments).orElse(null);
        if (view == null) return List.of();
        final var unit = symbols.unitFor(path);
        final var items = new LinkedHashMap<String, CompletionItem>();
        for (final var member : concat(view.directMembers(), view.contractMembers(), view.extensions())) {
            if (member.kind() == PublicMemberCatalog.MemberKind.CONSTRUCTOR
                    || !member.name().startsWith(prefix)
                    || !extensionIsActive(member, unit, resolution)) continue;
            final var item = memberCompletionItem(member);
            final var visibleName = extensionName(member, unit);
            item.setLabel(
                    member.kind() == PublicMemberCatalog.MemberKind.PROPERTY
                            ? visibleName
                            : visibleName
                                    + item.getLabel().substring(member.name().length()));
            item.setInsertText(visibleName);
            item.setSortText(
                    member.origin() == PublicMemberCatalog.MemberOrigin.EXTENSION
                            ? "2" + member.name()
                            : "1" + member.name());
            items.putIfAbsent(member.declarationId(), item);
        }
        return List.copyOf(items.values());
    }

    private static List<CompletionItem> sourceTypeMembers(
            final ProjectAnalysisWorkspace.Snapshot snapshot,
            final Path path,
            final Stmt declaration,
            final SymbolIndex symbols,
            final String prefix) {
        final var unit = symbols.unitFor(path);
        final var items = new LinkedHashMap<String, CompletionItem>();
        if (declaration instanceof Stmt.ClassDecl classDecl) {
            classDecl.methods().stream()
                    .filter(Stmt.Method::isPublic)
                    .filter(method -> method.name().lexeme().startsWith(prefix))
                    .forEach(method -> items.putIfAbsent(
                            method.name().lexeme(),
                            completionItemForMethod(
                                    method.name().lexeme(), method.typeDescriptor(), method.parameters())));
            classDecl.properties().stream()
                    .filter(Stmt.Property::isPublic)
                    .filter(property -> property.name().lexeme().startsWith(prefix))
                    .forEach(property -> {
                        final var item = new CompletionItem(property.name().lexeme());
                        item.setDetail(TypeFormatter.format(property.type()));
                        item.setKind(CompletionItemKind.Property);
                        items.putIfAbsent(property.name().lexeme(), item);
                    });
            classDecl.patterns().stream()
                    .filter(Stmt.Pattern::isPublic)
                    .filter(pattern -> pattern.name().lexeme().startsWith(prefix))
                    .forEach(pattern -> {
                        final var item = new CompletionItem(pattern.name().lexeme() + "(...)");
                        item.setInsertText(pattern.name().lexeme() + "(");
                        item.setKind(CompletionItemKind.Method);
                        items.putIfAbsent(pattern.name().lexeme(), item);
                    });
        }
        final var resolution = snapshot.resolution().orElse(null);
        if (resolution == null) return List.copyOf(items.values());
        for (final var extension : resolution.extensions()) {
            if (!extension.name().lexeme().startsWith(prefix) || !extensionIsActive(extension, path, unit, symbols))
                continue;
            if (!sameTypeName(extension.receiverType(), SymbolIndex.typeName(declaration))) continue;
            final var descriptor = extension.typeDescriptor();
            final var parameters = descriptor.parameters().isEmpty()
                    ? List.<TypeDescriptor>of()
                    : descriptor.parameters().subList(1, descriptor.parameters().size());
            final var visibleType = TypeDescriptor.functionWithEffectsOf(
                    descriptor.name(),
                    descriptor.returnType(),
                    parameters,
                    descriptor.typeParameters(),
                    descriptor.raisedEffects());
            final var visibleParameterNames = extension.parameters().isEmpty()
                    ? List.<Token>of()
                    : extension.parameters().subList(1, extension.parameters().size());
            final var item = extension.property()
                    ? new CompletionItem(extension.name().lexeme())
                    : completionItemForMethod(extension.name().lexeme(), visibleType, visibleParameterNames);
            if (extension.property()) {
                item.setKind(CompletionItemKind.Property);
                item.setDetail(TypeFormatter.format(extension.typeDescriptor().returnType()));
            }
            item.setSortText("2" + extension.name().lexeme());
            items.putIfAbsent(extension.name().lexeme(), item);
        }
        return List.copyOf(items.values());
    }

    private static boolean extensionIsActive(
            final Stmt.ExtensionMethod extension,
            final Path path,
            final CompilationUnit unit,
            final SymbolIndex symbols) {
        final var declarationPath = extension.name().span().sourcePath() == null
                ? null
                : symbols.snapshot
                        .filesByCompilerPath()
                        .get(extension.name().span().sourcePath());
        if (Objects.equals(declarationPath, path)) return true;
        if (unit == null) return false;
        final var resolution = symbols.snapshot.resolution().orElse(null);
        final var qualifiedName = resolution == null
                ? null
                : resolution.functionNamesByDeclaration().get(extension.name());
        if (qualifiedName == null) return false;
        final var separator = qualifiedName.lastIndexOf('.');
        final var namespace = separator < 0 ? "" : qualifiedName.substring(0, separator);
        return unit.imports().stream().anyMatch(imported -> {
            if (!imported.onDemand()) return qualifiedName.equals(imported.qualifiedName());
            final var namespaceTarget =
                    resolveNamespaceTarget(imported.qualifiedName(), unit, symbols.snapshot.units(), resolution);
            final var packageSeparator = namespace.lastIndexOf('.');
            final var extensionPackage = packageSeparator < 0 ? "" : namespace.substring(0, packageSeparator);
            return namespaceTarget != null
                    ? namespace.equals(namespaceTarget) && extension.isPublic()
                    : extensionPackage.equals(imported.qualifiedName());
        });
    }

    private static boolean extensionIsActive(
            final PublicMemberCatalog.Member member, final CompilationUnit unit, final ResolutionResult resolution) {
        if (member.origin() != PublicMemberCatalog.MemberOrigin.EXTENSION) return true;
        if (unit == null || member.activationImport() == null) return false;
        return unit.imports().stream().anyMatch(imported -> {
            if (!imported.onDemand()) return member.activationImport().equals(imported.qualifiedName());
            final var separator = member.activationImport().lastIndexOf('.');
            final var namespace = separator < 0 ? "" : member.activationImport().substring(0, separator);
            final var namespaceTarget = resolveNamespaceTarget(imported.qualifiedName(), unit, List.of(), resolution);
            if (namespaceTarget != null) return namespace.equals(namespaceTarget);
            final var packageSeparator = namespace.lastIndexOf('.');
            final var extensionPackage = packageSeparator < 0 ? "" : namespace.substring(0, packageSeparator);
            return extensionPackage.equals(imported.qualifiedName());
        });
    }

    private static String resolveNamespaceTarget(
            final String target,
            final CompilationUnit unit,
            final List<CompilationUnit> units,
            final ResolutionResult resolution) {
        final Set<String> namespaces = new LinkedHashSet<>();
        for (final var candidate : units) {
            for (final var member : NamespaceMembers.flatten(candidate.declarations())) {
                if (member.namespaceName() != null) {
                    namespaces.add(
                            candidate.packageName().isEmpty()
                                    ? member.namespaceName()
                                    : candidate.packageName() + "." + member.namespaceName());
                }
            }
        }
        if (resolution != null) {
            for (final var extension : resolution.extensions()) {
                final var qualifiedName =
                        resolution.functionNamesByDeclaration().get(extension.name());
                if (qualifiedName != null) {
                    final var separator = qualifiedName.lastIndexOf('.');
                    if (separator > 0) namespaces.add(qualifiedName.substring(0, separator));
                }
            }
        }
        if (namespaces.contains(target)) return target;
        final var localNamespace = unit.packageName().isEmpty() ? target : unit.packageName() + "." + target;
        return namespaces.contains(localNamespace) ? localNamespace : null;
    }

    private static boolean isKnownPackage(final String name, final ProjectAnalysisWorkspace.Snapshot snapshot) {
        if (snapshot.units().stream().anyMatch(unit -> unit.packageName().equals(name))) return true;
        final var catalog = snapshot.memberCatalog().orElse(null);
        if (catalog != null
                && catalog.typeNames().stream().anyMatch(typeName -> {
                    final var separator = typeName.lastIndexOf('.');
                    return separator > 0 && typeName.substring(0, separator).equals(name);
                })) return true;
        return snapshot.libraryDocumentation().keySet().stream().anyMatch(documentation -> {
            if (!documentation.startsWith(name + ".")) return false;
            return documentation.indexOf('.', name.length() + 1) < 0;
        });
    }

    private static boolean sameTypeName(final TypeDescriptor receiverType, final String typeName) {
        final var receiver = unwrap(receiverType);
        final var baseName = receiver instanceof GenericDescriptor generic
                ? generic.baseType().name()
                : receiver.name();
        final var receiverSimpleName = baseName.substring(baseName.lastIndexOf('.') + 1);
        return receiverSimpleName.equals(typeName);
    }

    /// Recovers `Cont<R, T>` for an incomplete member access (`k.`) inside a handler or match
    /// effect arm. The parser drops a declaration that contains an unfinished member name, so the
    /// tokens still carry the case while resolution has no receiver type for the case binding.
    private static GenericDescriptor continuationCaseArgumentType(
            final ProjectAnalysisWorkspace.Snapshot snapshot, final List<Token> beforeCursor) {
        if (beforeCursor.size() < 4 || beforeCursor.getLast().type() != TokenType.DOT) return null;
        final var receiver = beforeCursor.get(beforeCursor.size() - 2);
        if (receiver.type() != TokenType.IDENTIFIER) return null;
        final var receiverIndex = beforeCursor.size() - 2;
        for (var caseIndex = receiverIndex - 1; caseIndex >= 0; caseIndex--) {
            if (beforeCursor.get(caseIndex).type() != TokenType.CASE) continue;
            final var arrow = caseArmArrow(beforeCursor, caseIndex, receiverIndex);
            if (arrow < 0 || arrow >= receiverIndex) continue;
            if (arrow < 2
                    || beforeCursor.get(arrow - 2).type() != TokenType.COMMA
                    || beforeCursor.get(arrow - 1).type() != TokenType.IDENTIFIER
                    || !beforeCursor.get(arrow - 1).lexeme().equals(receiver.lexeme())) continue;
            final var commaIndex = arrow - 2;
            final var isEffectMatchCase = caseIndex + 1 < commaIndex
                    && beforeCursor.get(caseIndex + 1).type() == TokenType.PERFORMS;
            final var effectStart = isEffectMatchCase ? caseIndex + 2 : caseIndex + 1;
            var response = effectResponseType(snapshot, beforeCursor, effectStart, commaIndex);
            if (response == null) response = TypeDescriptor.ofAny();
            TypeDescriptor protectedType;
            if (isEffectMatchCase) {
                final var matchIndex = enclosingMatchKeyword(beforeCursor, caseIndex);
                if (matchIndex < 0
                        || matchIndex + 1 >= caseIndex
                        || beforeCursor.get(matchIndex + 1).type() != TokenType.LEFT_PAREN) return null;
                final var close = matchingRightParen(beforeCursor, matchIndex + 1, caseIndex);
                if (close < 0) return null;
                protectedType = inferProtectedExpressionType(snapshot, beforeCursor, matchIndex + 2, close);
                if (protectedType == null) {
                    protectedType = enclosingFunctionReturnType(beforeCursor, matchIndex);
                }
            } else {
                final var withIndex = enclosingHandleWith(beforeCursor, caseIndex);
                if (withIndex < 0) return null;
                final var handleIndex = enclosingHandleKeyword(beforeCursor, withIndex);
                if (handleIndex < 0) return null;
                protectedType = inferProtectedExpressionType(snapshot, beforeCursor, handleIndex + 1, withIndex);
                if (protectedType == null) {
                    protectedType = enclosingFunctionReturnType(beforeCursor, handleIndex);
                }
            }
            if (protectedType == null) protectedType = TypeDescriptor.ofAny();
            return TypeDescriptor.genericOf(TypeDescriptor.ofName("zeron.runtime.Cont"), response, protectedType);
        }
        return null;
    }

    /// Finds the `match` keyword for a case directly inside a match body. The unmatched `{` before
    /// the case belongs to the match, and its scrutinee is the parenthesized expression before it.
    private static int enclosingMatchKeyword(final List<Token> tokens, final int caseIndex) {
        var brace = 0;
        for (var index = caseIndex - 1; index >= 0; index--) {
            final var type = tokens.get(index).type();
            if (type == TokenType.RIGHT_BRACE) {
                brace++;
                continue;
            }
            if (type != TokenType.LEFT_BRACE) continue;
            if (brace > 0) {
                brace--;
                continue;
            }
            if (index == 0 || tokens.get(index - 1).type() != TokenType.RIGHT_PAREN) return -1;
            final var close = index - 1;
            var paren = 0;
            for (var cursor = close; cursor >= 0; cursor--) {
                final var tokenType = tokens.get(cursor).type();
                if (tokenType == TokenType.RIGHT_PAREN) paren++;
                else if (tokenType == TokenType.LEFT_PAREN) {
                    paren--;
                    if (paren == 0) {
                        return cursor > 0 && tokens.get(cursor - 1).type() == TokenType.MATCH ? cursor - 1 : -1;
                    }
                }
            }
            return -1;
        }
        return -1;
    }

    private static int caseArmArrow(final List<Token> tokens, final int caseIndex, final int receiverIndex) {
        var paren = 0;
        var bracket = 0;
        var brace = 0;
        for (var index = caseIndex + 1; index < receiverIndex; index++) {
            final var type = tokens.get(index).type();
            switch (type) {
                case LEFT_PAREN -> paren++;
                case RIGHT_PAREN -> {
                    if (paren > 0) paren--;
                }
                case LEFT_BRACKET -> bracket++;
                case RIGHT_BRACKET -> {
                    if (bracket > 0) bracket--;
                }
                case LEFT_BRACE -> brace++;
                case RIGHT_BRACE -> {
                    if (brace > 0) brace--;
                }
                case ARROW -> {
                    if (paren == 0 && bracket == 0 && brace == 0) return index;
                }
                default -> {}
            }
        }
        return -1;
    }

    private static int enclosingHandleWith(final List<Token> tokens, final int caseIndex) {
        for (var index = caseIndex - 1; index >= 0; index--) {
            final var token = tokens.get(index);
            if (token.type() == TokenType.IDENTIFIER && token.lexeme().equals("with")) {
                return index;
            }
        }
        return -1;
    }

    private static int enclosingHandleKeyword(final List<Token> tokens, final int withIndex) {
        var paren = 0;
        var bracket = 0;
        var brace = 0;
        for (var index = withIndex - 1; index >= 0; index--) {
            final var type = tokens.get(index).type();
            switch (type) {
                case RIGHT_PAREN -> paren++;
                case LEFT_PAREN -> {
                    if (paren == 0) return -1;
                    paren--;
                }
                case RIGHT_BRACKET -> bracket++;
                case LEFT_BRACKET -> {
                    if (bracket == 0) return -1;
                    bracket--;
                }
                case RIGHT_BRACE -> brace++;
                case LEFT_BRACE -> {
                    if (brace == 0) return -1;
                    brace--;
                }
                case HANDLE -> {
                    if (paren == 0 && bracket == 0 && brace == 0) return index;
                }
                case SEMICOLON -> {
                    if (paren == 0 && bracket == 0 && brace == 0) return -1;
                }
                default -> {}
            }
        }
        return -1;
    }

    private record ParsedSourceType(TypeDescriptor type, int nextIndex) {}

    private static ParsedSourceType parseSourceType(final List<Token> tokens, final int start, final int limit) {
        var index = start;
        while (index < limit && tokens.get(index).type() == TokenType.AMPERSAND) index++;
        if (index >= limit || tokens.get(index).type() != TokenType.IDENTIFIER) return null;
        final var name = new StringBuilder(tokens.get(index).lexeme());
        index++;
        while (index + 1 < limit
                && tokens.get(index).type() == TokenType.DOT
                && tokens.get(index + 1).type() == TokenType.IDENTIFIER) {
            name.append('.').append(tokens.get(index + 1).lexeme());
            index += 2;
        }
        TypeDescriptor type = TypeDescriptor.ofName(name.toString());
        if (index < limit && tokens.get(index).type() == TokenType.LESS) {
            index++;
            final var arguments = new ArrayList<TypeDescriptor>();
            while (true) {
                final var argument = parseSourceType(tokens, index, limit);
                if (argument == null) return null;
                arguments.add(argument.type());
                index = argument.nextIndex();
                if (index >= limit) return null;
                final var separator = tokens.get(index).type();
                if (separator == TokenType.COMMA) {
                    index++;
                    continue;
                }
                if (separator != TokenType.GREATER) return null;
                index++;
                break;
            }
            type = TypeDescriptor.genericOf(TypeDescriptor.ofName(name.toString()), arguments);
        }
        if (index < limit && tokens.get(index).type() == TokenType.HUH) {
            type = type.toNullable();
            index++;
        }
        return new ParsedSourceType(type, index);
    }

    private static TypeDescriptor effectResponseType(
            final ProjectAnalysisWorkspace.Snapshot snapshot,
            final List<Token> tokens,
            final int start,
            final int limit) {
        final var parsed = parseSourceType(tokens, start, limit);
        if (parsed == null) return null;
        final var effect = parsed.type();
        final var baseName = switch (effect) {
            case GenericDescriptor generic -> generic.baseType().name();
            case NominalDescriptor nominal -> nominal.name();
            default -> null;
        };
        if (baseName == null) return null;
        final var simpleName = baseName.substring(baseName.lastIndexOf('.') + 1);
        final var declaration = effectDeclaration(snapshot, simpleName);
        if (declaration == null || declaration.responseType() == null) return null;
        final var substitutions = new LinkedHashMap<TypeParameterDescriptor, TypeDescriptor>();
        if (effect instanceof GenericDescriptor generic) {
            final var parameters = declaration.typeParameters();
            final var arguments = generic.typeParameters();
            for (var index = 0; index < parameters.size() && index < arguments.size(); index++) {
                substitutions.put(parameters.get(index), arguments.get(index));
            }
        }
        return TypeSubstitution.substitute(declaration.responseType(), substitutions);
    }

    private static Stmt.ClassDecl effectDeclaration(
            final ProjectAnalysisWorkspace.Snapshot snapshot, final String simpleName) {
        for (final var unit : snapshot.units()) {
            for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                if (member.declaration() instanceof Stmt.ClassDecl declaration
                        && declaration.isEffect()
                        && simpleTypeName(declaration.name().lexeme()).equals(simpleName)) {
                    return declaration;
                }
            }
        }
        final var resolution = snapshot.resolution().orElse(null);
        if (resolution == null) return null;
        return resolution.classes().values().stream()
                .filter(declaration -> declaration.isEffect()
                        && simpleTypeName(declaration.name().lexeme()).equals(simpleName))
                .findFirst()
                .orElse(null);
    }

    private static TypeDescriptor inferProtectedExpressionType(
            final ProjectAnalysisWorkspace.Snapshot snapshot, final List<Token> tokens, int start, int limit) {
        while (start + 1 < limit
                && tokens.get(start).type() == TokenType.LEFT_PAREN
                && matchingRightParen(tokens, start, limit) == limit - 1) {
            start++;
            limit--;
        }
        if (start >= limit) return null;
        final var first = tokens.get(start);
        if (first.type() == TokenType.PERFORM) {
            return effectResponseType(snapshot, tokens, start + 1, limit);
        }
        if (first.type() == TokenType.IDENTIFIER) {
            final var functionName = first.lexeme();
            for (final var unit : snapshot.units()) {
                for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                    if (member.declaration() instanceof Stmt.Function function
                            && function.name().lexeme().equals(functionName)) {
                        return function.typeDescriptor().returnType();
                    }
                }
            }
            return null;
        }
        return switch (first.type()) {
            case INT -> TypeDescriptor.ofInt();
            case LONG -> TypeDescriptor.ofLong();
            case DOUBLE -> TypeDescriptor.ofFloat();
            case STRING -> TypeDescriptor.ofString();
            case CHAR -> TypeDescriptor.ofChar();
            case TRUE, FALSE -> TypeDescriptor.ofBoolean();
            default -> null;
        };
    }

    private static int matchingRightParen(final List<Token> tokens, final int open, final int limit) {
        var depth = 0;
        for (var index = open; index < limit; index++) {
            final var type = tokens.get(index).type();
            if (type == TokenType.LEFT_PAREN) depth++;
            else if (type == TokenType.RIGHT_PAREN) {
                depth--;
                if (depth == 0) return index;
            }
        }
        return -1;
    }

    private static TypeDescriptor enclosingFunctionReturnType(final List<Token> tokens, final int beforeIndex) {
        for (var index = beforeIndex; index >= 0; index--) {
            if (tokens.get(index).type() != TokenType.FN) continue;
            var cursor = index + 1;
            if (cursor >= tokens.size() || tokens.get(cursor).type() != TokenType.IDENTIFIER) continue;
            cursor++;
            if (cursor < tokens.size() && tokens.get(cursor).type() == TokenType.LESS) {
                var depth = 0;
                for (; cursor < tokens.size(); cursor++) {
                    final var type = tokens.get(cursor).type();
                    if (type == TokenType.LESS) depth++;
                    else if (type == TokenType.GREATER) {
                        depth--;
                        if (depth == 0) {
                            cursor++;
                            break;
                        }
                    }
                }
            }
            if (cursor >= tokens.size() || tokens.get(cursor).type() != TokenType.LEFT_PAREN) continue;
            var depth = 0;
            for (; cursor < tokens.size(); cursor++) {
                final var type = tokens.get(cursor).type();
                if (type == TokenType.LEFT_PAREN) depth++;
                else if (type == TokenType.RIGHT_PAREN) {
                    depth--;
                    if (depth == 0) {
                        cursor++;
                        break;
                    }
                }
            }
            if (cursor >= tokens.size() || tokens.get(cursor).type() != TokenType.COLON) continue;
            final var parsed = parseSourceType(tokens, cursor + 1, tokens.size());
            if (parsed != null) return parsed.type();
        }
        return null;
    }

    private static List<CompletionItem> runtimeContMemberCompletions(
            final GenericDescriptor cont, final String prefix) {
        if (cont.typeParameters().size() < 2) return List.of();
        final var response = TypeFormatter.format(cont.typeParameters().get(0));
        final var result = TypeFormatter.format(cont.typeParameters().get(1));
        final var items = new LinkedHashMap<String, CompletionItem>();
        if ("resume".startsWith(prefix)) {
            final var item = new CompletionItem("resume(value: " + response + ")");
            item.setInsertText("resume");
            item.setDetail(result);
            item.setKind(CompletionItemKind.Method);
            item.setSortText("1resume");
            items.put("resume", item);
        }
        if ("cancel".startsWith(prefix)) {
            final var item = new CompletionItem("cancel()");
            item.setInsertText("cancel");
            item.setDetail("Unit");
            item.setKind(CompletionItemKind.Method);
            item.setSortText("1cancel");
            items.put("cancel", item);
        }
        if ("isDone".startsWith(prefix)) {
            final var item = new CompletionItem("isDone()");
            item.setInsertText("isDone");
            item.setDetail("Boolean");
            item.setKind(CompletionItemKind.Method);
            item.setSortText("1isDone");
            items.put("isDone", item);
        }
        return List.copyOf(items.values());
    }

    private static CompletionItem completionItemForMethod(
            final String name, final FunctionDescriptor descriptor, final List<Token> parameterNames) {
        final var item = new CompletionItem(callableLabel(
                name, descriptor, parameterNames.stream().map(Token::lexeme).toList()));
        item.setInsertText(name);
        item.setDetail(TypeFormatter.format(descriptor.returnType()));
        item.setKind(CompletionItemKind.Method);
        return item;
    }

    private static String callableLabel(
            final String name, final FunctionDescriptor descriptor, final List<String> parameterNames) {
        final var parameters = new ArrayList<String>();
        for (var index = 0; index < descriptor.parameters().size(); index++) {
            final var parameter = descriptor.parameters().get(index);
            final var parameterName = index < parameterNames.size() ? parameterNames.get(index) + ": " : "";
            final var mode = descriptor.parameterMode(index);
            final var modePrefix = mode == com.maruseron.zeron.domain.ParameterMode.BORROW
                    ? "borrow " + (descriptor.isBorrowOnceParameter(index) ? "once " : "")
                    : mode == com.maruseron.zeron.domain.ParameterMode.ONCE ? "once " : "";
            parameters.add(parameterName
                    + modePrefix
                    + (descriptor.isScopedParameter(index) ? "scoped " : "")
                    + TypeFormatter.format(parameter));
        }
        return name + parameters.stream().collect(java.util.stream.Collectors.joining(", ", "(", ")"));
    }

    private static List<CompletionItem> sourceTypeConstructors(final Stmt declaration) {
        if (declaration instanceof Stmt.SumDecl sum) {
            final var resultType = sum.typeParameters().isEmpty()
                    ? TypeDescriptor.ofName(sum.name().lexeme())
                    : TypeDescriptor.genericOf(
                            TypeDescriptor.ofName(sum.name().lexeme()),
                            sum.typeParameters().stream()
                                    .map(parameter -> (TypeDescriptor) parameter)
                                    .toList());
            return sum.cases().stream()
                    .map(sumCase -> {
                        final var parameters = sumCase.payloads().stream()
                                .map(payload -> payload.name().lexeme() + ": " + TypeFormatter.format(payload.type()))
                                .collect(java.util.stream.Collectors.joining(", ", "(", ")"));
                        final var caseParameters = sumCase.typeParameters().isEmpty()
                                ? ""
                                : sumCase.typeParameters().stream()
                                        .map(TypeParameterDescriptor::name)
                                        .collect(java.util.stream.Collectors.joining(", ", "<", ">"));
                        return constructorCompletion(
                                sumCase.name().lexeme() + caseParameters + parameters,
                                TypeFormatter.format(new ReferenceDescriptor(resultType)));
                    })
                    .toList();
        }
        if (declaration instanceof Stmt.ClassDecl classDecl) {
            final var ownerType = classDecl.typeParameters().isEmpty()
                    ? TypeDescriptor.ofName(classDecl.name().lexeme())
                    : TypeDescriptor.genericOf(
                            TypeDescriptor.ofName(classDecl.name().lexeme()),
                            classDecl.typeParameters().stream()
                                    .map(parameter -> (TypeDescriptor) parameter)
                                    .toList());
            final var constructors = new ArrayList<CompletionItem>();
            if (classDecl.constructor().isPublic()) {
                final var parameters = canonicalConstructorParameters(classDecl);
                constructors.add(constructorCompletion(
                        "new" + parameters, TypeFormatter.format(new ReferenceDescriptor(ownerType))));
            }
            classDecl.namedConstructors().stream()
                    .filter(Stmt.NamedConstructor::isPublic)
                    .forEach(constructor -> constructors.add(constructorCompletion(
                            callableLabel(
                                    constructor.name().lexeme(),
                                    constructor.typeDescriptor(),
                                    constructor.parameters().stream()
                                            .map(Token::lexeme)
                                            .toList()),
                            TypeFormatter.format(constructor.typeDescriptor().returnType()))));
            return List.copyOf(constructors);
        }
        return List.of();
    }

    private static String canonicalConstructorParameters(final Stmt.ClassDecl declaration) {
        final var parameters = new ArrayList<String>();
        declaration.fields().stream()
                .filter(field -> field.initializer() == null)
                .forEach(field -> parameters.add(field.name().lexeme() + ": " + TypeFormatter.format(field.type())));
        declaration.properties().stream()
                .filter(Stmt.Property::canonicalConstructorParameter)
                .forEach(property ->
                        parameters.add(property.name().lexeme() + ": " + TypeFormatter.format(property.type())));
        return parameters.stream().collect(java.util.stream.Collectors.joining(", ", "(", ")"));
    }

    private static List<String> canonicalConstructorParameterNames(final Stmt.ClassDecl declaration) {
        final var names = new ArrayList<String>();
        declaration.fields().stream()
                .filter(field -> field.initializer() == null)
                .map(field -> field.name().lexeme())
                .forEach(names::add);
        declaration.properties().stream()
                .filter(Stmt.Property::canonicalConstructorParameter)
                .map(property -> property.name().lexeme())
                .forEach(names::add);
        return List.copyOf(names);
    }

    private static CompletionItem constructorCompletion(final String label, final String returnType) {
        final var item = new CompletionItem(label);
        final var parenthesis = label.indexOf('(');
        item.setInsertText(parenthesis < 0 ? label : label.substring(0, parenthesis));
        item.setDetail(returnType);
        item.setKind(CompletionItemKind.Constructor);
        return item;
    }

    private static Token typeReceiverToken(final List<Token> beforeCursor) {
        var index = beforeCursor.size() - 2;
        final var receiverType = beforeCursor.get(index).type();
        if (receiverType == TokenType.IDENTIFIER) return beforeCursor.get(index);
        var depth = switch (receiverType) {
            case GREATER -> 1;
            case SHIFT_RIGHT -> 2;
            case UNSIGNED_SHIFT_RIGHT -> 3;
            default -> 0;
        };
        if (depth == 0) return null;
        for (index--; index >= 0; index--) {
            final var tokenType = beforeCursor.get(index).type();
            depth += switch (tokenType) {
                case GREATER -> 1;
                case SHIFT_RIGHT -> 2;
                case UNSIGNED_SHIFT_RIGHT -> 3;
                case LESS -> -1;
                default -> 0;
            };
            if (depth == 0) {
                final var nameIndex = index - 1;
                return nameIndex >= 0 && beforeCursor.get(nameIndex).type() == TokenType.IDENTIFIER
                        ? beforeCursor.get(nameIndex)
                        : null;
            }
        }
        return null;
    }

    private static CompletionItem memberCompletionItem(final PublicMemberCatalog.Member member) {
        final var label = member.kind() == PublicMemberCatalog.MemberKind.PROPERTY
                ? member.name()
                : member.kind() == PublicMemberCatalog.MemberKind.PATTERN
                        ? member.name() + "(...)"
                        : member.name()
                                + member.appliedParameters().stream()
                                        .map(parameter -> parameter
                                                        .name()
                                                        .map(name -> name + ": ")
                                                        .orElse("")
                                                + formatType(parameter.type()))
                                        .collect(java.util.stream.Collectors.joining(", ", "(", ")"));
        final var item = new CompletionItem(label);
        item.setInsertText(
                member.kind() == PublicMemberCatalog.MemberKind.PATTERN ? member.name() + "(" : member.name());
        final var memberType = member.kind() == PublicMemberCatalog.MemberKind.PROPERTY
                ? member.appliedValueType().or(() -> member.valueType())
                : member.appliedReturnType().or(() -> member.returnType());
        memberType.ifPresent(type -> item.setDetail(formatType(type)));
        item.setKind(
                switch (member.kind()) {
                    case CONSTRUCTOR -> CompletionItemKind.Constructor;
                    case METHOD, PATTERN -> CompletionItemKind.Method;
                    case PROPERTY -> CompletionItemKind.Property;
                });
        return item;
    }

    private static String formatType(final PublicMemberCatalog.TypeRef type) {
        return switch (type) {
            case PublicMemberCatalog.NamedType named -> named.name();
            case PublicMemberCatalog.GenericType generic ->
                generic.name()
                        + generic.arguments().stream()
                                .map(LspFeatures::formatType)
                                .collect(java.util.stream.Collectors.joining(", ", "<", ">"));
            case PublicMemberCatalog.TypeVariable variable -> variable.name();
            case PublicMemberCatalog.ProjectedType projection ->
                (projection.kind() == TypeProjectionDescriptor.Kind.OUT ? "out " : "in ")
                        + formatType(projection.bound());
            case PublicMemberCatalog.ArrayType array -> "Array<" + formatType(array.elementType()) + ">";
            case PublicMemberCatalog.NullableType nullable -> formatType(nullable.baseType()) + "?";
            case PublicMemberCatalog.ReferenceType reference -> "&" + formatType(reference.baseType());
            case PublicMemberCatalog.FunctionType function ->
                function.parameters().stream()
                                .map(LspFeatures::formatType)
                                .collect(java.util.stream.Collectors.joining(", ", "(", ") -> "))
                        + formatType(function.returnType());
            case PublicMemberCatalog.HandlerType handler ->
                formatType(handler.returnType()) + " ~> "
                        + formatTypeSet(handler.handledEffects()) + " performs "
                        + formatTypeSet(handler.raisedEffects());
            case PublicMemberCatalog.RowType row ->
                java.util.stream.Stream.concat(row.effects().stream(), row.variables().stream())
                        .map(LspFeatures::formatType)
                        .sorted()
                        .collect(java.util.stream.Collectors.joining(", ", "{", "}"));
        };
    }

    private static String formatTypeSet(final List<PublicMemberCatalog.TypeRef> types) {
        return types.stream()
                .map(LspFeatures::formatType)
                .sorted()
                .collect(java.util.stream.Collectors.joining(", ", "{", "}"));
    }

    private static TypeDescriptor receiverType(final List<Token> beforeCursor, final ResolutionResult resolution) {
        final var receiver = beforeCursor.get(beforeCursor.size() - 2);
        if (receiver.type() == TokenType.IDENTIFIER || receiver.type() == TokenType.THIS) {
            final var type = resolution.referenceType(receiver);
            if (type != null) return type;
        }
        if (receiver.type() != TokenType.RIGHT_PAREN) return null;
        var depth = 0;
        for (var index = beforeCursor.size() - 2; index >= 0; index--) {
            final var token = beforeCursor.get(index);
            if (token.type() == TokenType.RIGHT_PAREN) {
                depth++;
            } else if (token.type() == TokenType.LEFT_PAREN) {
                depth--;
                if (depth == 0) {
                    if (index == 0) return null;
                    final var callee = beforeCursor.get(index - 1);
                    final var signature = resolution.callSiteFunctionType(callee);
                    return signature == null ? null : signature.returnType();
                }
            }
        }
        return null;
    }

    static Hover hover(final ProjectAnalysisWorkspace.Snapshot snapshot, final Path path, final HoverParams params) {
        final var text = snapshot.sourceText().get(path);
        final var tokens = snapshot.tokens().get(path);
        if (text == null || tokens == null) return null;
        final var offset = DocumentCoordinates.offsetAt(text, params.getPosition());
        final var token = tokenAt(tokens, offset);
        if (token == null) return null;
        final var symbols = new SymbolIndex(snapshot, path);
        final var resolution = snapshot.resolution().orElse(null);
        final var callSiteType = resolution == null ? null : resolution.callSiteFunctionType(token);
        if (token.type() != TokenType.IDENTIFIER
                && token.type() != TokenType.THIS
                && !(callSiteType != null
                        && (token.type() == TokenType.LEFT_PAREN || token.type() == TokenType.RIGHT_PAREN))) {
            return null;
        }
        final var typeNamePosition = isTypeNamePosition(tokens, token);
        final var typeParameter = symbols.typeParameterAt(path, token, offset, typeNamePosition);
        if (typeParameter != null) {
            final var contents = new MarkupContent(
                    MarkupKind.MARKDOWN,
                    hoverCodeFence(formatHoverText(typeParameterDetail(typeParameter), resolution)));
            final var hover = new Hover(contents);
            hover.setRange(DocumentCoordinates.rangeOf(text, token));
            return withDefinitionLink(hover, snapshot, path, params);
        }
        final var type = resolution == null ? null : resolution.referenceType(token);
        final var target = resolution == null ? null : resolution.referenceTarget(token);
        final var witnessMethod = target != null && target.lexeme().startsWith("$zeron$witness$");
        final var isDeclaration = type != null && resolution.referenceTarget(token) == null;
        var symbol = isAnnotationName(tokens, token)
                ? symbols.resolveAnnotation(path, token)
                : !isDeclaration && typeNamePosition
                        ? symbols.resolveType(path, token)
                        : isDeclaration
                                ? symbols.byToken(token)
                                : target == null ? symbols.resolve(path, token) : symbols.byToken(target);
        if (symbol == null && typeNamePosition) {
            symbol = symbols.resolveType(path, token);
        }
        if (symbol == null) {
            symbol = symbols.byToken(token);
        }
        if (symbol == null && target == null && type == null) {
            symbol = symbols.resolveExtension(path, token);
        }
        if (symbol == null && target == null && BuiltinTypes.COMPLETION_CANDIDATES.contains(token.lexeme())) {
            return builtinTypeHover(snapshot, path, params, text, token);
        }
        final var javaHover = javaHoverDetails(snapshot, path, tokens, token, symbols);
        final var javaDetails = javaHover.details();
        if (symbol == null
                && type == null
                && callSiteType == null
                && javaDetails.isEmpty()
                && symbols.bundledEffectDetail(token.lexeme()) == null
                && symbols.effectAliasDetail(token.lexeme()) == null) return null;
        final var scopedReceiver = target != null
                && target.type() == TokenType.THIS
                && Boolean.TRUE.equals(scopedReceiverFor(symbols.unitFor(path), target));
        final var symbolModel = symbol != null && symbol.detail().startsWith("model ");
        final var modelDetail = symbolModel ? symbol.detail() : type == null ? null : symbols.modelDetail(type);
        final var details = new ArrayList<String>();
        final var evidence = new ArrayList<String>();
        if (callSiteType != null) {
            final var parameterNames = symbol == null ? List.<String>of() : symbols.parameterNames(symbol);
            final var rawSignature = token.type() == TokenType.LEFT_PAREN || token.type() == TokenType.RIGHT_PAREN
                    ? "function value " + TypeFormatter.format(callSiteType)
                    : SymbolIndex.signature(token.lexeme(), callSiteType, parameterNames);
            final var signature = symbol != null && symbol.kind() == CompletionItemKind.Constructor
                    ? rawSignature.replaceFirst("^fn ", "constructor ")
                    : rawSignature;
            final var predicateSignature =
                    symbol != null && symbol.detail().startsWith("predicate ") ? "predicate " + signature : signature;
            if (witnessMethod) {
                if (symbol != null && !symbol.qualifiedName().startsWith("witness:")) {
                    details.add(symbol.detail());
                } else if (symbol != null && symbol.detail().startsWith("extension on ")) {
                    details.add(symbolHeader(symbol.detail()));
                    details.add(signature);
                } else {
                    details.add("witness method " + signature.substring("fn ".length()));
                    details.add(signature);
                }
            } else if (symbol != null && symbol.detail().startsWith("extension on ")) {
                details.add(symbolHeader(symbol.detail()));
                details.add(signature);
            } else if (symbol != null && symbol.detail().startsWith("external ")) {
                // The declared external signature already carries the source parameter names;
                // recomputing it from the call site loses them and adds a redundant variant.
                details.add(symbol.detail());
            } else if (javaHover.facadeDeclared()) {
                // The facade declaration names the source parameters, so it replaces the call-site
                // shape the same way a declared external signature does.
                details.addAll(javaDetails);
            } else {
                details.add(predicateSignature);
            }
        } else if (witnessMethod) {
            if (symbol != null && !symbol.qualifiedName().startsWith("witness:")) {
                details.add(symbol.detail());
            } else if (symbol != null && symbol.detail().startsWith("extension on ")) {
                details.add(symbolHeader(symbol.detail()));
            } else {
                details.add("witness method " + token.lexeme());
            }
        } else if (symbol != null) {
            // A local's symbol carries the type of one of its references, so a reference reads the
            // type refined at the position being hovered instead.
            details.add(
                    symbols.isLocal(symbol) && target != null && type != null
                            ? "value " + token.lexeme() + ": " + formatHoverType(type, resolution)
                            : symbol.detail());
            evidence.addAll(typeEvidenceContracts(snapshot, path, symbol));
        }
        if (symbol != null && symbol.token() != null && resolution != null) {
            final var formula = resolution.predicateFormula(symbol.token());
            if (formula != null && details.stream().noneMatch(detail -> detail.startsWith("formula: "))) {
                details.add("formula: " + formula);
            }
        }
        if (resolution != null) {
            final var rangeKey = target != null ? target : token;
            final var rangeDetail = rangeKey == null ? null : resolution.loopRangeDetail(rangeKey);
            if (rangeDetail != null && details.stream().noneMatch(detail -> detail.startsWith("range: "))) {
                details.add(rangeDetail);
            }
            final var refinementKey = symbol != null && symbol.token() != null ? symbol.token() : target;
            if (refinementKey != null) {
                for (final var refinement : resolution.parameterRefinementDetails(refinementKey)) {
                    if (details.stream().noneMatch(detail -> detail.endsWith(refinement))) {
                        details.add("refinement: " + refinement);
                        final var entry =
                                refinement.startsWith("where ") ? refinement.substring("where ".length()) : refinement;
                        details.add("entry fact: " + entry);
                    }
                }
                final var returnRefinement = resolution.returnRefinementDetail(refinementKey);
                if (returnRefinement != null
                        && details.stream().noneMatch(detail -> detail.endsWith(returnRefinement))) {
                    details.add("return refinement: " + returnRefinement);
                    final var guarantee = returnRefinement.startsWith("where ")
                            ? returnRefinement.substring("where ".length())
                            : returnRefinement;
                    details.add("call-result fact: " + guarantee
                            + " (when the result is materialized into a stable local and every "
                            + "referenced argument is stable)");
                }
            }
        }
        final var bundledEffect = symbols.bundledEffectDetail(token.lexeme());
        if (bundledEffect != null && (details.isEmpty() || details.contains("class " + token.lexeme()))) {
            // The compiled library's catalog records effects as plain types. Prefer the bundled
            // declaration text so a `performs` clause explains the effect and its response type.
            details.removeIf(detail -> detail.equals("class " + token.lexeme()));
            details.add(bundledEffect);
        }
        final var aliasDetail = symbols.effectAliasDetail(token.lexeme());
        if (aliasDetail != null && details.isEmpty()) {
            details.add(aliasDetail);
        }
        if (modelDetail != null && details.stream().noneMatch(detail -> detail.contains(modelDetail))) {
            details.add(modelDetail);
        }
        if (type != null && callSiteType == null && modelDetail == null) {
            final var formatted = formatHoverType(type, resolution);
            // A value's detail already states its type, but a type-parameter note adds constraints
            // the value line does not carry.
            final var typeIsStated = symbol != null && symbol.kind() == CompletionItemKind.Variable;
            if (!typeIsStated && details.stream().noneMatch(detail -> detail.contains(formatted))) {
                details.add(
                        isDeclaration
                                ? "value " + token.lexeme() + ": " + formatted
                                : "type: " + (scopedReceiver ? "scoped " : "") + formatted);
            }
            details.addAll(typeParameterDetails(type));
        }
        if (scopedReceiver) {
            details.replaceAll(detail -> detail.startsWith("value this: ")
                    ? "value this: scoped " + detail.substring("value this: ".length())
                    : detail);
        }
        details.replaceAll(detail -> formatHoverText(formatWitnessMethodName(detail, target, token), resolution));
        for (final var javaDetail : javaDetails) {
            if (symbol != null && symbol.detail().startsWith("external fn ") && javaDetail.startsWith("fn ")) continue;
            if (details.stream().noneMatch(detail -> detail.contains(javaDetail))) {
                details.add(javaDetail);
            }
        }
        final var contents = new MarkupContent(
                MarkupKind.MARKDOWN,
                hoverCodeFence(String.join("\n", deduplicateHoverDetails(details)))
                        + evidenceMarkdown(evidence)
                        + documentation(snapshot, symbol));
        final var hover = new Hover(contents);
        hover.setRange(DocumentCoordinates.rangeOf(text, token));
        return withDefinitionLink(hover, snapshot, path, params);
    }

    static SignatureHelp signatureHelp(
            final ProjectAnalysisWorkspace.Snapshot snapshot, final Path path, final SignatureHelpParams params) {
        final var text = snapshot.sourceText().get(path);
        final var tokens = snapshot.tokens().get(path);
        final var resolution = snapshot.resolution().orElse(null);
        if (text == null || tokens == null || resolution == null) return null;
        final var offset = DocumentCoordinates.offsetAt(text, params.getPosition());
        var depth = 0;
        var openIndex = -1;
        for (var index = tokens.size() - 1; index >= 0; index--) {
            final var token = tokens.get(index);
            if (token.span().start().offset() >= offset) continue;
            if (token.type() == TokenType.RIGHT_PAREN) {
                depth++;
            } else if (token.type() == TokenType.LEFT_PAREN) {
                if (depth == 0) {
                    openIndex = index;
                    break;
                }
                depth--;
            }
        }
        if (openIndex <= 0) return null;
        var calleeIndex = openIndex - 1;
        if (tokens.get(calleeIndex).type() == TokenType.HUH_DOT) calleeIndex--;
        if (calleeIndex < 0) return null;
        final var callee = tokens.get(calleeIndex);
        final var functionType = resolution.callSiteFunctionType(callee);
        if (functionType == null) return null;
        var activeParameter = 0;
        var parens = 0;
        var brackets = 0;
        var braces = 0;
        for (var index = openIndex + 1; index < tokens.size(); index++) {
            final var token = tokens.get(index);
            if (token.span().start().offset() >= offset) break;
            switch (token.type()) {
                case LEFT_PAREN -> parens++;
                case RIGHT_PAREN -> parens--;
                case LEFT_BRACKET -> brackets++;
                case RIGHT_BRACKET -> brackets--;
                case LEFT_BRACE -> braces++;
                case RIGHT_BRACE -> braces--;
                case COMMA -> {
                    if (parens == 0 && brackets == 0 && braces == 0) activeParameter++;
                }
                default -> {}
            }
        }
        var label = callee.type() == TokenType.IDENTIFIER || callee.type() == TokenType.THIS
                ? SymbolIndex.signature(callee.lexeme(), functionType)
                : "function value " + TypeFormatter.format(functionType);
        final var declarationToken = resolution.referenceTarget(callee);
        final var refinements =
                declarationToken == null ? List.<String>of() : resolution.parameterRefinementDetails(declarationToken);
        if (!refinements.isEmpty()) label += " " + String.join(" ", refinements);
        final var returnRefinement =
                declarationToken == null ? null : resolution.returnRefinementDetail(declarationToken);
        if (returnRefinement != null) label += " " + returnRefinement;
        final var signature = new SignatureInformation(label);
        final var parameters = new ArrayList<ParameterInformation>();
        for (final var parameter : functionType.parameters()) {
            parameters.add(new ParameterInformation(TypeFormatter.format(parameter)));
        }
        signature.setParameters(parameters);
        final var help = new SignatureHelp();
        help.setSignatures(List.of(signature));
        help.setActiveSignature(0);
        help.setActiveParameter(
                Math.min(activeParameter, Math.max(0, functionType.parameters().size() - 1)));
        return help;
    }

    private static Hover withDefinitionLink(
            final Hover hover,
            final ProjectAnalysisWorkspace.Snapshot snapshot,
            final Path path,
            final HoverParams params) {
        final var contents = hover.getContents().getRight();
        if (contents == null) return hover;
        final var locations = definition(
                        snapshot,
                        path,
                        new DefinitionParams(
                                new TextDocumentIdentifier(path.toUri().toString()), params.getPosition()))
                .getLeft();
        if (locations == null || locations.isEmpty()) return hover;
        final var location = locations.getFirst();
        final var hoverRange = hover.getRange();
        if (hoverRange != null
                && location.getUri().equals(path.toUri().toString())
                && hoverRange.getStart().equals(location.getRange().getStart())) {
            return hover;
        }
        final var line = location.getRange().getStart().getLine() + 1;
        contents.setValue(contents.getValue() + "\n\n[Go to definition](" + location.getUri() + "#L" + line + ")");
        return hover;
    }

    /// A scoped receiver is not part of the receiver's type, so the declaration that bound the
    /// synthetic `this` token is the only place to recover the marker for a hover.
    private static Boolean scopedReceiverFor(final CompilationUnit unit, final Token target) {
        if (unit == null || target == null) return null;
        for (final var declaration : unit.declarations()) {
            switch (declaration) {
                case Stmt.ClassDecl clazz -> {
                    for (final var method : clazz.methods()) {
                        if (method.name().span().equals(target.span())) {
                            return method.typeDescriptor().scopedReceiver();
                        }
                    }
                }
                case Stmt.ContractDecl contract -> {
                    for (final var method : contract.methods()) {
                        if (method.name().span().equals(target.span())) {
                            return method.typeDescriptor().scopedReceiver();
                        }
                    }
                }
                case Stmt.ExtensionMethod extension -> {
                    if (extension.name().span().equals(target.span())) {
                        return extension.typeDescriptor().scopedReceiver();
                    }
                }
                default -> {}
            }
        }
        return null;
    }

    private static String formatHoverType(final TypeDescriptor type, final ResolutionResult resolution) {
        final var anonymousType = anonymousContractType(type, resolution);
        if (anonymousType != null) {
            return formatHoverText(anonymousType, resolution);
        }
        return formatHoverText(TypeFormatter.format(type), resolution);
    }

    private static String anonymousContractType(final TypeDescriptor type, final ResolutionResult resolution) {
        if (resolution == null) return null;
        final var baseType = type instanceof ReferenceDescriptor reference ? reference.baseType() : type;
        if (!(baseType instanceof NominalDescriptor nominal)
                || !simpleTypeName(nominal.name()).startsWith("$zeron$anonymous$")) {
            return null;
        }
        final var declaration = resolution.classes().get(nominal.name());
        if (declaration == null) return null;
        final var contracts = declaration.contractUses().stream()
                .map(contract -> simpleTypeName(contract.name().lexeme())
                        + contract.typeArguments().stream()
                                .map(TypeFormatter::format)
                                .collect(java.util.stream.Collectors.joining(", ", "<", ">")))
                .collect(java.util.stream.Collectors.joining(" + "));
        return (type instanceof ReferenceDescriptor ? "&" : "") + "anonymous "
                + (contracts.isEmpty() ? "object" : contracts);
    }

    private static String typeParameterDetail(final TypeParameterDescriptor parameter) {
        final var bounds = new ArrayList<String>();
        for (int index = 0; index < parameter.bounds().size(); index++) {
            bounds.add((parameter.isCanonicalBound(index) ? "canonical " : "")
                    + TypeFormatter.format(parameter.bounds().get(index)));
        }
        final var markers = new ArrayList<String>();
        if (parameter.admitsNullableArguments()) markers.add("nullable");
        if (parameter.admitsMutableArguments()) markers.add("mutable");
        if (parameter.admitsImmutableArguments()) markers.add("immutable");
        if (parameter.isEffectKind()) markers.add("effect");
        if (parameter.isEffectRowKind()) markers.add("effect...");
        final var variance = parameter.variance() == TypeParameterDescriptor.Variance.COVARIANT ? "out " : "";
        return "type parameter " + variance
                + (parameter.isReified() ? "reified " : "") + parameter.name()
                + (bounds.isEmpty() ? "" : ": " + String.join(" + ", bounds))
                + (markers.isEmpty() ? "" : " admits " + String.join(" + ", markers));
    }

    private static List<String> typeParameterDetails(final TypeDescriptor type) {
        final var parameters = new LinkedHashMap<String, TypeParameterDescriptor>();
        collectTypeParameters(type, parameters);
        // A bare "type parameter T" repeats the signature without adding constraints.
        return parameters.values().stream()
                .map(LspFeatures::typeParameterDetail)
                .filter(detail -> detail.contains(": ") || detail.contains(" admits ") || detail.contains("reified "))
                .toList();
    }

    /// Removes repeated lines and a `type: X` line whose type a field, value, or parameter line
    /// already states, which is the common case for declarations.
    private static List<String> deduplicateHoverDetails(final List<String> details) {
        final var unique = new ArrayList<String>();
        for (final var detail : details) {
            if (detail.isBlank() || unique.contains(detail)) continue;
            if (detail.startsWith("type: ")) {
                final var typeText = detail.substring("type: ".length());
                if (unique.stream().anyMatch(other -> other.endsWith(": " + typeText))) continue;
            }
            unique.add(detail);
        }
        return unique;
    }

    private static void collectTypeParameters(
            final TypeDescriptor type, final Map<String, TypeParameterDescriptor> parameters) {
        switch (type) {
            case TypeParameterDescriptor parameter ->
                parameters.putIfAbsent(parameter.scopeId() + ":" + parameter.name(), parameter);
            case GenericDescriptor generic ->
                generic.typeParameters().forEach(argument -> collectTypeParameters(argument, parameters));
            case TypeConstructorDescriptor constructor ->
                constructor.arguments().forEach(argument -> collectTypeParameters(argument, parameters));
            case AppliedConstructorDescriptor applied -> collectTypeParameters(applied.argument(), parameters);
            case ArrayDescriptor array -> collectTypeParameters(array.elementType(), parameters);
            case NullableDescriptor nullable -> collectTypeParameters(nullable.baseType(), parameters);
            case ReferenceDescriptor reference -> collectTypeParameters(reference.baseType(), parameters);
            case TypeProjectionDescriptor projection -> collectTypeParameters(projection.bound(), parameters);
            case EffectRowDescriptor row -> {
                row.effects().forEach(effect -> collectTypeParameters(effect, parameters));
                row.variables().forEach(variable -> collectTypeParameters(variable, parameters));
            }
            case FunctionDescriptor function -> {
                if (function.receiverType() != null) {
                    collectTypeParameters(function.receiverType(), parameters);
                }
                function.typeParameters()
                        .forEach(parameter ->
                                parameters.putIfAbsent(parameter.scopeId() + ":" + parameter.name(), parameter));
                function.parameters().forEach(argument -> collectTypeParameters(argument, parameters));
                collectTypeParameters(function.returnType(), parameters);
                function.raisedEffects().forEach(effect -> collectTypeParameters(effect, parameters));
                function.handledEffects().forEach(effect -> collectTypeParameters(effect, parameters));
            }
            default -> {}
        }
    }

    private static String formatWitnessMethodName(final String text, final Token target, final Token reference) {
        if (target == null || !target.lexeme().startsWith("$zeron$witness$")) return text;
        return text.replace(target.lexeme(), reference.lexeme());
    }

    private static String formatHoverText(final String text, final ResolutionResult resolution) {
        var formatted = text;
        if (resolution != null) {
            for (final var sum : resolution.sums().values()) {
                for (final var sumCase : sum.cases()) {
                    formatted = formatted.replace(
                            sum.generatedCaseName(sumCase),
                            sum.name().lexeme() + "." + sumCase.name().lexeme());
                }
            }
        }
        return wrapLongHoverDetail(unqualifyTypeNames(formatted));
    }

    private static String unqualifyTypeNames(final String text) {
        return QUALIFIED_TYPE_NAME.matcher(text).replaceAll("$1");
    }

    private static String wrapLongHoverDetail(final String detail) {
        if (detail.contains("\n") || detail.length() <= SIGNATURE_HOVER_LINE_LIMIT) {
            return detail;
        }
        final var generic = detail.indexOf('<');
        final var parameters = detail.indexOf('(');
        final var open = generic < 0 ? parameters : parameters < 0 ? generic : Math.min(generic, parameters);
        return open < 0 ? detail : wrapDelimited(detail, open);
    }

    /// Breaks the delimited part of a type or signature into one item per line. The delimiter may
    /// be a generic argument list or a parameter list; nested delimiters and `->` stay intact.
    private static String wrapDelimited(final String text, final int open) {
        if (open < 0 || open >= text.length()) return text;
        final var opening = text.charAt(open);
        if (opening != '<' && opening != '(' && opening != '[' && opening != '{') return text;
        final var stack = new java.util.ArrayDeque<Character>();
        stack.push(opening);
        final var separators = new ArrayList<Integer>();
        var close = -1;
        scan:
        for (var index = open + 1; index < text.length(); index++) {
            final var character = text.charAt(index);
            switch (character) {
                case '(', '[', '{', '<' -> stack.push(character);
                case ')' -> {
                    if (stack.peek() == '(') stack.pop();
                    if (stack.isEmpty()) {
                        close = index;
                        break scan;
                    }
                }
                case ']' -> {
                    if (stack.peek() == '[') stack.pop();
                    if (stack.isEmpty()) {
                        close = index;
                        break scan;
                    }
                }
                case '}' -> {
                    if (stack.peek() == '{') stack.pop();
                    if (stack.isEmpty()) {
                        close = index;
                        break scan;
                    }
                }
                case '>' -> {
                    // `->` belongs to a function type, not to a generic argument list.
                    if (index > open && text.charAt(index - 1) == '-') break;
                    if (stack.peek() == '<') stack.pop();
                    if (stack.isEmpty()) {
                        close = index;
                        break scan;
                    }
                }
                case ',' -> {
                    if (stack.size() == 1) separators.add(index);
                }
                default -> {}
            }
        }
        if (close < 0) return text;
        final var inner = text.substring(open + 1, close).trim();
        if (inner.isEmpty()) return text;
        final var parts = new ArrayList<String>();
        var start = open + 1;
        for (final var separator : separators) {
            parts.add(text.substring(start, separator).trim());
            start = separator + 1;
        }
        parts.add(text.substring(start, close).trim());
        return text.substring(0, open + 1) + "\n    " + String.join(",\n    ", parts) + "\n" + text.substring(close);
    }

    private static String hoverCodeFence(final String text) {
        return "```zeron-hover\n" + text + "\n```";
    }

    /// Contracts that nearly every type carries. They say little about a particular type, so they
    /// collapse into a details block and leave the visible evidence to the distinctive witnesses.
    private static final Set<String> LOW_PRIORITY_EVIDENCE_CONTRACTS = Set.of(
            "Additive",
            "Codec",
            "Comparable",
            "Decode",
            "Display",
            "Divisible",
            "Encode",
            "Eq",
            "Hashable",
            "Index",
            "Main",
            "Multiplicative",
            "MutableIndex",
            "Negatable",
            "Shape",
            "Subtractive");

    private static String evidenceMarkdown(final List<String> evidence) {
        if (evidence.isEmpty()) return "";
        final var visible = new ArrayList<String>();
        final var lowPriority = new ArrayList<String>();
        for (final var contract : new LinkedHashSet<>(evidence)) {
            (lowPriorityEvidenceContract(contract) ? lowPriority : visible).add(contract);
        }
        final var markdown = new StringBuilder("\n\n**Evidence:**");
        if (!visible.isEmpty()) {
            markdown.append("\n\n").append(hoverCodeFence(String.join("\n", visible)));
        }
        if (!lowPriority.isEmpty()) {
            markdown.append("\n\n<details>\n<summary>+")
                    .append(lowPriority.size())
                    .append(" more</summary>\n\n")
                    .append(hoverCodeFence(String.join("\n", lowPriority)))
                    .append("\n</details>");
        }
        return markdown.toString();
    }

    private static boolean lowPriorityEvidenceContract(final String contract) {
        final var arguments = contract.indexOf('<');
        final var name = arguments < 0 ? contract : contract.substring(0, arguments);
        final var separator = name.lastIndexOf('.');
        return LOW_PRIORITY_EVIDENCE_CONTRACTS.contains(separator < 0 ? name : name.substring(separator + 1));
    }

    private static String documentation(
            final ProjectAnalysisWorkspace.Snapshot snapshot, final SymbolIndex.Symbol symbol) {
        if (symbol == null) return "";
        if (symbol.path() == null) {
            final var libraryDocumentation = snapshot.libraryDocumentation().get(symbol.qualifiedName());
            return libraryDocumentation == null || libraryDocumentation.isBlank() ? "" : "\n\n" + libraryDocumentation;
        }
        if (symbol.token() == null) return "";
        final var unit = snapshot.units().stream()
                .filter(candidate -> Objects.equals(
                        candidate.sourcePath(),
                        snapshot.filesByCompilerPath().entrySet().stream()
                                .filter(entry -> entry.getValue().equals(symbol.path()))
                                .map(Map.Entry::getKey)
                                .findFirst()
                                .orElse(null)))
                .findFirst()
                .orElse(null);
        if (unit == null) return "";
        final var markdown = unit.documentation().get(symbol.token());
        return markdown == null || markdown.isBlank() ? "" : "\n\n" + markdown;
    }

    private static String symbolHeader(final String detail) {
        final var newline = detail.indexOf('\n');
        final var description = detail.indexOf(": ");
        final var boundary = newline < 0 ? description : description < 0 ? newline : Math.min(newline, description);
        return boundary < 0 ? detail : detail.substring(0, boundary);
    }

    private static List<String> typeEvidenceContracts(
            final ProjectAnalysisWorkspace.Snapshot snapshot, final Path path, final SymbolIndex.Symbol symbol) {
        if (symbol.kind() != CompletionItemKind.Class || symbol.token() == null) return List.of();
        final var declarationUnit = snapshot.units().stream()
                .filter(unit -> Objects.equals(snapshot.filesByCompilerPath().get(unit.sourcePath()), symbol.path()))
                .filter(unit -> NamespaceMembers.flatten(unit.declarations()).stream()
                        .anyMatch(member -> sourceTypeName(member.declaration()) == symbol.token()))
                .findFirst()
                .orElse(null);
        if (declarationUnit == null) return List.of();
        final var declaration = NamespaceMembers.flatten(declarationUnit.declarations()).stream()
                .map(NamespaceMembers.Member::declaration)
                .filter(candidate -> sourceTypeName(candidate) == symbol.token())
                .findFirst()
                .orElse(null);
        if (declaration == null) return List.of();

        final var currentUnit = snapshot.units().stream()
                .filter(unit -> Objects.equals(snapshot.filesByCompilerPath().get(unit.sourcePath()), path))
                .findFirst()
                .orElse(null);
        if (currentUnit == null) return List.of();
        final var visibleWitnesses = new LinkedHashSet<String>();
        if (witnessPackageIsVisible(currentUnit, declarationUnit.packageName())) {
            visibleWitnesses.addAll(derivedEvidenceDetails(declaration, snapshot, currentUnit));
        }
        for (final var unit : snapshot.units()) {
            if (!witnessPackageIsVisible(currentUnit, unit.packageName())) continue;
            for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                if (!(member.declaration() instanceof Stmt.Witness witness)
                        || !witnessTargetsType(witness.targetType(), witness.typeParameters(), declaration)) {
                    continue;
                }
                visibleWitnesses.add(
                        shortTypeNames(TypeFormatter.format(witness.contractType()), snapshot, currentUnit));
            }
        }
        if (visibleWitnesses.isEmpty()) return List.of();
        return visibleWitnesses.stream().sorted().toList();
    }

    private static Hover builtinTypeHover(
            final ProjectAnalysisWorkspace.Snapshot snapshot,
            final Path path,
            final HoverParams params,
            final String text,
            final Token token) {
        final var details = new ArrayList<String>();
        details.add("intrinsic type " + builtinTypeLabel(token.lexeme()));
        final var evidence = builtinEvidenceDetails(snapshot, path, token.lexeme());
        final var contents = new MarkupContent(
                MarkupKind.MARKDOWN, hoverCodeFence(String.join("\n", details)) + evidenceMarkdown(evidence));
        final var hover = new Hover(contents);
        hover.setRange(DocumentCoordinates.rangeOf(text, token));
        return withDefinitionLink(hover, snapshot, path, params);
    }

    private static String builtinTypeLabel(final String name) {
        return "Array".equals(name) ? "Array<T>" : name;
    }

    private static List<String> builtinEvidenceDetails(
            final ProjectAnalysisWorkspace.Snapshot snapshot, final Path path, final String typeName) {
        final var evidence = new LinkedHashSet<String>();
        if (BUILTIN_CONTRACTS.contains(typeName)) {
            evidence.add("Display");
            evidence.add("Eq<" + typeName + ">");
            evidence.add("Hashable<" + typeName + ">");
        }
        final var resolution = snapshot.resolution().orElse(null);
        if (resolution == null) return List.copyOf(evidence);
        final var currentUnit = unitForPath(snapshot, path);
        for (final var witness : resolution.witnesses()) {
            if (!intrinsicTargetMatches(witness.targetType(), typeName)
                    || !intrinsicWitnessIsActive(snapshot, currentUnit, witness)) continue;
            evidence.add(shortTypeNames(TypeFormatter.format(witness.contractType())));
        }
        return evidence.stream().sorted().toList();
    }

    private static final Set<String> BUILTIN_CONTRACTS =
            Set.of("Int", "Char", "Long", "Float", "Boolean", "String", "Unit");

    private static boolean intrinsicTargetMatches(final TypeDescriptor targetType, final String typeName) {
        final var target = unwrap(targetType);
        if (!BuiltinTypes.isIntrinsicTarget(target)) return false;
        return simpleTypeName(target.name()).equals(typeName);
    }

    private static boolean intrinsicWitnessIsActive(
            final ProjectAnalysisWorkspace.Snapshot snapshot,
            final CompilationUnit currentUnit,
            final Stmt.Witness witness) {
        if (witness.isDefault()) return true;
        if (currentUnit == null) return false;
        final var witnessPackage = witnessPackageName(snapshot, witness);
        if (witnessPackage == null) return false;
        if (currentUnit.packageName().equals(witnessPackage)) return true;
        if (!witness.isPublic()) return false;
        final var sourceName =
                witness.sourceName() == null ? null : witness.sourceName().lexeme();
        for (final var imported : currentUnit.imports()) {
            if (!imported.witness()) {
                if (imported.onDemand() && imported.qualifiedName().equals(witnessPackage)) return true;
                continue;
            }
            if (imported.onDemand()) {
                if (imported.qualifiedName().equals(witnessPackage)) return true;
            } else if (sourceName != null && imported.qualifiedName().equals(witnessPackage + "." + sourceName)) {
                return true;
            }
        }
        return false;
    }

    private static String witnessPackageName(
            final ProjectAnalysisWorkspace.Snapshot snapshot, final Stmt.Witness witness) {
        final var sourcePath = witness.name().span().sourcePath();
        if (sourcePath == null) return null;
        return snapshot.compilerUnits().stream()
                .filter(unit -> Objects.equals(unit.sourcePath(), sourcePath))
                .map(CompilationUnit::packageName)
                .findFirst()
                .orElse(null);
    }

    private static CompilationUnit unitForPath(final ProjectAnalysisWorkspace.Snapshot snapshot, final Path path) {
        return snapshot.units().stream()
                .filter(unit -> Objects.equals(snapshot.filesByCompilerPath().get(unit.sourcePath()), path))
                .findFirst()
                .orElse(null);
    }

    private static List<String> derivedEvidenceDetails(
            final Stmt declaration,
            final ProjectAnalysisWorkspace.Snapshot snapshot,
            final CompilationUnit contextUnit) {
        final var requested = new LinkedHashSet<String>();
        final var derivedContracts = switch (declaration) {
            case Stmt.ClassDecl value -> value.derivedContracts();
            case Stmt.ProductDecl value -> value.derivedContracts();
            case Stmt.SumDecl value -> value.derivedContracts();
            case Stmt.NewtypeDecl value -> value.derivedContracts();
            default -> List.<Token>of();
        };
        derivedContracts.stream().map(Token::lexeme).forEach(requested::add);
        if (declaration instanceof Stmt.ClassDecl classDeclaration && classDeclaration.dataClass()) {
            requested.add("Eq");
        }
        if (requested.contains("Codec")) {
            requested.add("Encode");
            requested.add("Decode");
        }
        if (requested.contains("Encode") && requested.contains("Decode")) {
            requested.add("Codec");
        }

        final var qualifiedContractNames = new LinkedHashSet<String>();
        for (final var derived : requested) {
            final var contractName = switch (derived) {
                case "Eq" -> "zeron.lang.Eq";
                case "Hashable" -> "zeron.lang.Hashable";
                case "Encode" -> "zeron.serialization.Encode";
                case "Decode" -> "zeron.serialization.Decode";
                case "Codec" -> "zeron.serialization.Codec";
                case "Shape" -> "zeron.serialization.Shape";
                default -> null;
            };
            if (contractName != null) qualifiedContractNames.add(contractName);
        }
        final var name = sourceTypeName(declaration).lexeme();
        final var parameters = sourceTypeParameters(declaration);
        final TypeDescriptor target = parameters.isEmpty()
                ? TypeDescriptor.ofName(name)
                : TypeDescriptor.genericOf(
                        TypeDescriptor.ofName(name),
                        parameters.stream()
                                .map(parameter -> (TypeDescriptor) parameter)
                                .toList());
        final var emptyRow = com.maruseron.zeron.domain.EffectRows.of(List.<TypeDescriptor>of());
        final var decodeRow =
                declaration instanceof Stmt.ClassDecl dataClassDeclaration && dataClassDeclaration.dataClass()
                        ? com.maruseron.zeron.domain.EffectRows.of(dataClassDeclaration.declaredConstructorEffects())
                        : emptyRow;
        return qualifiedContractNames.stream()
                .map(contractName -> TypeDescriptor.genericOf(
                        TypeDescriptor.ofName(contractName),
                        switch (contractName) {
                            case "zeron.serialization.Encode", "zeron.serialization.Codec" ->
                                List.<TypeDescriptor>of(target, emptyRow);
                            case "zeron.serialization.Decode" -> List.<TypeDescriptor>of(target, decodeRow);
                            default -> List.<TypeDescriptor>of(target);
                        }))
                .map(TypeFormatter::format)
                .map(formatted -> shortTypeNames(formatted, snapshot, contextUnit))
                .toList();
    }

    private static Token sourceTypeName(final Stmt declaration) {
        return switch (declaration) {
            case Stmt.ClassDecl value -> value.name();
            case Stmt.ExternalClass value -> value.name();
            case Stmt.ProductDecl value -> value.name();
            case Stmt.SumDecl value -> value.name();
            case Stmt.NewtypeDecl value -> value.name();
            default -> null;
        };
    }

    private static List<TypeParameterDescriptor> sourceTypeParameters(final Stmt declaration) {
        return switch (declaration) {
            case Stmt.ClassDecl value -> value.typeParameters();
            case Stmt.ProductDecl value -> value.typeParameters();
            case Stmt.SumDecl value -> value.typeParameters();
            default -> List.of();
        };
    }

    private static boolean witnessPackageIsVisible(final CompilationUnit unit, final String witnessPackage) {
        if (unit.packageName().equals(witnessPackage)) return true;
        return unit.imports().stream().anyMatch(imported -> {
            if (imported.onDemand()) return imported.qualifiedName().equals(witnessPackage);
            final var separator = imported.qualifiedName().lastIndexOf('.');
            final var importedPackage =
                    separator < 0 ? "" : imported.qualifiedName().substring(0, separator);
            return importedPackage.equals(witnessPackage);
        });
    }

    private static boolean witnessTargetsType(
            final TypeDescriptor targetType,
            final List<TypeParameterDescriptor> witnessParameters,
            final Stmt declaration) {
        final var target = targetType instanceof ReferenceDescriptor reference ? reference.baseType() : targetType;
        final TypeDescriptor base;
        final List<TypeDescriptor> arguments;
        if (target instanceof GenericDescriptor generic) {
            base = generic.baseType();
            arguments = generic.typeParameters();
        } else {
            base = target;
            arguments = List.of();
        }
        final var declaredName = sourceTypeName(declaration);
        final var declarationParameters = sourceTypeParameters(declaration);
        if (declaredName == null
                || !simpleTypeName(base.name()).equals(simpleTypeName(declaredName.lexeme()))
                || arguments.size() != declarationParameters.size()) return false;
        for (var index = 0; index < arguments.size(); index++) {
            if (!(arguments.get(index) instanceof TypeParameterDescriptor argument)
                    || witnessParameters.stream()
                            .noneMatch(parameter -> parameter.name().equals(argument.name()))) return false;
        }
        return true;
    }

    private static String shortTypeNames(final String type) {
        return type.replaceAll(
                "(?<![A-Za-z0-9_$])(?:[A-Za-z_$][A-Za-z0-9_$]*\\.)+" + "([A-Za-z_$][A-Za-z0-9_$]*)", "$1");
    }

    private static String shortTypeNames(
            final String type, final ProjectAnalysisWorkspace.Snapshot snapshot, final CompilationUnit contextUnit) {
        final var qualifiedNamesBySimpleName = new LinkedHashMap<String, Set<String>>();
        for (final var unit : snapshot.units()) {
            for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                final var name = switch (member.declaration()) {
                    case Stmt.ClassDecl declaration -> declaration.name().lexeme();
                    case Stmt.ContractDecl declaration -> declaration.name().lexeme();
                    case Stmt.SumDecl declaration -> declaration.name().lexeme();
                    case Stmt.ProductDecl declaration -> declaration.name().lexeme();
                    case Stmt.NewtypeDecl declaration -> declaration.name().lexeme();
                    case Stmt.ExternalClass declaration -> declaration.name().lexeme();
                    default -> null;
                };
                if (name == null || !typeIsVisible(contextUnit, unit.packageName(), name)) continue;
                final var simpleName = simpleTypeName(name);
                final var qualifiedName =
                        unit.packageName().isEmpty() ? simpleName : unit.packageName() + "." + simpleName;
                qualifiedNamesBySimpleName
                        .computeIfAbsent(simpleName, ignored1 -> new LinkedHashSet<>())
                        .add(qualifiedName);
            }
        }
        var shortened = type;
        for (final var entry : qualifiedNamesBySimpleName.entrySet()) {
            if (entry.getValue().size() != 1) continue;
            final var qualifiedName = entry.getValue().iterator().next();
            shortened = Pattern.compile("(?<![A-Za-z0-9_$.])" + Pattern.quote(qualifiedName) + "(?![A-Za-z0-9_$])")
                    .matcher(shortened)
                    .replaceAll(entry.getKey());
        }
        return shortened;
    }

    private static boolean typeIsVisible(
            final CompilationUnit contextUnit, final String candidatePackage, final String typeName) {
        if (contextUnit.packageName().equals(candidatePackage)) return true;
        final var qualifiedName = candidatePackage.isEmpty()
                ? simpleTypeName(typeName)
                : candidatePackage + "." + simpleTypeName(typeName);
        return contextUnit.imports().stream()
                .anyMatch(imported -> imported.onDemand()
                        ? imported.qualifiedName().equals(candidatePackage)
                        : imported.qualifiedName().equals(qualifiedName));
    }

    private static String simpleTypeName(final String name) {
        final var separator = name.lastIndexOf('.');
        return separator < 0 ? name : name.substring(separator + 1);
    }

    private static boolean isTypeNamePosition(final List<Token> tokens, final Token token) {
        final var index = tokens.indexOf(token);
        if (index < 0) return false;
        var previous = index - 1;
        while (previous >= 0
                && (tokens.get(previous).type().isComment()
                        || tokens.get(previous).type() == TokenType.NEWLINE)) previous--;
        if (previous < 0) return false;
        return switch (tokens.get(previous).type()) {
            case TokenType.COLON, TokenType.LESS, TokenType.COMMA, TokenType.IS, TokenType.AS -> true;
            default -> false;
        };
    }

    static Either<List<? extends Location>, List<? extends org.eclipse.lsp4j.LocationLink>> definition(
            final ProjectAnalysisWorkspace.Snapshot snapshot, final Path path, final DefinitionParams params) {
        final var text = snapshot.sourceText().get(path);
        final var tokens = snapshot.tokens().get(path);
        if (text == null || tokens == null) return Either.forLeft(List.of());
        final var offset = DocumentCoordinates.offsetAt(text, params.getPosition());
        final var token = tokenAt(tokens, offset);
        if (token == null || token.type() != TokenType.IDENTIFIER) return Either.forLeft(List.of());

        final var symbols = new SymbolIndex(snapshot, path);
        final var resolution = snapshot.resolution().orElse(null);
        final var target = resolution == null ? null : resolution.referenceTarget(token);
        var declaration = target == null ? null : symbols.byToken(target);
        if (declaration == null
                && (resolution == null
                        || resolution.referenceType(token) == null
                        || isTypeNamePosition(tokens, token))) {
            declaration = symbols.resolveType(path, token);
        }
        if (declaration == null) declaration = symbols.resolve(path, token);
        if (declaration == null) declaration = symbols.resolveExtension(path, token);
        final var targetToken = declaration == null ? target : declaration.token();
        if (targetToken == null) {
            final var location = symbols.bundledDefinitionLocation(declaration);
            if (location != null) return Either.forLeft(List.of(location));
            final var javaLocation = javaDefinitionLocation(snapshot, path, tokens, symbols, token);
            return javaLocation == null ? Either.forLeft(List.of()) : Either.forLeft(List.of(javaLocation));
        }
        final var sourcePath = targetToken.span().sourcePath();
        final var targetPath =
                sourcePath == null ? null : snapshot.filesByCompilerPath().get(sourcePath);
        final var targetText = targetPath == null ? null : snapshot.sourceText().get(targetPath);
        if (targetPath == null || targetText == null) return Either.forLeft(List.of());
        final var uri = targetPath.toUri().toString();
        final var location = new Location(uri, DocumentCoordinates.rangeOf(targetText, targetToken));
        return Either.forLeft(List.of(location));
    }

    private static boolean insideComment(final List<Token> tokens, final int offset) {
        for (final var token : tokens) {
            if (!token.type().isComment()) continue;
            final var start = token.span().start().offset();
            final var end = token.span().end().offset();
            if (start == null || end == null || offset < start) continue;
            if (offset < end) return true;
            if (offset == end
                    && (token.type() != TokenType.BLOCK_COMMENT
                            || !token.lexeme().endsWith("*/"))) return true;
        }
        return false;
    }

    private static String identifierPrefix(final String text, final int offset) {
        var start = offset;
        while (start > 0 && isIdentifierPart(text.charAt(start - 1))) start--;
        return text.substring(start, offset);
    }

    private static boolean isIdentifierPart(final char character) {
        return character == '_' || Character.isUnicodeIdentifierPart(character);
    }

    private static Token tokenAt(final List<Token> tokens, final int offset) {
        return tokens.stream()
                .filter(token -> token.type() != TokenType.EOF)
                .filter(token -> token.span().start().offset() != null
                        && token.span().end().offset() != null
                        && token.span().start().offset() <= offset
                        && offset < token.span().end().offset())
                .min(Comparator.comparingInt(token ->
                        token.span().end().offset() - token.span().start().offset()))
                .orElse(null);
    }

    private static boolean isAnnotationName(final List<Token> tokens, final Token target) {
        for (var index = 0; index < tokens.size(); index++) {
            if (tokens.get(index) != target) continue;
            var cursor = index;
            while (true) {
                final var previous = previousSignificantTokenIndex(tokens, cursor);
                if (previous < 0) return false;
                final var type = tokens.get(previous).type();
                if (type == TokenType.AT) return true;
                if (type != TokenType.DOT) return false;
                cursor = previous;
                final var qualifier = previousSignificantTokenIndex(tokens, cursor);
                if (qualifier < 0 || tokens.get(qualifier).type() != TokenType.IDENTIFIER) return false;
                cursor = qualifier;
            }
        }
        return false;
    }

    private static int previousSignificantTokenIndex(final List<Token> tokens, final int index) {
        for (var previous = index - 1; previous >= 0; previous--) {
            if (!tokens.get(previous).type().isComment() && tokens.get(previous).type() != TokenType.NEWLINE)
                return previous;
        }
        return -1;
    }

    private static int nextSignificantTokenIndex(final List<Token> tokens, final int index) {
        for (var next = index + 1; next < tokens.size(); next++) {
            if (!tokens.get(next).type().isComment()
                    && tokens.get(next).type() != TokenType.NEWLINE
                    && tokens.get(next).type() != TokenType.EOF) return next;
        }
        return -1;
    }

    private static TypeDescriptor unwrap(final TypeDescriptor type) {
        return switch (type) {
            case ReferenceDescriptor reference -> unwrap(reference.baseType());
            case NullableDescriptor nullable -> unwrap(nullable.baseType());
            default -> type;
        };
    }

    private static String qualifiedTypeName(
            final ResolutionResult resolution, final String name, final String currentPackage) {
        if (name.contains(".")) return name;
        final var packageName = resolution.typePackages().get(name);
        if (packageName != null && !packageName.isEmpty()) return packageName + "." + name;
        return currentPackage.isEmpty() ? name : currentPackage + "." + name;
    }

    private static PublicMemberCatalog.TypeRef typeRef(final TypeDescriptor type) {
        return switch (type) {
            case TypeProjectionDescriptor projection ->
                new PublicMemberCatalog.ProjectedType(projection.kind(), typeRef(projection.bound()));
            case GenericDescriptor generic ->
                new PublicMemberCatalog.GenericType(
                        generic.baseType().name(),
                        generic.typeParameters().stream()
                                .map(LspFeatures::typeRef)
                                .toList());
            case ArrayDescriptor array -> new PublicMemberCatalog.ArrayType(typeRef(array.elementType()));
            case NullableDescriptor nullable -> new PublicMemberCatalog.NullableType(typeRef(nullable.baseType()));
            case ReferenceDescriptor reference -> new PublicMemberCatalog.ReferenceType(typeRef(reference.baseType()));
            case TypeParameterDescriptor parameter ->
                new PublicMemberCatalog.TypeVariable(
                        parameter.name(),
                        parameter.bounds().stream().map(LspFeatures::typeRef).toList(),
                        parameter.admitsNullableArguments(),
                        parameter.isEffectKind(),
                        parameter.isEffectRowKind(),
                        parameter.admitsMutableArguments(),
                        parameter.canonicalBounds());
            case NominalDescriptor nominal -> new PublicMemberCatalog.NamedType(nominal.name());
            default -> new PublicMemberCatalog.NamedType(TypeFormatter.format(type));
        };
    }

    private static List<PublicMemberCatalog.Member> concat(
            final List<PublicMemberCatalog.Member> first,
            final List<PublicMemberCatalog.Member> second,
            final List<PublicMemberCatalog.Member> third) {
        final var members = new ArrayList<PublicMemberCatalog.Member>(first.size() + second.size() + third.size());
        members.addAll(first);
        members.addAll(second);
        members.addAll(third);
        return members;
    }

    private static boolean afterRefinableType(final List<Token> beforeCursor) {
        if (beforeCursor.size() < 2) return false;
        final var last = beforeCursor.getLast();
        if (last.type() != TokenType.IDENTIFIER
                && last.type() != TokenType.GREATER
                && last.type() != TokenType.RIGHT_BRACKET
                && last.type() != TokenType.HUH) {
            return false;
        }
        for (var index = beforeCursor.size() - 2; index >= 0; index--) {
            final var token = beforeCursor.get(index);
            if (token.type() == TokenType.COLON || token.type() == TokenType.EQUAL) return true;
            if (token.type() == TokenType.SEMICOLON
                    || token.type() == TokenType.LEFT_BRACE
                    || token.type() == TokenType.RIGHT_BRACE) return false;
        }
        return false;
    }

    private static String extensionName(final PublicMemberCatalog.Member member, final CompilationUnit unit) {
        if (member.origin() != PublicMemberCatalog.MemberOrigin.EXTENSION || unit == null) return member.name();
        return unit.imports().stream()
                .filter(imported ->
                        !imported.onDemand() && imported.qualifiedName().equals(member.activationImport()))
                .map(imported -> imported.localName())
                .findFirst()
                .orElse(member.name());
    }

    private static CompletionItem completionItem(final SymbolIndex.Symbol symbol, final ResolutionResult resolution) {
        final var item = new CompletionItem(symbol.completionLabel());
        item.setInsertText(symbol.name());
        item.setDetail(symbol.completionDetail());
        item.setKind(symbol.kind());
        item.setSortText("1" + symbol.name());
        if (resolution != null && symbol.token() != null) {
            final var refinements = resolution.parameterRefinementDetails(symbol.token());
            if (!refinements.isEmpty()) {
                final var summary = String.join(" ", refinements);
                item.setLabel(item.getLabel() + " " + summary);
                item.setDetail(item.getDetail() + "\n" + summary);
            }
            final var returnRefinement = resolution.returnRefinementDetail(symbol.token());
            if (returnRefinement != null) {
                item.setLabel(item.getLabel() + " " + returnRefinement);
                item.setDetail(item.getDetail() + "\n" + returnRefinement);
            }
        }
        return item;
    }

    /// The facade flag marks details that come from a Zeron external facade, which already names the
    /// parameters and uses source type names.
    private record JavaHover(List<String> details, boolean facadeDeclared) {}

    private static JavaHover javaHoverDetails(
            final ProjectAnalysisWorkspace.Snapshot snapshot,
            final Path path,
            final List<Token> tokens,
            final Token token,
            final SymbolIndex symbols) {
        final var details = new ArrayList<String>();
        final var ownerName = javaOwnerName(snapshot, path, tokens, symbols, token);
        if (ownerName != null) {
            final var javaClass = findJavaClass(snapshot, ownerName);
            if (javaClass != null) {
                for (final var method : javaClass.methods()) {
                    if (!method.isConstructor() && method.name().equals(token.lexeme())) {
                        details.add(javaMethodDetail(javaClass, method));
                    }
                }
                for (final var field : javaClass.fields()) {
                    if (field.name().equals(token.lexeme())) {
                        details.add(javaFieldDetail(javaClass, field));
                    }
                }
            }
            final var facade = externalClassDeclaration(snapshot, ownerName);
            if (facade != null) {
                final var facadeDetails = externalMemberDetails(facade, token.lexeme());
                if (!facadeDetails.isEmpty()) {
                    // The facade is the Zeron-facing declaration, so the binary signature only
                    // repeats it with host type names.
                    return new JavaHover(facadeDetails, true);
                }
            }
            return new JavaHover(details, false);
        }
        final var javaClass = javaClassForTypeToken(snapshot, path, symbols, tokens, token);
        if (javaClass == null) return new JavaHover(details, false);
        details.add(javaClassDetail(javaClass));
        final var facade = externalClassDeclaration(snapshot, javaClass.binaryName());
        if (facade != null) {
            details.add(
                    0, "external class " + simpleTypeName(facade.name().lexeme()) + " = " + facade.javaBinaryName());
        }
        return new JavaHover(details, false);
    }

    private static List<String> externalMemberDetails(final Stmt.ExternalClass facade, final String memberName) {
        final var details = new ArrayList<String>();
        for (final var method : facade.methods()) {
            if (!method.isPublic() || !method.name().lexeme().equals(memberName)) continue;
            details.add("external "
                    + SymbolIndex.signature(
                            method.name().lexeme(),
                            method.typeDescriptor(),
                            method.parameters().stream().map(Token::lexeme).toList()));
        }
        for (final var property : facade.staticProperties()) {
            if (!property.isPublic() || !property.name().lexeme().equals(memberName)) continue;
            details.add("external static property " + property.name().lexeme() + ": "
                    + TypeFormatter.format(property.type()));
        }
        return details;
    }

    private static Location javaDefinitionLocation(
            final ProjectAnalysisWorkspace.Snapshot snapshot,
            final Path path,
            final List<Token> tokens,
            final SymbolIndex symbols,
            final Token token) {
        final var ownerName = javaOwnerName(snapshot, path, tokens, symbols, token);
        if (ownerName != null) {
            final var facade = externalClassDeclaration(snapshot, ownerName);
            if (facade != null) {
                final var memberLocation = externalMemberLocation(snapshot, facade, token.lexeme());
                if (memberLocation != null) return memberLocation;
            }
            return JavaSourceLocator.locate(
                    snapshot.javaSourceRoots(), snapshot.javaSourceArchives(), ownerName, token.lexeme());
        }
        final var javaClass = javaClassForTypeToken(snapshot, path, symbols, tokens, token);
        if (javaClass == null) return null;
        final var sourceLocation = JavaSourceLocator.locate(
                snapshot.javaSourceRoots(), snapshot.javaSourceArchives(), javaClass.binaryName(), null);
        if (sourceLocation != null) return sourceLocation;
        final var facade = externalClassDeclaration(snapshot, javaClass.binaryName());
        return facade == null ? null : declarationLocation(snapshot, facade.name());
    }

    private static Location externalMemberLocation(
            final ProjectAnalysisWorkspace.Snapshot snapshot,
            final Stmt.ExternalClass facade,
            final String memberName) {
        for (final var method : facade.methods()) {
            if (method.isPublic() && method.name().lexeme().equals(memberName)) {
                final var location = declarationLocation(snapshot, method.name());
                if (location != null) return location;
            }
        }
        for (final var property : facade.staticProperties()) {
            if (property.isPublic() && property.name().lexeme().equals(memberName)) {
                final var location = declarationLocation(snapshot, property.name());
                if (location != null) return location;
            }
        }
        return null;
    }

    private static Location declarationLocation(final ProjectAnalysisWorkspace.Snapshot snapshot, final Token token) {
        if (token == null) return null;
        final var sourcePath = token.span().sourcePath();
        final var targetPath =
                sourcePath == null ? null : snapshot.filesByCompilerPath().get(sourcePath);
        final var targetText = targetPath == null ? null : snapshot.sourceText().get(targetPath);
        if (targetPath == null || targetText == null) return null;
        return new Location(targetPath.toUri().toString(), DocumentCoordinates.rangeOf(targetText, token));
    }

    private static String javaOwnerName(
            final ProjectAnalysisWorkspace.Snapshot snapshot,
            final Path path,
            final List<Token> tokens,
            final SymbolIndex symbols,
            final Token token) {
        final var index = tokens.indexOf(token);
        if (index <= 0) return null;
        final var dot = previousSignificantTokenIndex(tokens, index);
        if (dot < 0 || tokens.get(dot).type() != TokenType.DOT) return null;
        final var receiverIndex = previousSignificantTokenIndex(tokens, dot);
        if (receiverIndex < 0) return null;
        final var receiver = tokens.get(receiverIndex);
        if (receiver.type() != TokenType.IDENTIFIER && receiver.type() != TokenType.THIS) {
            return null;
        }
        final var resolution = snapshot.resolution().orElse(null);
        final var type = resolution == null ? null : resolution.referenceType(receiver);
        final var typeName = type == null ? null : binaryNameOf(type);
        if (findJavaClass(snapshot, typeName) != null) return typeName;
        final var javaClass = javaClassForTypeToken(snapshot, path, symbols, tokens, receiver);
        return javaClass == null ? null : javaClass.binaryName();
    }

    private static String binaryNameOf(final TypeDescriptor type) {
        final var base = unwrap(type);
        return switch (base) {
            case GenericDescriptor generic -> generic.baseType().name();
            case NominalDescriptor nominal -> nominal.name();
            default -> null;
        };
    }

    private static JavaClassPath.JavaClass javaClassForTypeToken(
            final ProjectAnalysisWorkspace.Snapshot snapshot,
            final Path path,
            final SymbolIndex symbols,
            final List<Token> tokens,
            final Token token) {
        if (token == null) return null;
        final var qualified = qualifiedNameEndingAt(tokens, token);
        if (qualified != null && qualified.indexOf('.') >= 0) {
            final var named = findJavaClass(snapshot, qualified);
            if (named != null) return named;
        }
        final var typeSymbol = symbols.resolveType(path, token);
        if (typeSymbol != null && typeSymbol.path() != null) {
            final var declaration = externalTypeDeclaration(snapshot, typeSymbol.qualifiedName());
            if (declaration != null) return findJavaClass(snapshot, declaration.javaBinaryName());
        }
        final var unit = symbols.unitFor(path);
        if (unit == null) return null;
        for (final var imported : unit.imports()) {
            if (imported.onDemand() || !imported.localName().equals(token.lexeme())) continue;
            final var importedClass = findJavaClass(snapshot, imported.qualifiedName());
            if (importedClass != null) return importedClass;
        }
        return null;
    }

    private static String qualifiedNameEndingAt(final List<Token> tokens, final Token token) {
        final var index = tokens.indexOf(token);
        if (index < 0) return null;
        var start = index;
        while (true) {
            final var dot = previousSignificantTokenIndex(tokens, start);
            if (dot < 0 || tokens.get(dot).type() != TokenType.DOT) break;
            final var name = previousSignificantTokenIndex(tokens, dot);
            if (name < 0 || tokens.get(name).type() != TokenType.IDENTIFIER) break;
            start = name;
        }
        final var qualified = new StringBuilder();
        for (var cursor = start; cursor <= index; cursor++) {
            final var candidate = tokens.get(cursor);
            if (candidate.type() != TokenType.IDENTIFIER) continue;
            if (!qualified.isEmpty()) qualified.append('.');
            qualified.append(candidate.lexeme());
        }
        return qualified.isEmpty() ? null : qualified.toString();
    }

    private static JavaClassPath.JavaClass findJavaClass(
            final ProjectAnalysisWorkspace.Snapshot snapshot, final String binaryName) {
        if (binaryName == null || binaryName.isEmpty()) return null;
        try {
            return snapshot.javaClassPath().find(binaryName);
        } catch (final JavaClassPath.MetadataException ignored2) {
            return null;
        }
    }

    private static Stmt.ExternalClass externalClassDeclaration(
            final ProjectAnalysisWorkspace.Snapshot snapshot, final String binaryName) {
        if (binaryName == null) return null;
        for (final var unit : snapshot.compilerUnits()) {
            for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                if (member.declaration() instanceof Stmt.ExternalClass external
                        && external.javaBinaryName().equals(binaryName)) return external;
            }
        }
        return null;
    }

    private static Stmt.ExternalClass externalTypeDeclaration(
            final ProjectAnalysisWorkspace.Snapshot snapshot, final String qualifiedName) {
        for (final var unit : snapshot.compilerUnits()) {
            for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                if (!(member.declaration() instanceof Stmt.ExternalClass external)) continue;
                final var name = simpleTypeName(external.name().lexeme());
                final var qualified = unit.packageName().isEmpty() ? name : unit.packageName() + "." + name;
                if (qualified.equals(qualifiedName)) return external;
            }
        }
        return null;
    }

    private static List<CompletionItem> javaMemberCompletion(
            final ProjectAnalysisWorkspace.Snapshot snapshot,
            final JavaClassPath.JavaClass javaClass,
            final boolean staticContext,
            final String prefix) {
        final var facade = externalClassDeclaration(snapshot, javaClass.binaryName());
        return facade == null
                ? javaClassCompletion(javaClass, staticContext, prefix)
                : externalClassCompletion(facade, staticContext, prefix);
    }

    private static List<CompletionItem> externalClassCompletion(
            final Stmt.ExternalClass declaration, final boolean staticContext, final String prefix) {
        final var owner = simpleTypeName(declaration.name().lexeme());
        final var items = new ArrayList<CompletionItem>();
        if (staticContext) {
            for (final var constructor : declaration.constructors()) {
                if (!constructor.isPublic() || !"new".startsWith(prefix)) continue;
                final var item = new CompletionItem(
                        "new" + parameterList(constructor.parameters(), constructor.parameterTypes()));
                item.setInsertText("new");
                item.setDetail("&" + owner);
                item.setKind(CompletionItemKind.Constructor);
                item.setSortText("0new");
                items.add(item);
            }
        }
        for (final var method : declaration.methods()) {
            if (!method.isPublic()
                    || method.isStatic() != staticContext
                    || !method.name().lexeme().startsWith(prefix)) continue;
            items.add(completionItemForMethod(method.name().lexeme(), method.typeDescriptor(), method.parameters()));
        }
        if (staticContext) {
            for (final var property : declaration.staticProperties()) {
                if (!property.isPublic() || !property.name().lexeme().startsWith(prefix)) continue;
                final var item = new CompletionItem(property.name().lexeme());
                item.setInsertText(property.name().lexeme());
                item.setDetail(TypeFormatter.format(property.type()));
                item.setKind(CompletionItemKind.Property);
                items.add(item);
            }
        }
        return List.copyOf(items);
    }

    private static String parameterList(final List<Token> names, final List<TypeDescriptor> types) {
        final var parameters = new ArrayList<String>();
        for (var index = 0; index < types.size(); index++) {
            final var name = index < names.size() ? names.get(index).lexeme() + ": " : "";
            parameters.add(name + TypeFormatter.format(types.get(index)));
        }
        return parameters.stream().collect(java.util.stream.Collectors.joining(", ", "(", ")"));
    }

    private static List<CompletionItem> javaClassCompletion(
            final JavaClassPath.JavaClass javaClass, final boolean staticContext, final String prefix) {
        final var owner = simpleTypeName(javaClass.binaryName());
        final var items = new ArrayList<CompletionItem>();
        for (final var method : javaClass.methods()) {
            if (method.isConstructor()) {
                if (!staticContext || !"new".startsWith(prefix)) continue;
                final var parameters = javaParameters(method);
                if (parameters == null) continue;
                final var item = new CompletionItem("new"
                        + parameters.stream()
                                .map(TypeFormatter::format)
                                .collect(java.util.stream.Collectors.joining(", ", "(", ")")));
                item.setInsertText("new");
                item.setDetail("&" + owner);
                item.setKind(CompletionItemKind.Constructor);
                item.setSortText("0new");
                items.add(item);
                continue;
            }
            if (method.isStatic() != staticContext
                    || method.hasGenericSignature()
                    || !method.name().startsWith(prefix)) continue;
            final var parameters = javaParameters(method);
            final var returnType =
                    JavaTypeMapping.toZeronReturnType(method.descriptor().returnType());
            if (parameters == null || returnType == null) continue;
            final var item = new CompletionItem(method.name()
                    + parameters.stream()
                            .map(TypeFormatter::format)
                            .collect(java.util.stream.Collectors.joining(", ", "(", ")")));
            item.setInsertText(method.name());
            item.setDetail(TypeFormatter.format(returnType));
            item.setKind(CompletionItemKind.Method);
            item.setSortText("1" + method.name());
            items.add(item);
        }
        for (final var field : javaClass.fields()) {
            if (field.isStatic() != staticContext || !field.name().startsWith(prefix)) continue;
            final var type = JavaTypeMapping.toZeronType(field.descriptor());
            if (type == null) continue;
            final var item = new CompletionItem(field.name());
            item.setInsertText(field.name());
            item.setDetail(TypeFormatter.format(type));
            item.setKind(CompletionItemKind.Property);
            item.setSortText("1" + field.name());
            items.add(item);
        }
        return List.copyOf(items);
    }

    private static List<TypeDescriptor> javaParameters(final JavaClassPath.JavaMethod method) {
        final var parameters = new ArrayList<TypeDescriptor>();
        for (var index = 0; index < method.descriptor().parameterCount(); index++) {
            final var mapped =
                    JavaTypeMapping.toZeronMethodType(method.descriptor().parameterType(index));
            if (mapped == null) return null;
            parameters.add(mapped);
        }
        return List.copyOf(parameters);
    }

    private static String javaClassDetail(final JavaClassPath.JavaClass javaClass) {
        return "external " + (javaClass.isInterface() ? "interface " : "class ") + javaClass.binaryName();
    }

    private static String javaMethodDetail(final JavaClassPath.JavaClass owner, final JavaClassPath.JavaMethod method) {
        final var parameters = new StringBuilder();
        for (var index = 0; index < method.descriptor().parameterCount(); index++) {
            if (index > 0) parameters.append(", ");
            parameters.append(javaTypeName(method.descriptor().parameterType(index)));
        }
        final var prefix = method.isConstructor()
                ? "java constructor "
                : "external " + (method.isStatic() ? "static " : "") + "fn ";
        final var signature = prefix + owner.binaryName()
                + (method.isConstructor() ? "" : "." + method.name())
                + "(" + parameters + ")";
        final var result = method.isConstructor()
                ? signature + " -> &" + owner.binaryName()
                : signature + " -> " + javaTypeName(method.descriptor().returnType());
        return method.exceptionTypes().isEmpty()
                ? result
                : result + " throws " + String.join(", ", method.exceptionTypes());
    }

    private static String javaFieldDetail(final JavaClassPath.JavaClass owner, final JavaClassPath.JavaField field) {
        return "java " + (field.isStatic() ? "static " : "") + "field "
                + owner.binaryName() + "." + field.name() + ": "
                + javaTypeName(field.descriptor());
    }

    private static String javaTypeName(final ClassDesc type) {
        if (type.isArray()) return javaTypeName(type.componentType()) + "[]";
        final var descriptor = type.descriptorString();
        return switch (descriptor) {
            case "V" -> "void";
            case "I" -> "int";
            case "J" -> "long";
            case "B" -> "byte";
            case "D" -> "double";
            case "F" -> "float";
            case "Z" -> "boolean";
            case "C" -> "char";
            case "S" -> "short";
            default ->
                descriptor.startsWith("L") && descriptor.endsWith(";")
                        ? descriptor.substring(1, descriptor.length() - 1).replace('/', '.')
                        : type.displayName();
        };
    }

    private static final class SymbolIndex {
        private final Map<String, List<Symbol>> byName = new LinkedHashMap<>();
        private final Map<String, List<Symbol>> byQualifiedName = new LinkedHashMap<>();
        private final Map<String, Symbol> annotationsByQualifiedName = new LinkedHashMap<>();
        private final Map<Token, Symbol> byToken = new IdentityHashMap<>();
        private final Map<Token, Token> witnessRequirementTokens = new IdentityHashMap<>();
        private final Map<Token, Symbol> witnessSourceTokens = new IdentityHashMap<>();
        private final Map<Path, CompilationUnit> unitsByPath = new LinkedHashMap<>();
        private final Map<Path, String> packagesByPath = new LinkedHashMap<>();
        private final Map<String, String> modelDetailsByGeneratedClassName = new LinkedHashMap<>();
        private final Map<String, String> namespacesByOwner = new LinkedHashMap<>();
        private final Map<String, String> bundledEffectDetails = new LinkedHashMap<>();
        private final Map<String, String> effectAliasDetails = new LinkedHashMap<>();
        private final Map<String, List<String>> parameterNamesByQualifiedName = new LinkedHashMap<>();
        private final Map<Token, TypeParameterDescriptor> typeParametersByToken = new IdentityHashMap<>();
        private final List<TypeParameterScope> typeParameterScopes = new ArrayList<>();
        private final Map<Token, Symbol> localSymbols = new IdentityHashMap<>();
        private final ProjectAnalysisWorkspace.Snapshot snapshot;

        boolean isLocal(final Symbol symbol) {
            return symbol != null && symbol.token() != null && localSymbols.get(symbol.token()) == symbol;
        }

        private record TypeParameterScope(
                Path path, String name, TypeParameterDescriptor parameter, int start, int end) {}

        private record Owner(String packageName, String namespace) {}

        private Owner owner(final String qualifiedOwner, final ResolutionResult resolution) {
            final var ownerPackage = resolution.typePackages().get(qualifiedOwner);
            if (ownerPackage != null) {
                return new Owner(
                        ownerPackage, qualifiedOwner.substring(ownerPackage.isEmpty() ? 0 : ownerPackage.length() + 1));
            }
            final var namespace = namespacesByOwner.get(qualifiedOwner);
            if (namespace != null) {
                return new Owner(
                        qualifiedOwner.length() == namespace.length()
                                ? ""
                                : qualifiedOwner.substring(0, qualifiedOwner.length() - namespace.length() - 1),
                        namespace);
            }
            return new Owner(qualifiedOwner, null);
        }

        private record Symbol(
                String name,
                String qualifiedName,
                String packageName,
                String namespaceName,
                String detail,
                CompletionItemKind kind,
                Token token,
                Path path,
                boolean isPublic,
                String completionLabel,
                String completionDetail) {
            private Symbol(
                    final String name,
                    final String qualifiedName,
                    final String packageName,
                    final String namespaceName,
                    final String detail,
                    final CompletionItemKind kind,
                    final Token token,
                    final Path path,
                    final boolean isPublic) {
                this(
                        name,
                        qualifiedName,
                        packageName,
                        namespaceName,
                        detail,
                        kind,
                        token,
                        path,
                        isPublic,
                        name,
                        detail);
            }

            private Symbol(
                    final String name,
                    final String qualifiedName,
                    final String packageName,
                    final String namespaceName,
                    final String detail,
                    final CompletionItemKind kind,
                    final Token token,
                    final Path path,
                    final boolean isPublic,
                    final String completionLabel) {
                this(
                        name,
                        qualifiedName,
                        packageName,
                        namespaceName,
                        detail,
                        kind,
                        token,
                        path,
                        isPublic,
                        completionLabel,
                        detail);
            }
        }

        SymbolIndex(final ProjectAnalysisWorkspace.Snapshot snapshot, final Path documentPath) {
            this.snapshot = snapshot;
            for (final var library : snapshot.libraries()) {
                for (final var declaration : library.declarations()) {
                    if (!(declaration instanceof ZeronLibraryIndex.NamespacedDeclaration namespaced)
                            || namespaced.namespaceName() == null) continue;
                    final var qualifiedName = namespaced.qualifiedName();
                    final var separator = qualifiedName.lastIndexOf('.');
                    if (separator > 0) {
                        namespacesByOwner.putIfAbsent(
                                qualifiedName.substring(0, separator), namespaced.namespaceName());
                    }
                }
            }
            for (final var unit : snapshot.units()) {
                final var path = snapshot.filesByCompilerPath().get(unit.sourcePath());
                if (path != null) indexUnitAtPath(unit, path);
            }
            // A compiled library exports each effect-row alias as an already expanded row, so its
            // hover text can be recovered without the declaration source.
            for (final var library : snapshot.libraries()) {
                for (final var declaration : library.declarations()) {
                    if (!(declaration instanceof ZeronLibraryIndex.EffectAliasExport alias)) continue;
                    final var name = simpleTypeName(alias.qualifiedName());
                    effectAliasDetails.putIfAbsent(name, formatEffectAliasDetail(name, alias.expansion()));
                }
            }
            // Bundled standard-library units are compiled but are not project units. Index them
            // when the request targets one of their sources so an editor preview can hover and
            // navigate; project documents keep the unresolved-call-site hover they already have.
            // The preview units are the ones scanned into this snapshot, so their tokens match the
            // document's tokens even when compilation uses the compiled library.
            if (isBundledSourceDocument(snapshot, documentPath)) {
                for (final var unit : snapshot.previewUnits()) {
                    if (!StandardLibrary.isBundledSourcePath(unit.sourcePath())) continue;
                    final var path = snapshot.filesByCompilerPath().get(unit.sourcePath());
                    if (path != null) indexUnitAtPath(unit, path);
                }
            }
            // The compiled library exposes effects as declarations, but a project hover cannot
            // reach their source details. Keep the bundled declaration text so an effect name in a
            // `performs` clause still explains itself before the editor opens the preview.
            for (final var unit : snapshot.previewUnits()) {
                for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                    if (member.declaration() instanceof Stmt.ClassDecl clazz && clazz.isEffect()) {
                        bundledEffectDetails.putIfAbsent(
                                simpleTypeName(clazz.name().lexeme()),
                                "effect " + simpleTypeName(clazz.name().lexeme())
                                        + formatTypeParameters(clazz.typeParameters())
                                        + (clazz.responseType() == null
                                                ? ""
                                                : " responds " + TypeFormatter.format(clazz.responseType())));
                    } else if (member.declaration() instanceof Stmt.EffectAliasDecl alias) {
                        final var name = simpleTypeName(alias.name().lexeme());
                        effectAliasDetails.putIfAbsent(
                                name,
                                formatEffectAliasDetail(
                                        name, alias.isResolved() ? alias.expansion() : alias.members()));
                    }
                }
            }
            indexAnnotationReferences();
            indexWitnessReferences();
            snapshot.resolution().ifPresent(this::indexResolvedValues);
            snapshot.resolution().ifPresent(this::indexResolvedExtensions);
            snapshot.resolution().ifPresent(this::indexResolvedFunctions);
            snapshot.memberCatalog().ifPresent(this::indexCatalogTypes);
            addCodeModelTypes();
            indexTokenBindings();
            snapshot.resolution().ifPresent(this::indexResolvedLocals);
        }

        private void indexCatalogTypes(final PublicMemberCatalog catalog) {
            for (final var qualifiedName : catalog.typeNames()) {
                if (byQualifiedName.containsKey(qualifiedName)) continue;
                final var split = splitQualifiedName(qualifiedName);
                final var declaration =
                        catalog.findTypeDeclaration(qualifiedName).orElse(null);
                final var detail =
                        declaration == null ? codeModelTypeDetail(split[0], split[1]) : catalogTypeDetail(declaration);
                add(new Symbol(
                        split[1],
                        qualifiedName,
                        split[0],
                        null,
                        detail,
                        CompletionItemKind.Class,
                        null,
                        null,
                        true,
                        split[1],
                        detail));
            }
        }

        private static String catalogTypeDetail(final PublicMemberCatalog.TypeDeclaration declaration) {
            final var name = simpleTypeName(declaration.qualifiedName());
            final var typeParameters = formatCatalogTypeParameters(declaration.typeParameters());
            return switch (declaration.kind()) {
                case CLASS -> (declaration.immutable() ? "immutable " : "") + "class " + name + typeParameters;
                case CONTRACT -> "contract " + name + typeParameters;
                case SUM, PRODUCT -> "type " + name + typeParameters;
                case NEWTYPE -> "newtype " + name + typeParameters;
            };
        }

        private static String formatCatalogTypeParameters(final List<PublicMemberCatalog.TypeParameter> parameters) {
            if (parameters.isEmpty()) return "";
            return parameters.stream()
                    .map(parameter -> {
                        final var bounds = new ArrayList<String>();
                        for (int index = 0; index < parameter.bounds().size(); index++) {
                            bounds.add((parameter.isCanonicalBound(index) ? "canonical " : "")
                                    + LspFeatures.formatType(parameter.bounds().get(index)));
                        }
                        final var markers = new ArrayList<String>();
                        if (parameter.admitsNullableArguments()) markers.add("nullable");
                        if (parameter.admitsMutableArguments()) markers.add("mutable");
                        if (parameter.effectKind()) markers.add("effect");
                        if (parameter.effectRowKind()) markers.add("effect...");
                        return parameter.name()
                                + (bounds.isEmpty() ? "" : ": " + String.join(" + ", bounds))
                                + (markers.isEmpty() ? "" : " admits " + String.join(" + ", markers));
                    })
                    .collect(java.util.stream.Collectors.joining(", ", "<", ">"));
        }

        private void indexResolvedValues(final ResolutionResult resolution) {
            for (final var entry : resolution.topLevelValueSymbols().entrySet()) {
                final var declaration = entry.getKey();
                final var symbolToken = entry.getValue();
                if (byToken.containsKey(symbolToken)) continue;
                final var name = declaration.name().lexeme();
                final var qualifiedName = symbolToken.lexeme();
                final var owner = qualifiedName.endsWith("." + name)
                        ? qualifiedName.substring(0, qualifiedName.length() - name.length() - 1)
                        : "";
                final var ownerInfo = owner(owner, resolution);
                final var packageName = ownerInfo.packageName();
                final var namespace = ownerInfo.namespace();
                final var detail = "value " + name + ": " + TypeFormatter.format(declaration.type());
                final var symbol = new Symbol(
                        name,
                        qualifiedName,
                        packageName,
                        namespace,
                        detail,
                        CompletionItemKind.Variable,
                        symbolToken,
                        null,
                        declaration.isPublic(),
                        name,
                        TypeFormatter.format(declaration.type()));
                add(symbol);
                byToken.put(symbolToken, symbol);
            }
        }

        private void indexTokenBindings() {
            for (final var entry : snapshot.tokens().entrySet()) {
                final var path = entry.getKey();
                final var tokens = entry.getValue();
                for (var index = 0; index < tokens.size(); index++) {
                    if (tokens.get(index).type() != TokenType.IDENTIFIER
                            || !tokens.get(index).lexeme().equals("matches")) continue;
                    if (index + 1 >= tokens.size() || tokens.get(index + 1).type() != TokenType.IDENTIFIER) continue;
                    var open = -1;
                    for (var cursor = index + 1; cursor < tokens.size(); cursor++) {
                        final var type = tokens.get(cursor).type();
                        if (type == TokenType.LEFT_PAREN) {
                            open = cursor;
                            break;
                        }
                        if (type == TokenType.SEMICOLON
                                || type == TokenType.LEFT_BRACE
                                || type == TokenType.RIGHT_BRACE) break;
                    }
                    if (open < 0) continue;
                    var depth = 0;
                    for (var cursor = open; cursor < tokens.size(); cursor++) {
                        final var token = tokens.get(cursor);
                        final var type = token.type();
                        if (type == TokenType.LEFT_PAREN) {
                            depth++;
                            continue;
                        }
                        if (type == TokenType.RIGHT_PAREN) {
                            depth--;
                            if (depth == 0) break;
                            continue;
                        }
                        if (type != TokenType.IDENTIFIER
                                || depth == 0
                                || token.lexeme().equals("_")) continue;
                        final var next = cursor + 1 < tokens.size()
                                ? tokens.get(cursor + 1).type()
                                : TokenType.EOF;
                        if (next == TokenType.LEFT_PAREN || next == TokenType.DOT) continue;
                        final var symbol = new Symbol(
                                token.lexeme(),
                                token.lexeme(),
                                packagesByPath.getOrDefault(path, ""),
                                null,
                                "value " + token.lexeme(),
                                CompletionItemKind.Variable,
                                token,
                                path,
                                false,
                                token.lexeme(),
                                "");
                        if (byToken.putIfAbsent(token, symbol) == null) {
                            localSymbols.put(token, symbol);
                        }
                    }
                }
            }
        }

        private void indexResolvedLocals(final ResolutionResult resolution) {
            for (final var entry : resolution.referenceTargets().entrySet()) {
                final var target = entry.getValue();
                if (byToken.containsKey(target) && !localSymbols.containsKey(target)) continue;
                final var span = target.span();
                final var sourcePath = span == null ? null : span.sourcePath();
                if (sourcePath == null) continue;
                final var path = snapshot.filesByCompilerPath().get(sourcePath);
                if (path == null) continue;
                final var type = resolution.referenceType(entry.getKey());
                if (type == null) continue;
                final var formattedType = formatHoverType(type, resolution);
                final var symbol = new Symbol(
                        target.lexeme(),
                        target.lexeme(),
                        packagesByPath.getOrDefault(path, ""),
                        null,
                        "value " + target.lexeme() + ": " + formattedType,
                        CompletionItemKind.Variable,
                        target,
                        path,
                        false,
                        target.lexeme(),
                        formattedType);
                byToken.put(target, symbol);
                localSymbols.put(target, symbol);
            }
        }

        List<CompletionItem> lexicalCompletions(
                final Path path, final List<Token> tokens, final int offset, final String prefix) {
            final var items = new LinkedHashMap<String, CompletionItem>();
            final var bracePairs = bracePairs(tokens);
            for (final var symbol : localSymbols.values()) {
                if (!symbol.path().equals(path) || !symbol.name().startsWith(prefix)) continue;
                final var start = symbol.token().span().start().offset();
                if (start == null || start >= offset) continue;
                final var block = innermostBrace(bracePairs, start);
                if (block == null || offset > block[3]) continue;
                final var item = new CompletionItem(symbol.completionLabel());
                item.setKind(CompletionItemKind.Variable);
                item.setDetail(symbol.completionDetail());
                item.setSortText("0" + symbol.name());
                items.putIfAbsent(symbol.name(), item);
            }
            final var owner = enclosingReceiverOwner(path, tokens, bracePairs, offset);
            if (owner instanceof Stmt.ClassDecl declaration) {
                declaration
                        .fields()
                        .forEach(field -> addMemberCompletion(
                                items, field.name(), field.type(), CompletionItemKind.Field, prefix));
                declaration
                        .dataComponents()
                        .forEach(component -> addMemberCompletion(
                                items, component.name(), component.type(), CompletionItemKind.Field, prefix));
                declaration
                        .properties()
                        .forEach(property -> addMemberCompletion(
                                items, property.name(), property.type(), CompletionItemKind.Property, prefix));
            } else if (owner instanceof Stmt.ContractDecl declaration) {
                declaration
                        .properties()
                        .forEach(property -> addMemberCompletion(
                                items, property.name(), property.type(), CompletionItemKind.Property, prefix));
            }
            return List.copyOf(items.values());
        }

        private static void addMemberCompletion(
                final Map<String, CompletionItem> items,
                final Token name,
                final TypeDescriptor type,
                final CompletionItemKind kind,
                final String prefix) {
            if (!name.lexeme().startsWith(prefix)) return;
            final var item = new CompletionItem(name.lexeme());
            item.setKind(kind);
            item.setDetail("this." + name.lexeme() + ": " + TypeFormatter.format(type));
            item.setSortText("0" + name.lexeme());
            items.putIfAbsent(name.lexeme(), item);
        }

        private Stmt enclosingReceiverOwner(
                final Path path, final List<Token> tokens, final List<int[]> bracePairs, final int offset) {
            Stmt owner = null;
            var ownerWidth = Integer.MAX_VALUE;
            for (final var pair : bracePairs) {
                if (pair[2] >= offset || offset > pair[3]) continue;
                final var width = pair[3] - pair[2];
                if (width >= ownerWidth) continue;
                final var name = receiverOwnerName(tokens, pair[0]);
                if (name == null) continue;
                final var declaration = sourceType(path, name.lexeme());
                if (declaration == null) continue;
                owner = declaration;
                ownerWidth = width;
            }
            return owner;
        }

        private static Token receiverOwnerName(final List<Token> tokens, final int openBrace) {
            for (var index = openBrace - 1; index >= 0; index--) {
                final var type = tokens.get(index).type();
                if (type == TokenType.LEFT_BRACE || type == TokenType.RIGHT_BRACE || type == TokenType.SEMICOLON)
                    return null;
                if (type != TokenType.CLASS && type != TokenType.CONTRACT) continue;
                for (var nameIndex = index + 1; nameIndex < openBrace; nameIndex++) {
                    if (tokens.get(nameIndex).type() == TokenType.IDENTIFIER) {
                        return tokens.get(nameIndex);
                    }
                }
                return null;
            }
            return null;
        }

        private static List<int[]> bracePairs(final List<Token> tokens) {
            final var opens = new ArrayDeque<Integer>();
            final var pairs = new ArrayList<int[]>();
            for (var index = 0; index < tokens.size(); index++) {
                final var type = tokens.get(index).type();
                if (type == TokenType.LEFT_BRACE) {
                    opens.push(index);
                } else if (type == TokenType.RIGHT_BRACE && !opens.isEmpty()) {
                    final var open = opens.pop();
                    pairs.add(new int[] {
                        open,
                        index,
                        tokens.get(open).span().start().offset(),
                        tokens.get(index).span().start().offset()
                    });
                }
            }
            return pairs;
        }

        private static int[] innermostBrace(final List<int[]> bracePairs, final int offset) {
            int[] innermost = null;
            for (final var pair : bracePairs) {
                if (pair[2] >= offset || offset > pair[3]) continue;
                if (innermost == null || pair[3] - pair[2] < innermost[3] - innermost[2]) {
                    innermost = pair;
                }
            }
            return innermost;
        }

        private void indexResolvedExtensions(final ResolutionResult resolution) {
            for (final var extension : resolution.extensions()) {
                if (byToken.containsKey(extension.name())) continue;
                final var qualifiedName =
                        resolution.functionNamesByDeclaration().get(extension.name());
                if (qualifiedName == null) continue;
                final var separator = qualifiedName.lastIndexOf('.');
                final var owner = separator < 0 ? "" : qualifiedName.substring(0, separator);
                final var ownerInfo = owner(owner, resolution);
                final var packageName = ownerInfo.packageName();
                final var namespace = ownerInfo.namespace();
                final var parameterNames =
                        extension.parameters().stream().map(Token::lexeme).toList();
                recordParameterNames(qualifiedName, parameterNames);
                final var symbol = new Symbol(
                        extension.name().lexeme(),
                        qualifiedName,
                        packageName,
                        namespace,
                        "extension on " + TypeFormatter.format(extension.receiverType())
                                + ":\n"
                                + signature(extension.name().lexeme(), extension.typeDescriptor(), parameterNames),
                        extension.property() ? CompletionItemKind.Property : CompletionItemKind.Method,
                        extension.name(),
                        null,
                        extension.isPublic(),
                        extension.property()
                                ? extension.name().lexeme()
                                : callableLabel(
                                        extension.name().lexeme(),
                                        extension.typeDescriptor(),
                                        extension.parameters().stream()
                                                .skip(1)
                                                .map(Token::lexeme)
                                                .toList()),
                        TypeFormatter.format(extension.typeDescriptor().returnType()));
                add(symbol);
                byToken.put(extension.name(), symbol);
            }
        }

        private void indexResolvedFunctions(final ResolutionResult resolution) {
            for (final var entry : resolution.functionNamesByDeclaration().entrySet()) {
                final var declarationToken = entry.getKey();
                if (byToken.containsKey(declarationToken)) continue;
                final var qualifiedName = entry.getValue();
                final var symbolToken = resolution.functionSymbolToken(qualifiedName);
                if (symbolToken == null || !resolution.globalSymbolTable().containsFunction(symbolToken)) continue;
                final var binding = resolution.globalSymbolTable().getFunction(symbolToken);
                final var functionType = (FunctionDescriptor) binding.type();
                final var declaration = resolution.globalSymbolTable().declarationOf(binding);
                final var isPublic = declaration instanceof Stmt.FunctionDeclaration function && function.isPublic();
                final var separator = qualifiedName.lastIndexOf('.');
                if (separator < 0) continue;
                final var ownerInfo = owner(qualifiedName.substring(0, separator), resolution);
                final var packageName = ownerInfo.packageName();
                final var namespace = ownerInfo.namespace();
                final var parameterNames = declaration instanceof Stmt.FunctionDeclaration function
                        ? function.parameters().stream().map(Token::lexeme).toList()
                        : List.<String>of();
                recordParameterNames(qualifiedName, parameterNames);
                final var predicatePrefix =
                        declaration instanceof Stmt.Function function && function.predicate() ? "predicate " : "";
                add(new Symbol(
                        declarationToken.lexeme(),
                        qualifiedName,
                        packageName,
                        namespace,
                        predicatePrefix + signature(declarationToken.lexeme(), functionType, parameterNames),
                        CompletionItemKind.Function,
                        declarationToken,
                        null,
                        isPublic,
                        callableLabel(declarationToken.lexeme(), functionType, parameterNames),
                        TypeFormatter.format(functionType.returnType())));
            }
        }

        private static boolean isBundledSourceDocument(
                final ProjectAnalysisWorkspace.Snapshot snapshot, final Path documentPath) {
            if (documentPath == null) return false;
            return snapshot.filesByCompilerPath().entrySet().stream()
                    .anyMatch(entry -> StandardLibrary.isBundledSourcePath(entry.getKey())
                            && entry.getValue().equals(documentPath));
        }

        private void indexUnitAtPath(final CompilationUnit unit, final Path path) {
            if (unitsByPath.putIfAbsent(path, unit) != null) return;
            packagesByPath.put(path, unit.packageName());
            indexUnit(unit, path);
        }

        private void indexUnit(final CompilationUnit unit, final Path path) {
            final var witnessMethods = new IdentityHashMap<Token, String>();
            final var indexedWitnesses =
                    java.util.Collections.newSetFromMap(new IdentityHashMap<Stmt.Witness, Boolean>());
            for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                if (member.declaration() instanceof Stmt.Witness witness && indexedWitnesses.add(witness)) {
                    indexWitnessMethods(witness, witness.targetType(), witnessMethods);
                } else if (member.declaration() instanceof Stmt.ClassDecl declaration) {
                    declaration.higherKindedImplementations().forEach(witness -> {
                        if (indexedWitnesses.add(witness)) {
                            indexWitnessMethods(witness, witness.targetType(), witnessMethods);
                        }
                    });
                }
            }
            for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                final var declaration = member.declaration();
                final var namespace = member.namespaceName();
                indexTypeParameterDeclarations(declaration, path);
                if (declaration instanceof Stmt.AnnotationDeclaration value) {
                    final var qualified = namespace == null
                            ? qualify(unit.packageName(), value.name().lexeme())
                            : NamespaceMembers.qualifiedName(
                                    unit.packageName(), namespace, value.name().lexeme());
                    final var targets =
                            value.targets().stream().map(Enum::name).collect(java.util.stream.Collectors.joining(", "));
                    final var symbol = new Symbol(
                            value.name().lexeme(),
                            qualified,
                            unit.packageName(),
                            namespace,
                            "annotation @" + value.name().lexeme() + " on " + targets,
                            CompletionItemKind.Interface,
                            value.name(),
                            path,
                            value.isPublic());
                    annotationsByQualifiedName.putIfAbsent(qualified, symbol);
                    byToken.put(value.name(), symbol);
                } else if (declaration instanceof Stmt.ClassDecl value) {
                    if (value.isEffect()) {
                        final var typeParameters = formatTypeParameters(value.typeParameters());
                        final var response = value.responseType() == null
                                ? ""
                                : " responds " + TypeFormatter.format(value.responseType());
                        addType(
                                value.name(),
                                unit.packageName(),
                                value.isPublic(),
                                path,
                                "effect",
                                typeParameters,
                                "effect " + simpleTypeName(value.name().lexeme()) + typeParameters + response);
                    } else {
                        final var implementations = java.util.stream.Stream.concat(
                                        value.contractUses().stream(), value.higherKindedContractUses().stream())
                                .map(contractUse -> formatContractUse(contractUse, unit))
                                .collect(java.util.stream.Collectors.joining(", "));
                        final var typeParameters = formatTypeParameters(value.typeParameters());
                        final var components = value.dataClass()
                                ? value.dataComponents().stream()
                                        .map(component -> component.name().lexeme() + ": "
                                                + TypeFormatter.format(component.type()))
                                        .collect(java.util.stream.Collectors.joining(", ", "(", ")"))
                                : "";
                        final var declarationKind = (value.immutable() ? "immutable " : "")
                                + (value.dataClass() ? "data class " : "class ");
                        addType(
                                value.name(),
                                unit.packageName(),
                                value.isPublic(),
                                path,
                                value.dataClass() ? "data class" : "class",
                                typeParameters,
                                declarationKind
                                        + simpleTypeName(value.name().lexeme())
                                        + typeParameters
                                        + components
                                        + (implementations.isBlank() ? "" : " is ")
                                        + implementations);
                    }
                    if (value.constructor() != null) {
                        final var ownerType = value.typeParameters().isEmpty()
                                ? TypeDescriptor.ofName(value.name().lexeme())
                                : TypeDescriptor.genericOf(
                                        TypeDescriptor.ofName(value.name().lexeme()),
                                        value.typeParameters().stream()
                                                .map(parameter -> (TypeDescriptor) parameter)
                                                .toList());
                        final var constructorType = TypeDescriptor.genericFunctionOf(
                                "new",
                                new ReferenceDescriptor(ownerType),
                                value.canonicalConstructorTypes(),
                                value.typeParameters());
                        addConstructor(
                                value.constructor().name(),
                                constructorType,
                                unit.packageName(),
                                value.name().lexeme(),
                                path,
                                value.constructor().isPublic());
                    }
                    value.methods().stream()
                            .filter(Stmt.Method::isPublic)
                            .forEach(method -> addMethod(
                                    method.name(),
                                    method.typeDescriptor(),
                                    unit.packageName(),
                                    value.name().lexeme(),
                                    path,
                                    method.parameters().stream()
                                            .map(Token::lexeme)
                                            .toList()));
                    value.fields()
                            .forEach(field -> byToken.putIfAbsent(
                                    field.name(),
                                    new Symbol(
                                            field.name().lexeme(),
                                            value.name().lexeme() + "."
                                                    + field.name().lexeme(),
                                            unit.packageName(),
                                            null,
                                            "field " + field.name().lexeme() + ": "
                                                    + TypeFormatter.format(field.type()),
                                            CompletionItemKind.Field,
                                            field.name(),
                                            path,
                                            false,
                                            field.name().lexeme(),
                                            TypeFormatter.format(field.type()))));
                    value.dataComponents()
                            .forEach(component -> byToken.putIfAbsent(
                                    component.name(),
                                    new Symbol(
                                            component.name().lexeme(),
                                            value.name().lexeme() + "."
                                                    + component.name().lexeme(),
                                            unit.packageName(),
                                            null,
                                            "field " + component.name().lexeme() + ": "
                                                    + TypeFormatter.format(component.type()),
                                            CompletionItemKind.Field,
                                            component.name(),
                                            path,
                                            false,
                                            component.name().lexeme(),
                                            TypeFormatter.format(component.type()))));
                    value.properties().stream()
                            .filter(Stmt.Property::isPublic)
                            .forEach(property -> add(new Symbol(
                                    property.name().lexeme(),
                                    value.name().lexeme() + "."
                                            + property.name().lexeme(),
                                    unit.packageName(),
                                    null,
                                    "property " + property.name().lexeme() + ": "
                                            + TypeFormatter.format(property.type()),
                                    CompletionItemKind.Property,
                                    property.name(),
                                    path,
                                    true,
                                    property.name().lexeme(),
                                    TypeFormatter.format(property.type()))));
                    value.patterns().stream()
                            .filter(Stmt.Pattern::isPublic)
                            .forEach(pattern -> add(new Symbol(
                                    pattern.name().lexeme(),
                                    value.name().lexeme() + "." + pattern.name().lexeme(),
                                    unit.packageName(),
                                    null,
                                    "pattern " + pattern.name().lexeme()
                                            + pattern.outputs().stream()
                                                    .map(output -> output.name().lexeme() + ": "
                                                            + TypeFormatter.format(output.type()))
                                                    .collect(java.util.stream.Collectors.joining(", ", "(", ")")),
                                    CompletionItemKind.Method,
                                    pattern.name(),
                                    path,
                                    true,
                                    pattern.name().lexeme() + "(...)",
                                    pattern.name().lexeme() + "(...)")));
                    value.properties().stream()
                            .filter(property -> !property.isPublic())
                            .forEach(property -> byToken.putIfAbsent(
                                    property.name(),
                                    new Symbol(
                                            property.name().lexeme(),
                                            value.name().lexeme() + "."
                                                    + property.name().lexeme(),
                                            unit.packageName(),
                                            null,
                                            "property " + property.name().lexeme() + ": "
                                                    + TypeFormatter.format(property.type()),
                                            CompletionItemKind.Property,
                                            property.name(),
                                            path,
                                            false,
                                            property.name().lexeme(),
                                            TypeFormatter.format(property.type()))));
                    value.namedConstructors()
                            .forEach(constructor -> addConstructor(
                                    constructor.name(),
                                    constructor.typeDescriptor(),
                                    unit.packageName(),
                                    value.name().lexeme(),
                                    path,
                                    constructor.isPublic()));
                } else if (declaration instanceof Stmt.EffectAliasDecl value) {
                    final var name = simpleTypeName(value.name().lexeme());
                    final var detail =
                            formatEffectAliasDetail(name, value.isResolved() ? value.expansion() : value.members());
                    addType(value.name(), unit.packageName(), value.isPublic(), path, "effect alias", "", detail);
                    effectAliasDetails.putIfAbsent(name, detail);
                } else if (declaration instanceof Stmt.ExternalClass value) {
                    addType(
                            value.name(),
                            unit.packageName(),
                            value.isPublic(),
                            path,
                            "external class",
                            "",
                            "external class " + simpleTypeName(value.name().lexeme()) + " = " + value.javaBinaryName());
                    value.constructors().stream().forEach(constructor -> {
                        final var raisedEffects = constructor.exceptionMappings().stream()
                                .map(Stmt.ExternalExceptionMapping::effectType)
                                .distinct()
                                .toList();
                        final var type = TypeDescriptor.functionWithEffectsOf(
                                constructor.name().lexeme(),
                                TypeDescriptor.ofName(value.name().lexeme()),
                                constructor.parameterTypes(),
                                List.of(),
                                raisedEffects);
                        addConstructor(
                                constructor.name(),
                                type,
                                unit.packageName(),
                                value.name().lexeme(),
                                path,
                                "external ",
                                constructor.isPublic());
                    });
                    value.methods().stream()
                            .filter(Stmt.ExternalMethod::isPublic)
                            .forEach(method -> addMethod(
                                    method.name(),
                                    method.typeDescriptor(),
                                    unit.packageName(),
                                    value.name().lexeme(),
                                    path,
                                    method.parameters().stream()
                                            .map(Token::lexeme)
                                            .toList(),
                                    "external "));
                    value.staticProperties().stream()
                            .filter(Stmt.ExternalStaticProperty::isPublic)
                            .forEach(property -> add(new Symbol(
                                    property.name().lexeme(),
                                    qualify(unit.packageName(), value.name().lexeme()) + "."
                                            + property.name().lexeme(),
                                    unit.packageName(),
                                    null,
                                    "external static property "
                                            + property.name().lexeme() + ": " + TypeFormatter.format(property.type()),
                                    CompletionItemKind.Property,
                                    property.name(),
                                    path,
                                    true,
                                    property.name().lexeme(),
                                    TypeFormatter.format(property.type()))));
                } else if (declaration instanceof Stmt.ContractDecl value) {
                    final var requirements = value.requiredContracts().stream()
                            .map(contractUse -> formatContractUse(contractUse, unit))
                            .collect(java.util.stream.Collectors.joining(", "));
                    final var typeParameters = formatTypeParameters(value.typeParameters());
                    addType(
                            value.name(),
                            unit.packageName(),
                            value.isPublic(),
                            path,
                            "contract",
                            typeParameters,
                            "contract " + simpleTypeName(value.name().lexeme()) + typeParameters
                                    + (requirements.isEmpty() ? "" : " : " + requirements));
                    value.methods()
                            .forEach(method -> addMethod(
                                    method.name(),
                                    method.typeDescriptor(),
                                    unit.packageName(),
                                    value.name().lexeme(),
                                    path,
                                    method.parameters().stream()
                                            .map(Token::lexeme)
                                            .toList()));
                    value.methods().forEach(method -> {
                        final var parameterTypes = method.typeDescriptor().parameters();
                        for (var index = 0;
                                index < method.parameters().size() && index < parameterTypes.size();
                                index++) {
                            final var parameter = method.parameters().get(index);
                            final var qualifiedName =
                                    qualify(unit.packageName(), value.name().lexeme()) + "."
                                            + method.name().lexeme() + "." + parameter.lexeme();
                            byToken.putIfAbsent(
                                    parameter,
                                    new Symbol(
                                            parameter.lexeme(),
                                            qualifiedName,
                                            unit.packageName(),
                                            null,
                                            "value " + parameter.lexeme() + ": "
                                                    + TypeFormatter.format(parameterTypes.get(index)),
                                            CompletionItemKind.Variable,
                                            parameter,
                                            path,
                                            true));
                        }
                    });
                    value.properties()
                            .forEach(property -> add(new Symbol(
                                    property.name().lexeme(),
                                    value.name().lexeme() + "."
                                            + property.name().lexeme(),
                                    unit.packageName(),
                                    null,
                                    "property " + property.name().lexeme() + ": "
                                            + TypeFormatter.format(property.type()),
                                    CompletionItemKind.Property,
                                    property.name(),
                                    path,
                                    true,
                                    property.name().lexeme(),
                                    TypeFormatter.format(property.type()))));
                } else if (declaration instanceof Stmt.SumDecl value) {
                    final var typeParameters = formatTypeParameters(value.typeParameters());
                    addType(
                            value.name(),
                            unit.packageName(),
                            value.isPublic(),
                            path,
                            "type",
                            typeParameters,
                            sumTypeDetail(value));
                    for (final var sumCase : value.cases()) {
                        final var resultType = value.typeParameters().isEmpty()
                                ? TypeDescriptor.ofName(value.name().lexeme())
                                : TypeDescriptor.genericOf(
                                        TypeDescriptor.ofName(value.name().lexeme()),
                                        value.typeParameters().stream()
                                                .map(parameter -> (TypeDescriptor) parameter)
                                                .toList());
                        final var constructorTypeParameters =
                                new ArrayList<TypeParameterDescriptor>(value.typeParameters());
                        constructorTypeParameters.addAll(sumCase.typeParameters());
                        final var constructorType = TypeDescriptor.genericFunctionOf(
                                sumCase.name().lexeme(),
                                resultType,
                                sumCase.payloads().stream()
                                        .map(Stmt.SumPayload::type)
                                        .toList(),
                                constructorTypeParameters);
                        addConstructor(
                                sumCase.name(),
                                constructorType,
                                unit.packageName(),
                                value.name().lexeme(),
                                path,
                                value.isPublic());
                    }
                } else if (declaration instanceof Stmt.ProductDecl value) {
                    addType(
                            value.name(),
                            unit.packageName(),
                            value.isPublic(),
                            path,
                            "type",
                            formatTypeParameters(value.typeParameters()),
                            productTypeDetail(value));
                    value.components()
                            .forEach(component -> add(new Symbol(
                                    component.name().lexeme(),
                                    value.name().lexeme() + "."
                                            + component.name().lexeme(),
                                    unit.packageName(),
                                    null,
                                    "property " + component.name().lexeme() + ": "
                                            + TypeFormatter.format(component.type()),
                                    CompletionItemKind.Property,
                                    component.name(),
                                    path,
                                    true,
                                    component.name().lexeme(),
                                    TypeFormatter.format(component.type()))));
                } else if (declaration instanceof Stmt.NewtypeDecl value) {
                    addType(value.name(), unit.packageName(), value.isPublic(), path, "newtype");
                } else if (declaration instanceof Stmt.FunctionDeclaration value
                        && value instanceof Stmt.ExtensionMethod extension) {
                    final var qualified = "extension:" + TypeFormatter.format(extension.receiverType()) + "."
                            + value.name().lexeme();
                    final var parameterNames =
                            value.parameters().stream().map(Token::lexeme).toList();
                    recordParameterNames(qualified, parameterNames);
                    byToken.put(
                            value.name(),
                            new Symbol(
                                    value.name().lexeme(),
                                    qualified,
                                    unit.packageName(),
                                    null,
                                    "extension on " + TypeFormatter.format(extension.receiverType())
                                            + ":\n"
                                            + signature(value.name().lexeme(), value.typeDescriptor(), parameterNames),
                                    extension.property() ? CompletionItemKind.Property : CompletionItemKind.Method,
                                    value.name(),
                                    path,
                                    value.isPublic(),
                                    extension.property()
                                            ? value.name().lexeme()
                                            : callableLabel(
                                                    value.name().lexeme(),
                                                    value.typeDescriptor(),
                                                    value.parameters().stream()
                                                            .skip(1)
                                                            .map(Token::lexeme)
                                                            .toList()),
                                    TypeFormatter.format(value.typeDescriptor().returnType())));
                } else if (declaration instanceof Stmt.FunctionDeclaration value) {
                    final var qualified = namespace == null
                            ? qualify(unit.packageName(), value.name().lexeme())
                            : NamespaceMembers.qualifiedName(
                                    unit.packageName(), namespace, value.name().lexeme());
                    final var witnessDetail = witnessMethods.get(value.name());
                    final var parameterNames =
                            value.parameters().stream().map(Token::lexeme).toList();
                    recordParameterNames(qualified, parameterNames);
                    final var functionSignature =
                            signature(value.name().lexeme(), value.typeDescriptor(), parameterNames);
                    final var predicatePrefix =
                            value instanceof Stmt.Function function && function.predicate() ? "predicate " : "";
                    final var detail = witnessDetail == null
                            ? (value instanceof Stmt.ExternalFunction ? "external " : predicatePrefix)
                                    + functionSignature
                            : witnessDetail + "\n" + functionSignature;
                    add(new Symbol(
                            value.name().lexeme(),
                            qualified,
                            unit.packageName(),
                            namespace,
                            detail,
                            CompletionItemKind.Function,
                            value.name(),
                            path,
                            value.isPublic(),
                            callableLabel(
                                    value.name().lexeme(),
                                    value.typeDescriptor(),
                                    value.parameters().stream()
                                            .map(Token::lexeme)
                                            .toList()),
                            TypeFormatter.format(value.typeDescriptor().returnType())));
                } else if (declaration instanceof Stmt.Var value) {
                    final var qualified = namespace == null
                            ? qualify(unit.packageName(), value.name().lexeme())
                            : NamespaceMembers.qualifiedName(
                                    unit.packageName(), namespace, value.name().lexeme());
                    final var isHandler = value.initializer() instanceof Expr.HandlerLiteral;
                    final var model = value.initializer() instanceof Expr.ModelLiteral literal ? literal : null;
                    final var detail = model != null
                            ? modelDetail(value.name().lexeme(), model)
                            : isHandler
                                    ? "handler " + value.name().lexeme()
                                    : "value " + value.name().lexeme() + ": " + TypeFormatter.format(value.type());
                    if (model != null && model.generatedClassName() != null) {
                        modelDetailsByGeneratedClassName.put(model.generatedClassName(), detail);
                    }
                    add(new Symbol(
                            value.name().lexeme(),
                            qualified,
                            unit.packageName(),
                            namespace,
                            detail,
                            CompletionItemKind.Variable,
                            value.name(),
                            path,
                            value.isPublic(),
                            value.name().lexeme(),
                            TypeFormatter.format(value.type())));
                }
            }
        }

        private void indexAnnotationReferences() {
            for (final var unit : snapshot.units()) {
                for (final var site : unit.annotationSites()) {
                    for (final var application : site.applications()) {
                        final var symbol = annotationsByQualifiedName.get(application.resolvedName());
                        if (symbol != null) byToken.put(application.name(), symbol);
                    }
                }
            }
        }

        private void addCodeModelTypes() {
            List.of(
                            "SourceLocation",
                            "CodeType",
                            "CodeLiteral",
                            "ComparisonOperator",
                            "CodeShape",
                            "CodeParameter",
                            "CaptureValue",
                            "CodeCapture",
                            "CodeNode",
                            "CodeModel")
                    .forEach(name -> {
                        final var qualifiedName = "zeron.compiler." + name;
                        if (byQualifiedName.containsKey(qualifiedName)) return;
                        add(new Symbol(
                                name,
                                qualifiedName,
                                "zeron.compiler",
                                null,
                                codeModelTypeDetail("zeron.compiler", name),
                                CompletionItemKind.Class,
                                null,
                                null,
                                true));
                    });
        }

        private static String codeModelTypeDetail(final String packageName, final String name) {
            if (!packageName.equals("zeron.compiler")) return "type " + name;
            return switch (name) {
                case "CodeNode" -> "class CodeNode";
                case "CodeModel" -> "class CodeModel<F>";
                default -> "type " + name;
            };
        }

        private void indexWitnessMethods(
                final Stmt.Witness witness, final TypeDescriptor targetType, final Map<Token, String> witnessMethods) {
            final var detail = "extension on " + TypeFormatter.format(targetType) + " via "
                    + TypeFormatter.format(witness.contractType());
            for (final var method : witness.methods()) {
                final var sourceMethod = method.methodSignature();
                final var symbol = new Symbol(
                        sourceMethod.name().lexeme(),
                        "witness:" + detail + "." + sourceMethod.name().lexeme(),
                        "",
                        null,
                        detail + "\n" + signature(sourceMethod),
                        CompletionItemKind.Method,
                        witness.delegating() ? null : sourceMethod.name(),
                        null,
                        false);
                add(symbol);
                byToken.put(method.implementation().name(), symbol);
                if (witness.delegating()) {
                    // A synthesized delegating method reuses the contract requirement's own token,
                    // so its source mapping waits until every unit is indexed.
                    witnessSourceTokens.put(sourceMethod.name(), symbol);
                    witnessRequirementTokens.put(method.implementation().name(), method.requirementName());
                } else {
                    byToken.put(sourceMethod.name(), symbol);
                }
                witnessMethods.put(method.implementation().name(), detail);
            }
        }

        private void indexWitnessReferences() {
            witnessRequirementTokens.forEach((implementation, requirement) -> {
                final var symbol = byToken.get(requirement);
                if (symbol != null && !symbol.qualifiedName().startsWith("witness:")) {
                    byToken.put(implementation, symbol);
                }
            });
            witnessSourceTokens.forEach((source, symbol) -> {
                // A method written directly in a delegating witness owns its token; a synthesized
                // one only reuses a token that already belongs to the contract requirement.
                final var existing = byToken.get(source);
                if (existing == null || existing.qualifiedName().startsWith("witness:")) {
                    byToken.put(source, symbol);
                }
            });
        }

        private void addType(
                final Token token,
                final String packageName,
                final boolean isPublic,
                final Path path,
                final String kind) {
            addType(token, packageName, isPublic, path, kind, "");
        }

        private void addType(
                final Token token,
                final String packageName,
                final boolean isPublic,
                final Path path,
                final String kind,
                final String typeParameters) {
            addType(
                    token,
                    packageName,
                    isPublic,
                    path,
                    kind,
                    typeParameters,
                    kind + " " + simpleTypeName(token.lexeme()) + typeParameters);
        }

        private void addType(
                final Token token,
                final String packageName,
                final boolean isPublic,
                final Path path,
                final String kind,
                final String typeParameters,
                final String detail) {
            final var name = simpleTypeName(token.lexeme());
            add(new Symbol(
                    name,
                    qualify(packageName, name),
                    packageName,
                    null,
                    detail,
                    CompletionItemKind.Class,
                    token,
                    path,
                    isPublic));
        }

        private static String formatTypeParameters(final List<TypeParameterDescriptor> parameters) {
            if (parameters.isEmpty()) return "";
            return parameters.stream()
                    .map(parameter -> (parameter.variance() == TypeParameterDescriptor.Variance.COVARIANT ? "out " : "")
                            + (parameter.isReified() ? "reified " : "")
                            + parameter.name()
                            + (parameter.isHigherKinded() ? "<_>" : "")
                            + typeParameterConstraints(parameter))
                    .collect(java.util.stream.Collectors.joining(", ", "<", ">"));
        }

        private static String typeParameterConstraints(final TypeParameterDescriptor parameter) {
            final var bounds = new ArrayList<String>();
            for (int index = 0; index < parameter.bounds().size(); index++) {
                final var bound = (parameter.isCanonicalBound(index) ? "canonical " : "")
                        + TypeFormatter.format(parameter.bounds().get(index));
                bounds.add(LspFeatures.shortTypeNames(bound));
            }
            final var markers = new ArrayList<String>();
            if (parameter.admitsNullableArguments()) markers.add("nullable");
            if (parameter.admitsMutableArguments()) markers.add("mutable");
            if (parameter.admitsImmutableArguments()) markers.add("immutable");
            if (parameter.isEffectKind()) markers.add("effect");
            if (parameter.isEffectRowKind()) markers.add("effect...");
            return (bounds.isEmpty() ? "" : ": " + String.join(" + ", bounds))
                    + (markers.isEmpty() ? "" : " admits " + String.join(" + ", markers));
        }

        private String formatContractUse(final Stmt.ContractUse contractUse, final CompilationUnit unit) {
            final var arguments = contractUse.typeArguments().stream()
                    .map(TypeFormatter::format)
                    .map(type -> shortTypeNames(type, snapshot, unit))
                    .collect(java.util.stream.Collectors.joining(", ", "<", ">"));
            return simpleTypeName(contractUse.name().lexeme())
                    + (contractUse.typeArguments().isEmpty() ? "" : arguments);
        }

        private void addMethod(
                final Token token,
                final FunctionDescriptor type,
                final String packageName,
                final String owner,
                final Path path,
                final List<String> parameterNames) {
            addMethod(token, type, packageName, owner, path, parameterNames, "");
        }

        private void addMethod(
                final Token token,
                final FunctionDescriptor type,
                final String packageName,
                final String owner,
                final Path path,
                final List<String> parameterNames,
                final String modifier) {
            final var qualifiedName = qualify(packageName, owner) + "." + token.lexeme();
            recordParameterNames(qualifiedName, parameterNames);
            add(new Symbol(
                    token.lexeme(),
                    qualifiedName,
                    packageName,
                    null,
                    modifier + signature(token.lexeme(), type, parameterNames),
                    CompletionItemKind.Method,
                    token,
                    path,
                    true,
                    callableLabel(token.lexeme(), type, parameterNames),
                    TypeFormatter.format(type.returnType())));
        }

        private void addConstructor(
                final Token token,
                final FunctionDescriptor type,
                final String packageName,
                final String owner,
                final Path path) {
            addConstructor(token, type, packageName, owner, path, "", true);
        }

        private void addConstructor(
                final Token token,
                final FunctionDescriptor type,
                final String packageName,
                final String owner,
                final Path path,
                final String modifier) {
            addConstructor(token, type, packageName, owner, path, modifier, true);
        }

        private void addConstructor(
                final Token token,
                final FunctionDescriptor type,
                final String packageName,
                final String owner,
                final Path path,
                final boolean isPublic) {
            addConstructor(token, type, packageName, owner, path, "", isPublic);
        }

        private void addConstructor(
                final Token token,
                final FunctionDescriptor type,
                final String packageName,
                final String owner,
                final Path path,
                final String modifier,
                final boolean isPublic) {
            final var signature = signature(token.lexeme(), type);
            add(new Symbol(
                    token.lexeme(),
                    qualify(packageName, owner) + "." + token.lexeme(),
                    packageName,
                    null,
                    modifier + signature.replaceFirst("^fn ", "constructor "),
                    CompletionItemKind.Constructor,
                    token,
                    path,
                    isPublic));
        }

        private void add(final Symbol symbol) {
            if (!isCompilerGenerated(symbol.name())) {
                byName.computeIfAbsent(symbol.name(), ignored3 -> new ArrayList<>())
                        .add(symbol);
                byQualifiedName
                        .computeIfAbsent(symbol.qualifiedName(), ignored4 -> new ArrayList<>())
                        .add(symbol);
            }
            if (symbol.token() != null) byToken.put(symbol.token(), symbol);
        }

        String bundledEffectDetail(final String name) {
            return bundledEffectDetails.get(name);
        }

        String effectAliasDetail(final String name) {
            return effectAliasDetails.get(name);
        }

        private static String formatEffectAliasDetail(final String name, final List<TypeDescriptor> members) {
            final var row = members.isEmpty()
                    ? "{}"
                    : members.stream()
                            .map(TypeFormatter::format)
                            .collect(java.util.stream.Collectors.joining(", ", "{ ", " }"));
            return "effect alias " + name + " = " + row;
        }

        private static boolean isCompilerGenerated(final String name) {
            return name.startsWith("$zeron$");
        }

        CompilationUnit unitFor(final Path path) {
            return unitsByPath.get(path);
        }

        String modelDetail(final TypeDescriptor type) {
            final var base = type instanceof ReferenceDescriptor reference ? reference.baseType() : type;
            if (!(base instanceof NominalDescriptor nominal)) return null;
            return modelDetailsByGeneratedClassName.get(nominal.name());
        }

        private void indexTypeParameterDeclarations(final Stmt declaration, final Path path) {
            switch (declaration) {
                case Stmt.ClassDecl value -> {
                    indexTypeParameterTokens(value.name(), value.typeParameters(), path);
                    value.methods()
                            .forEach(method -> indexTypeParameterTokens(
                                    method.name(), method.typeDescriptor().typeParameters(), path));
                    value.namedConstructors()
                            .forEach(constructor -> indexTypeParameterTokens(
                                    constructor.name(),
                                    constructor.typeDescriptor().typeParameters(),
                                    path));
                }
                case Stmt.ContractDecl value -> {
                    indexTypeParameterTokens(value.name(), value.typeParameters(), path);
                    value.methods()
                            .forEach(method -> indexTypeParameterTokens(
                                    method.name(), method.typeDescriptor().typeParameters(), path));
                }
                case Stmt.SumDecl value -> indexTypeParameterTokens(value.name(), value.typeParameters(), path);
                case Stmt.ProductDecl value -> indexTypeParameterTokens(value.name(), value.typeParameters(), path);
                case Stmt.FunctionDeclaration value -> {
                    indexTypeParameterTokens(
                            value.name(), value.typeDescriptor().typeParameters(), path);
                    if (value instanceof Stmt.ExtensionMethod extension) {
                        indexExtensionTypeParameters(extension, path);
                    }
                }
                default -> {}
            }
        }

        private void indexExtensionTypeParameters(final Stmt.ExtensionMethod extension, final Path path) {
            if (extension.receiverTypeParameters().isEmpty()) return;
            final var tokens = snapshot.tokens().get(path);
            if (tokens == null) return;
            final var nameIndex = indexOfToken(tokens, extension.name());
            if (nameIndex < 0) return;
            for (var index = nameIndex - 1; index >= 0; index--) {
                final var token = tokens.get(index);
                if (token.type() == TokenType.EXTENSION) {
                    indexTypeParameterTokens(token, extension.receiverTypeParameters(), path);
                    return;
                }
            }
        }

        private void indexTypeParameterTokens(
                final Token declarationName, final List<TypeParameterDescriptor> parameters, final Path path) {
            if (parameters.isEmpty()) return;
            final var tokens = snapshot.tokens().get(path);
            if (tokens == null) return;
            final var nameIndex = indexOfToken(tokens, declarationName);
            if (nameIndex < 0) return;
            final var open = nextTypeParameterList(tokens, nameIndex);
            if (open < 0) return;

            final var declarations = new ArrayList<Integer>();
            final var declared = new ArrayList<TypeParameterDescriptor>();
            var depth = 0;
            var expectingName = true;
            var close = -1;
            for (var index = open; index < tokens.size(); index++) {
                final var token = tokens.get(index);
                switch (token.type()) {
                    case LESS -> depth++;
                    case GREATER -> {
                        depth--;
                        if (depth == 0) {
                            close = index;
                        }
                    }
                    case COMMA -> {
                        if (depth == 1) expectingName = true;
                    }
                    case IDENTIFIER -> {
                        if (depth != 1 || !expectingName) continue;
                        if (token.lexeme().equals("out")) continue;
                        final var parameter = parameters.stream()
                                .filter(candidate -> candidate.name().equals(token.lexeme()))
                                .findFirst()
                                .orElse(null);
                        if (parameter != null) {
                            declarations.add(index);
                            declared.add(parameter);
                        }
                        expectingName = false;
                    }
                    default -> {}
                }
                if (close >= 0) break;
            }
            if (declarations.isEmpty()) return;

            final var endIndex = typeParameterScopeEnd(tokens, nameIndex);
            final var endOffset = tokenEndOffset(tokens.get(endIndex));
            for (var index = 0; index < declarations.size(); index++) {
                final var token = tokens.get(declarations.get(index));
                final var parameter = declared.get(index);
                typeParametersByToken.put(token, parameter);
                final var startOffset = tokenStartOffset(token);
                if (startOffset == null || endOffset == null) continue;
                typeParameterScopes.add(
                        new TypeParameterScope(path, parameter.name(), parameter, startOffset, endOffset));
            }
        }

        private static int indexOfToken(final List<Token> tokens, final Token token) {
            for (var index = 0; index < tokens.size(); index++) {
                if (tokens.get(index) == token) return index;
            }
            final var start = tokenStartOffset(token);
            if (start == null) return -1;
            for (var index = 0; index < tokens.size(); index++) {
                final var candidate = tokens.get(index);
                if (candidate.lexeme().equals(token.lexeme()) && Objects.equals(tokenStartOffset(candidate), start))
                    return index;
            }
            return -1;
        }

        private static int nextTypeParameterList(final List<Token> tokens, final int nameIndex) {
            for (var index = nameIndex + 1; index < tokens.size(); index++) {
                final var type = tokens.get(index).type();
                if (type == TokenType.LESS) return index;
                if (type == TokenType.LEFT_PAREN
                        || type == TokenType.LEFT_BRACE
                        || type == TokenType.EQUAL
                        || type == TokenType.SEMICOLON) return -1;
            }
            return -1;
        }

        private static int typeParameterScopeEnd(final List<Token> tokens, final int startIndex) {
            var braceDepth = 0;
            var parenDepth = 0;
            var blockBody = false;
            var expressionBody = false;
            for (var index = startIndex + 1; index < tokens.size(); index++) {
                final var type = tokens.get(index).type();
                if (type == TokenType.LEFT_PAREN) {
                    parenDepth++;
                } else if (type == TokenType.RIGHT_PAREN && parenDepth > 0) {
                    parenDepth--;
                } else if (type == TokenType.EQUAL && braceDepth == 0 && parenDepth == 0) {
                    expressionBody = true;
                } else if (type == TokenType.LEFT_BRACE) {
                    braceDepth++;
                    if (!expressionBody) blockBody = true;
                } else if (type == TokenType.RIGHT_BRACE && braceDepth > 0) {
                    braceDepth--;
                    if (blockBody && braceDepth == 0) return index;
                } else if (type == TokenType.SEMICOLON && braceDepth == 0) {
                    return index;
                }
            }
            return tokens.size() - 1;
        }

        private static Integer tokenStartOffset(final Token token) {
            return token.span().start() == null ? null : token.span().start().offset();
        }

        private static Integer tokenEndOffset(final Token token) {
            return token.span().end() == null ? null : token.span().end().offset();
        }

        TypeParameterDescriptor typeParameterAt(
                final Path path, final Token token, final int offset, final boolean typeNamePosition) {
            final var declaration = typeParametersByToken.get(token);
            if (declaration != null) return declaration;
            if (!typeNamePosition) return null;
            TypeParameterScope best = null;
            for (final var scope : typeParameterScopes) {
                if (!scope.path().equals(path)
                        || !scope.name().equals(token.lexeme())
                        || offset < scope.start()
                        || offset > scope.end()) continue;
                if (best == null || scope.end() - scope.start() < best.end() - best.start()) {
                    best = scope;
                }
            }
            return best == null ? null : best.parameter();
        }

        List<String> parameterNames(final Symbol symbol) {
            final var names = parameterNamesByQualifiedName.getOrDefault(symbol.qualifiedName(), List.of());
            if (symbol.qualifiedName().startsWith("extension:") && names.size() > 1) {
                return names.subList(1, names.size());
            }
            return names;
        }

        private void recordParameterNames(final String qualifiedName, final List<String> names) {
            if (!names.isEmpty()) parameterNamesByQualifiedName.putIfAbsent(qualifiedName, List.copyOf(names));
        }

        Stmt sourceType(final Path path, final String name) {
            final var unit = unitsByPath.get(path);
            if (unit == null) return null;
            final var declarations = snapshot.units().stream()
                    .filter(candidate -> candidate.packageName().equals(unit.packageName()))
                    .flatMap(candidate -> NamespaceMembers.flatten(candidate.declarations()).stream())
                    .map(NamespaceMembers.Member::declaration)
                    .filter(SymbolIndex::isTypeDeclaration)
                    .filter(declaration -> typeName(declaration).equals(name))
                    .toList();
            if (!declarations.isEmpty()) return declarations.getFirst();

            final var visiblePackages = new LinkedHashSet<String>();
            final var resolution = snapshot.resolution().orElse(null);
            for (final var imported : unit.imports()) {
                if (imported.onDemand()) {
                    if (resolveNamespaceTarget(imported.qualifiedName(), unit, snapshot.units(), resolution) == null) {
                        visiblePackages.add(imported.qualifiedName());
                    }
                } else if (imported.localName().equals(name)) {
                    final var separator = imported.qualifiedName().lastIndexOf('.');
                    if (separator >= 0)
                        visiblePackages.add(imported.qualifiedName().substring(0, separator));
                }
            }
            visiblePackages.add("zeron.lang");
            visiblePackages.add("zeron.io");
            return snapshot.units().stream()
                    .filter(candidate -> visiblePackages.contains(candidate.packageName()))
                    .flatMap(candidate -> NamespaceMembers.flatten(candidate.declarations()).stream())
                    .map(NamespaceMembers.Member::declaration)
                    .filter(SymbolIndex::isTypeDeclaration)
                    .filter(declaration -> typeName(declaration).equals(name))
                    .filter(SymbolIndex::isPublicType)
                    .findFirst()
                    .orElse(null);
        }

        Stmt sourceTypeOfValue(final Path path, final List<Token> beforeCursor, final Token valueReference) {
            final var referenceIndex = beforeCursor.lastIndexOf(valueReference);
            if (referenceIndex < 0) return null;
            for (var index = referenceIndex - 1; index >= 0; index--) {
                final var candidate = beforeCursor.get(index);
                if (candidate.type() != TokenType.IDENTIFIER
                        || !candidate.lexeme().equals(valueReference.lexeme())) continue;
                final var colon = nextSignificantTokenIndex(beforeCursor, index);
                if (colon < 0 || beforeCursor.get(colon).type() != TokenType.COLON) continue;
                final var typeIndex = nextSignificantTokenIndex(beforeCursor, colon);
                if (typeIndex < 0 || beforeCursor.get(typeIndex).type() != TokenType.IDENTIFIER) continue;
                final var declaration =
                        sourceType(path, beforeCursor.get(typeIndex).lexeme());
                if (declaration != null) return declaration;
            }
            return null;
        }

        private static boolean isTypeDeclaration(final Stmt declaration) {
            return declaration instanceof Stmt.ClassDecl
                    || declaration instanceof Stmt.ExternalClass
                    || declaration instanceof Stmt.ContractDecl
                    || declaration instanceof Stmt.SumDecl
                    || declaration instanceof Stmt.ProductDecl
                    || declaration instanceof Stmt.NewtypeDecl;
        }

        private static boolean isPublicType(final Stmt declaration) {
            return switch (declaration) {
                case Stmt.ClassDecl value -> value.isPublic();
                case Stmt.ExternalClass value -> value.isPublic();
                case Stmt.ContractDecl value -> value.isPublic();
                case Stmt.SumDecl value -> value.isPublic();
                case Stmt.ProductDecl value -> value.isPublic();
                case Stmt.NewtypeDecl value -> value.isPublic();
                default -> false;
            };
        }

        private static String typeName(final Stmt declaration) {
            return simpleTypeName(
                    switch (declaration) {
                        case Stmt.ClassDecl value -> value.name().lexeme();
                        case Stmt.ExternalClass value -> value.name().lexeme();
                        case Stmt.ContractDecl value -> value.name().lexeme();
                        case Stmt.SumDecl value -> value.name().lexeme();
                        case Stmt.ProductDecl value -> value.name().lexeme();
                        case Stmt.NewtypeDecl value -> value.name().lexeme();
                        default -> "";
                    });
        }

        private static String simpleTypeName(final String name) {
            final var separator = name.lastIndexOf('.');
            return separator < 0 ? name : name.substring(separator + 1);
        }

        String packageFor(final Path path) {
            return packagesByPath.getOrDefault(path, "");
        }

        Symbol byToken(final Token token) {
            return byToken.get(token);
        }

        Location bundledDefinitionLocation(final Symbol symbol) {
            if (symbol == null || symbol.token() != null) return null;
            final var packageName = symbol.packageName();
            if (packageName == null || packageName.isEmpty()) return null;
            for (final var entry : snapshot.filesByCompilerPath().entrySet()) {
                if (!StandardLibrary.isBundledSourcePath(entry.getKey())) continue;
                final var text = snapshot.sourceText().get(entry.getValue());
                if (text == null) continue;
                final var scan = Scanner.from(text, entry.getKey()).scanWithDiagnostics();
                final var parsed = Parser.of(scan).parseCompilationUnitWithDiagnostics(entry.getKey());
                final var unit = parsed.compilationUnit();
                if (!packageName.equals(unit.packageName())) continue;
                for (final var member : NamespaceMembers.flatten(unit.declarations())) {
                    final var declaration = member.declaration();
                    if (!isTypeDeclaration(declaration)
                            || !typeName(declaration).equals(symbol.name())) continue;
                    final var token = sourceTypeNameToken(declaration);
                    if (token != null) {
                        return new Location(
                                entry.getValue().toUri().toString(), DocumentCoordinates.rangeOf(text, token));
                    }
                }
            }
            return null;
        }

        Symbol resolve(final Path path, final Token token) {
            final var direct = byToken(token);
            if (direct != null) return direct;
            final var resolution = snapshot.resolution().orElse(null);
            if (resolution != null) {
                final var target = resolution.referenceTarget(token);
                if (target != null) {
                    final var referenced = byToken(target);
                    if (referenced != null) return referenced;
                }
            }
            final var candidates = visibleSymbols(path).stream()
                    .filter(symbol -> symbol.name().equals(token.lexeme()))
                    .toList();
            return candidates.size() == 1 ? candidates.getFirst() : null;
        }

        Symbol resolveExtension(final Path path, final Token token) {
            final var unit = unitsByPath.get(path);
            final var resolution = snapshot.resolution().orElse(null);
            if (unit == null || resolution == null) return null;
            final var candidates = resolution.extensions().stream()
                    .filter(extension -> extension.name().lexeme().equals(token.lexeme()))
                    .filter(extension -> extensionIsActive(extension, path, unit, this))
                    .map(extension -> byToken.get(extension.name()))
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            return candidates.size() == 1 ? candidates.getFirst() : null;
        }

        Symbol resolveAnnotation(final Path path, final Token token) {
            final var direct = byToken(token);
            if (direct != null && direct.detail().startsWith("annotation @")) return direct;
            final var candidates = visibleAnnotations(path).stream()
                    .filter(symbol -> symbol.name().equals(token.lexeme()))
                    .toList();
            return candidates.size() == 1 ? candidates.getFirst() : null;
        }

        Symbol resolveType(final Path path, final Token token) {
            final var direct = byToken(token);
            if (direct != null && direct.kind() == CompletionItemKind.Class) return direct;
            final var sourceType = sourceType(path, token.lexeme());
            final var sourceTypeName = sourceTypeNameToken(sourceType);
            if (sourceTypeName != null) {
                final var sourceTypeSymbol = byToken(sourceTypeName);
                if (sourceTypeSymbol != null) return sourceTypeSymbol;
            }
            final var unit = unitsByPath.get(path);
            if (unit != null) {
                final var imported = unit.imports().stream()
                        .filter(entry -> !entry.onDemand() && entry.localName().equals(token.lexeme()))
                        .flatMap(entry -> byQualifiedName.getOrDefault(entry.qualifiedName(), List.of()).stream())
                        .filter(symbol -> symbol.kind() == CompletionItemKind.Class)
                        .toList();
                if (imported.size() == 1) return imported.getFirst();
                final var samePackage = byName.getOrDefault(token.lexeme(), List.of()).stream()
                        .filter(symbol -> symbol.kind() == CompletionItemKind.Class)
                        .filter(symbol -> symbol.packageName().equals(unit.packageName()))
                        .toList();
                if (samePackage.size() == 1) return samePackage.getFirst();
            }
            final var candidates = visibleSymbols(path).stream()
                    .filter(symbol -> symbol.kind() == CompletionItemKind.Class)
                    .filter(symbol -> symbol.name().equals(token.lexeme()))
                    .toList();
            return candidates.size() == 1 ? candidates.getFirst() : null;
        }

        private static Token sourceTypeNameToken(final Stmt declaration) {
            if (declaration == null) return null;
            return switch (declaration) {
                case Stmt.ClassDecl value -> value.name();
                case Stmt.ContractDecl value -> value.name();
                case Stmt.SumDecl value -> value.name();
                case Stmt.ProductDecl value -> value.name();
                case Stmt.NewtypeDecl value -> value.name();
                case Stmt.ExternalClass value -> value.name();
                default -> null;
            };
        }

        List<Symbol> visibleSymbols(final Path path) {
            final var unit = unitsByPath.get(path);
            if (unit == null) return List.of();
            final var packageName = unit.packageName();
            final var explicitImports = new LinkedHashMap<String, String>();
            final var onDemand = new ArrayList<String>(List.of("zeron.lang", "zeron.io"));
            final var importedNamespaces = new LinkedHashSet<String>();
            final var resolution = snapshot.resolution().orElse(null);
            for (final var imported : unit.imports()) {
                if (imported.onDemand()) {
                    final var namespace =
                            resolveNamespaceTarget(imported.qualifiedName(), unit, snapshot.units(), resolution);
                    if (namespace == null) {
                        onDemand.add(imported.qualifiedName());
                    } else {
                        importedNamespaces.add(namespace);
                    }
                } else explicitImports.put(imported.localName(), imported.qualifiedName());
            }
            final var visible = new LinkedHashMap<String, Symbol>();
            for (final var candidates : byName.values()) {
                for (final var symbol : candidates) {
                    if (symbol.kind() == CompletionItemKind.Method
                            || symbol.kind() == CompletionItemKind.Property
                            || symbol.kind() == CompletionItemKind.Constructor) continue;
                    final var qualifiedNamespace = symbol.namespaceName() == null
                            ? null
                            : qualify(symbol.packageName(), symbol.namespaceName());
                    final var importedName = explicitImports.get(symbol.name());
                    final var samePackageTopLevel =
                            symbol.packageName().equals(packageName) && symbol.namespaceName() == null;
                    final var samePackageNamespace = symbol.packageName().equals(packageName)
                            && qualifiedNamespace != null
                            && importedNamespaces.contains(qualifiedNamespace);
                    final var importedNamespaceMember = symbol.isPublic()
                            && qualifiedNamespace != null
                            && importedNamespaces.contains(qualifiedNamespace);
                    final var accessible = samePackageTopLevel
                            || samePackageNamespace
                            || symbol.isPublic() && Objects.equals(importedName, symbol.qualifiedName())
                            || importedNamespaceMember
                            || symbol.namespaceName() == null
                                    && symbol.isPublic()
                                    && onDemand.stream()
                                            .anyMatch(packagePrefix ->
                                                    symbol.packageName().equals(packagePrefix))
                            || symbol.isPublic() && symbol.packageName().equals("zeron.lang")
                            || symbol.isPublic() && symbol.packageName().equals("zeron.io");
                    if (accessible) visible.putIfAbsent(symbol.qualifiedName(), symbol);
                }
            }
            for (final var imported : explicitImports.entrySet()) {
                final var qualified = imported.getValue();
                byQualifiedName.getOrDefault(qualified, List.of()).stream()
                        .findFirst()
                        .ifPresent(symbol -> visible.putIfAbsent(
                                qualified,
                                new Symbol(
                                        imported.getKey(),
                                        qualified,
                                        symbol.packageName(),
                                        symbol.namespaceName(),
                                        symbol.detail(),
                                        symbol.kind(),
                                        symbol.token(),
                                        symbol.path(),
                                        symbol.isPublic(),
                                        imported.getKey()
                                                + symbol.completionLabel()
                                                        .substring(symbol.name().length()),
                                        symbol.completionDetail())));
            }
            return List.copyOf(visible.values());
        }

        List<Symbol> namespaceMembers(final Path path, final String namespaceName) {
            final var unit = unitsByPath.get(path);
            if (unit == null) return List.of();
            final var packageName = unit.packageName();
            final var imported = unit.imports();
            final var resolution = snapshot.resolution().orElse(null);
            return byName.values().stream()
                    .flatMap(List::stream)
                    .filter(symbol -> Objects.equals(symbol.namespaceName(), namespaceName))
                    .filter(symbol -> symbol.packageName().equals(packageName)
                            || symbol.isPublic()
                                    && imported.stream()
                                            .anyMatch(entry -> entry.onDemand()
                                                    ? Objects.equals(
                                                                    resolveNamespaceTarget(
                                                                            entry.qualifiedName(),
                                                                            unit,
                                                                            snapshot.units(),
                                                                            resolution),
                                                                    qualify(symbol.packageName(), namespaceName))
                                                            || resolveNamespaceTarget(
                                                                                    entry.qualifiedName(),
                                                                                    unit,
                                                                                    snapshot.units(),
                                                                                    resolution)
                                                                            == null
                                                                    && symbol.packageName()
                                                                            .equals(entry.qualifiedName())
                                                    : entry.qualifiedName().equals(symbol.qualifiedName())))
                    .toList();
        }

        List<Symbol> visibleAnnotations(final Path path) {
            final var unit = unitsByPath.get(path);
            if (unit == null) return List.of();
            final var explicitImports = unit.imports().stream()
                    .filter(imported -> !imported.onDemand())
                    .map(imported -> imported.qualifiedName())
                    .collect(java.util.stream.Collectors.toSet());
            final var onDemand = unit.imports().stream()
                    .filter(ImportDeclaration::onDemand)
                    .map(ImportDeclaration::qualifiedName)
                    .collect(java.util.stream.Collectors.toSet());
            return annotationsByQualifiedName.values().stream()
                    .filter(symbol -> symbol.packageName().equals(unit.packageName())
                            || symbol.isPublic() && explicitImports.contains(symbol.qualifiedName())
                            || symbol.isPublic() && onDemand.contains(symbol.packageName()))
                    .toList();
        }

        private static String[] splitQualifiedName(final String qualifiedName) {
            final var separator = qualifiedName.lastIndexOf('.');
            return separator < 0
                    ? new String[] {"", qualifiedName}
                    : new String[] {qualifiedName.substring(0, separator), qualifiedName.substring(separator + 1)};
        }

        private static String qualify(final String packageName, final String name) {
            return packageName == null || packageName.isEmpty() ? name : packageName + "." + name;
        }

        private static String signature(final Stmt.FunctionDeclaration declaration) {
            return signature(
                    declaration.name().lexeme(),
                    declaration.typeDescriptor(),
                    declaration.parameters().stream().map(Token::lexeme).toList());
        }

        private static String signature(final String name, final FunctionDescriptor descriptor) {
            return signature(name, descriptor, List.of());
        }

        private static String signature(
                final String name, final FunctionDescriptor descriptor, final List<String> parameterNames) {
            final var performs = descriptor.raisedEffects().isEmpty()
                    ? ""
                    : descriptor.raisedEffects().stream()
                            .map(TypeFormatter::format)
                            .sorted()
                            .collect(java.util.stream.Collectors.joining(", ", " performs {", "}"));
            final var names =
                    parameterNames.size() == descriptor.parameters().size() ? parameterNames : List.<String>of();
            final var parameters = new ArrayList<String>();
            for (var index = 0; index < descriptor.parameters().size(); index++) {
                final var parameterName = index < names.size() ? names.get(index) : null;
                final var mode = descriptor.parameterMode(index);
                final var modePrefix = mode == com.maruseron.zeron.domain.ParameterMode.BORROW
                        ? "borrow " + (descriptor.isBorrowOnceParameter(index) ? "once " : "")
                        : mode == com.maruseron.zeron.domain.ParameterMode.ONCE ? "once " : "";
                parameters.add((parameterName == null || parameterName.isBlank() ? "" : parameterName + ": ")
                        + modePrefix
                        + (descriptor.isScopedParameter(index) ? "scoped " : "")
                        + TypeFormatter.format(descriptor.parameters().get(index)));
            }
            final var receiver =
                    descriptor.receiverType() == null ? "" : TypeFormatter.format(descriptor.receiverType()) + ".";
            final var parameterList = String.join(", ", parameters);
            // `scoped` on a method scopes its receiver, so it reads as a modifier before `fn` for
            // both class methods and extensions (ZEP-0185 rejects `scoped extension`).
            final var signature =
                    unqualifyTypeNames((descriptor.scopedReceiver() ? "scoped " : "") + "fn " + receiver + name
                            + formatTypeParameters(descriptor.typeParameters())
                            + "(" + parameterList + ")"
                            + " -> " + (descriptor.scopedResult() ? "scoped " : "")
                            + TypeFormatter.format(descriptor.returnType()) + performs);
            return signature.length() <= SIGNATURE_HOVER_LINE_LIMIT
                    ? signature
                    : wrapDelimited(signature, signature.indexOf('('));
        }

        private static String modelDetail(final String name, final Expr.ModelLiteral model) {
            final var lines = new ArrayList<String>();
            lines.add("model " + name + ": " + modelContract(model));
            for (final var assignment : model.assignments) {
                lines.add("    " + assignment.property().lexeme() + " = " + modelValue(assignment.value()));
            }
            for (final var mapping : model.mappings) {
                lines.add("    " + mapping.property().lexeme() + " -> "
                        + literalText(mapping.externalName().literal()));
            }
            return String.join("\n", lines);
        }

        private static String modelValue(final Expr value) {
            if (value instanceof Expr.Literal literal) return literalText(literal.value);
            if (value instanceof Expr.PropertyReference reference) {
                return (reference.declaringTypeName() == null ? "" : reference.declaringTypeName() + ".")
                        + reference.propertyName.lexeme();
            }
            return "<constant>";
        }

        private static String literalText(final Object value) {
            if (!(value instanceof String text)) return String.valueOf(value);
            return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        }

        private static String modelContract(final Expr.ModelLiteral model) {
            final var name = model.contract.name().lexeme();
            final var contract = model.contract.typeArguments().isEmpty()
                    ? name
                    : name
                            + model.contract.typeArguments().stream()
                                    .map(TypeFormatter::format)
                                    .collect(java.util.stream.Collectors.joining(", ", "<", ">"));
            return unqualifyTypeNames(contract);
        }

        private static String sumTypeDetail(final Stmt.SumDecl declaration) {
            final var prefix = "type " + simpleTypeName(declaration.name().lexeme())
                    + formatTypeParameters(declaration.typeParameters()) + " = ";
            final var cases = declaration.cases().stream()
                    .map(sumCase -> sumCase.name().lexeme()
                            + formatTypeParameters(sumCase.typeParameters())
                            + (sumCase.payloads().isEmpty()
                                    ? ""
                                    : sumCase.payloads().stream()
                                            .map(payload -> TypeFormatter.format(payload.type()))
                                            .collect(java.util.stream.Collectors.joining(", ", "(", ")"))))
                    .collect(java.util.stream.Collectors.joining(" | "));
            final var detail = prefix + cases;
            return truncateTypeDetail(detail);
        }

        private static String productTypeDetail(final Stmt.ProductDecl declaration) {
            final var members = declaration.components().stream()
                    .map(component -> component.name().lexeme() + ": " + TypeFormatter.format(component.type()))
                    .collect(java.util.stream.Collectors.joining(", ", "(", ")"));
            final var detail = "type " + simpleTypeName(declaration.name().lexeme())
                    + formatTypeParameters(declaration.typeParameters()) + " = " + members;
            return truncateTypeDetail(detail);
        }

        private static String truncateTypeDetail(final String detail) {
            return detail.length() <= TYPE_HOVER_CHARACTER_LIMIT
                    ? detail
                    : detail.substring(0, TYPE_HOVER_CHARACTER_LIMIT - 3) + "...";
        }
    }
}

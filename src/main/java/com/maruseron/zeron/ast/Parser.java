package com.maruseron.zeron.ast;

import com.maruseron.zeron.diagnostic.Diagnostic;
import com.maruseron.zeron.diagnostic.DiagnosticCatalog;
import com.maruseron.zeron.diagnostic.DiagnosticHelp;
import com.maruseron.zeron.diagnostic.DiagnosticLabel;
import com.maruseron.zeron.diagnostic.RunDiagnostics;
import com.maruseron.zeron.diagnostic.SourceSpan;
import com.maruseron.zeron.domain.AppliedConstructorDescriptor;
import com.maruseron.zeron.domain.ArrayDescriptor;
import com.maruseron.zeron.domain.BindingMutability;
import com.maruseron.zeron.domain.BooleanDescriptor;
import com.maruseron.zeron.domain.BuiltinTypes;
import com.maruseron.zeron.domain.ByteDescriptor;
import com.maruseron.zeron.domain.CharDescriptor;
import com.maruseron.zeron.domain.EffectRowDescriptor;
import com.maruseron.zeron.domain.FloatDescriptor;
import com.maruseron.zeron.domain.FunctionDescriptor;
import com.maruseron.zeron.domain.GenericDescriptor;
import com.maruseron.zeron.domain.InferDescriptor;
import com.maruseron.zeron.domain.IntDescriptor;
import com.maruseron.zeron.domain.LongDescriptor;
import com.maruseron.zeron.domain.NominalDescriptor;
import com.maruseron.zeron.domain.NullDescriptor;
import com.maruseron.zeron.domain.NullableDescriptor;
import com.maruseron.zeron.domain.ParameterMode;
import com.maruseron.zeron.domain.ReferenceDescriptor;
import com.maruseron.zeron.domain.ScopeIdAllocator;
import com.maruseron.zeron.domain.SelfDescriptor;
import com.maruseron.zeron.domain.StringDescriptor;
import com.maruseron.zeron.domain.TypeConstructorDescriptor;
import com.maruseron.zeron.domain.TypeDescriptor;
import com.maruseron.zeron.domain.TypeParameterDescriptor;
import com.maruseron.zeron.domain.TypeProjectionDescriptor;
import com.maruseron.zeron.domain.UnitDescriptor;
import com.maruseron.zeron.domain.UnitLiteral;
import com.maruseron.zeron.domain.WitnessBinder;
import com.maruseron.zeron.domain.WitnessReference;
import com.maruseron.zeron.scan.ScanResult;
import com.maruseron.zeron.scan.Token;
import com.maruseron.zeron.scan.TokenType;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.maruseron.zeron.scan.TokenType.AMPERSAND;
import static com.maruseron.zeron.scan.TokenType.AMPERSAND_EQUAL;
import static com.maruseron.zeron.scan.TokenType.AND;
import static com.maruseron.zeron.scan.TokenType.ANNOTATION;
import static com.maruseron.zeron.scan.TokenType.ARROW;
import static com.maruseron.zeron.scan.TokenType.AS;
import static com.maruseron.zeron.scan.TokenType.AT;
import static com.maruseron.zeron.scan.TokenType.BANG_BANG;
import static com.maruseron.zeron.scan.TokenType.BANG_EQUAL;
import static com.maruseron.zeron.scan.TokenType.BREAK;
import static com.maruseron.zeron.scan.TokenType.CARET;
import static com.maruseron.zeron.scan.TokenType.CARET_EQUAL;
import static com.maruseron.zeron.scan.TokenType.CASE;
import static com.maruseron.zeron.scan.TokenType.CHAR;
import static com.maruseron.zeron.scan.TokenType.CLASS;
import static com.maruseron.zeron.scan.TokenType.COLON;
import static com.maruseron.zeron.scan.TokenType.COLON_COLON;
import static com.maruseron.zeron.scan.TokenType.COMMA;
import static com.maruseron.zeron.scan.TokenType.CONSTRUCTOR;
import static com.maruseron.zeron.scan.TokenType.CONTINUE;
import static com.maruseron.zeron.scan.TokenType.CONTRACT;
import static com.maruseron.zeron.scan.TokenType.DEFAULT;
import static com.maruseron.zeron.scan.TokenType.DOC_COMMENT;
import static com.maruseron.zeron.scan.TokenType.DOT;
import static com.maruseron.zeron.scan.TokenType.DOT_DOT;
import static com.maruseron.zeron.scan.TokenType.DOT_DOT_LT;
import static com.maruseron.zeron.scan.TokenType.DOUBLE;
import static com.maruseron.zeron.scan.TokenType.EFFECT;
import static com.maruseron.zeron.scan.TokenType.ELLIPSIS;
import static com.maruseron.zeron.scan.TokenType.ELSE;
import static com.maruseron.zeron.scan.TokenType.EOF;
import static com.maruseron.zeron.scan.TokenType.EQUAL;
import static com.maruseron.zeron.scan.TokenType.EQUAL_EQUAL;
import static com.maruseron.zeron.scan.TokenType.EQUAL_EQUAL_EQUAL;
import static com.maruseron.zeron.scan.TokenType.EXTENSION;
import static com.maruseron.zeron.scan.TokenType.EXTERNAL;
import static com.maruseron.zeron.scan.TokenType.FALSE;
import static com.maruseron.zeron.scan.TokenType.FN;
import static com.maruseron.zeron.scan.TokenType.FOR;
import static com.maruseron.zeron.scan.TokenType.GREATER;
import static com.maruseron.zeron.scan.TokenType.GREATER_EQUAL;
import static com.maruseron.zeron.scan.TokenType.HANDLE;
import static com.maruseron.zeron.scan.TokenType.HUH;
import static com.maruseron.zeron.scan.TokenType.HUH_DOT;
import static com.maruseron.zeron.scan.TokenType.HUH_HUH;
import static com.maruseron.zeron.scan.TokenType.HUH_HUH_EQUAL;
import static com.maruseron.zeron.scan.TokenType.IDENTIFIER;
import static com.maruseron.zeron.scan.TokenType.IF;
import static com.maruseron.zeron.scan.TokenType.IMPORT;
import static com.maruseron.zeron.scan.TokenType.IN;
import static com.maruseron.zeron.scan.TokenType.INT;
import static com.maruseron.zeron.scan.TokenType.IS;
import static com.maruseron.zeron.scan.TokenType.LEFT_ARROW;
import static com.maruseron.zeron.scan.TokenType.LEFT_BRACE;
import static com.maruseron.zeron.scan.TokenType.LEFT_BRACKET;
import static com.maruseron.zeron.scan.TokenType.LEFT_PAREN;
import static com.maruseron.zeron.scan.TokenType.LESS;
import static com.maruseron.zeron.scan.TokenType.LESS_EQUAL;
import static com.maruseron.zeron.scan.TokenType.LET;
import static com.maruseron.zeron.scan.TokenType.LONG;
import static com.maruseron.zeron.scan.TokenType.LOOP;
import static com.maruseron.zeron.scan.TokenType.MATCH;
import static com.maruseron.zeron.scan.TokenType.MINUS;
import static com.maruseron.zeron.scan.TokenType.MINUS_EQUAL;
import static com.maruseron.zeron.scan.TokenType.MUT;
import static com.maruseron.zeron.scan.TokenType.NAMESPACE;
import static com.maruseron.zeron.scan.TokenType.NOT;
import static com.maruseron.zeron.scan.TokenType.NULL;
import static com.maruseron.zeron.scan.TokenType.OBJECT;
import static com.maruseron.zeron.scan.TokenType.OR;
import static com.maruseron.zeron.scan.TokenType.PACKAGE;
import static com.maruseron.zeron.scan.TokenType.PATTERN;
import static com.maruseron.zeron.scan.TokenType.PERCENT;
import static com.maruseron.zeron.scan.TokenType.PERCENT_EQUAL;
import static com.maruseron.zeron.scan.TokenType.PERFORM;
import static com.maruseron.zeron.scan.TokenType.PERFORMS;
import static com.maruseron.zeron.scan.TokenType.PIPE;
import static com.maruseron.zeron.scan.TokenType.PIPE_APPLY;
import static com.maruseron.zeron.scan.TokenType.PIPE_BIND;
import static com.maruseron.zeron.scan.TokenType.PIPE_EQUAL;
import static com.maruseron.zeron.scan.TokenType.PIPE_FILTER;
import static com.maruseron.zeron.scan.TokenType.PIPE_MAP;
import static com.maruseron.zeron.scan.TokenType.PLUS;
import static com.maruseron.zeron.scan.TokenType.PLUS_EQUAL;
import static com.maruseron.zeron.scan.TokenType.PRIVATE;
import static com.maruseron.zeron.scan.TokenType.PROPERTY;
import static com.maruseron.zeron.scan.TokenType.PUBLIC;
import static com.maruseron.zeron.scan.TokenType.RETURN;
import static com.maruseron.zeron.scan.TokenType.RIGHT_BRACE;
import static com.maruseron.zeron.scan.TokenType.RIGHT_BRACKET;
import static com.maruseron.zeron.scan.TokenType.RIGHT_PAREN;
import static com.maruseron.zeron.scan.TokenType.SEALED;
import static com.maruseron.zeron.scan.TokenType.SEMICOLON;
import static com.maruseron.zeron.scan.TokenType.SHIFT_LEFT;
import static com.maruseron.zeron.scan.TokenType.SHIFT_LEFT_EQUAL;
import static com.maruseron.zeron.scan.TokenType.SHIFT_RIGHT;
import static com.maruseron.zeron.scan.TokenType.SHIFT_RIGHT_EQUAL;
import static com.maruseron.zeron.scan.TokenType.SLASH;
import static com.maruseron.zeron.scan.TokenType.SLASH_EQUAL;
import static com.maruseron.zeron.scan.TokenType.STAR;
import static com.maruseron.zeron.scan.TokenType.STAR_EQUAL;
import static com.maruseron.zeron.scan.TokenType.STATIC;
import static com.maruseron.zeron.scan.TokenType.STRING;
import static com.maruseron.zeron.scan.TokenType.SUFFIXABLE_NUMBER;
import static com.maruseron.zeron.scan.TokenType.THEN;
import static com.maruseron.zeron.scan.TokenType.THIS;
import static com.maruseron.zeron.scan.TokenType.THROWS;
import static com.maruseron.zeron.scan.TokenType.TILDE;
import static com.maruseron.zeron.scan.TokenType.TRUE;
import static com.maruseron.zeron.scan.TokenType.TYPE;
import static com.maruseron.zeron.scan.TokenType.TYPEOF;
import static com.maruseron.zeron.scan.TokenType.UNDER;
import static com.maruseron.zeron.scan.TokenType.UNSAFE;
import static com.maruseron.zeron.scan.TokenType.UNSIGNED_SHIFT_RIGHT;
import static com.maruseron.zeron.scan.TokenType.UNSIGNED_SHIFT_RIGHT_EQUAL;
import static com.maruseron.zeron.scan.TokenType.UNTIL;
import static com.maruseron.zeron.scan.TokenType.USING;
import static com.maruseron.zeron.scan.TokenType.WHILE;
import static com.maruseron.zeron.scan.TokenType.WITNESS;

public final class Parser {
    private static class ParseError extends RuntimeException {}

    private final List<Token> tokens;
    private final List<Token> comments;
    private final RunDiagnostics runDiagnostics;
    private final List<Diagnostic> diagnostics = new ArrayList<>();
    private final List<ParsedUnit> parsedUnits = new ArrayList<>();
    private final Map<Token, String> documentation = new LinkedHashMap<>();
    private final List<Stmt.AnnotationSite> annotationSites = new ArrayList<>();
    private final String anonymousClassSourceId;
    private final ScopeIdAllocator scopeIds;
    private final List<Token> forExpressionResultKeywords = new ArrayList<>();
    private final List<Token> dataClassInitializerNames = new ArrayList<>();
    private final List<Token> doYieldKeywords = new ArrayList<>();
    private final List<Token> collectIntoKeywords = new ArrayList<>();
    private final List<Token> contractRequiresKeywords = new ArrayList<>();
    private int current = 0;
    private String packageName = "";
    private String currentNamespaceName;
    private String sourcePath;
    private final List<ImportDeclaration> imports = new ArrayList<>();
    private Map<String, TypeParameterDescriptor> activeTypeParameters = Map.of();
    /// The enclosing class type that a contextual `Self` expands to, or null when the parser is
    /// outside a class body. Contracts do not set it: their `Self` is late-bound and handled by
    /// the resolver rather than expanded while parsing.
    private TypeDescriptor activeSelfType;
    private boolean parsingTypeParameterBound;
    private TypeDescriptor bundleTarget;
    private List<TypeParameterDescriptor> bundleTypeParameters = List.of();
    private boolean bundleDefaultMembers;
    /// Non-null only while parsing a declared parameter type. Each anonymous existential found
    /// there is lowered to a hidden type parameter appended to the declared signature.
    private List<TypeParameterDescriptor> pendingAnonymousTypeParameters;
    /// True while parsing a field, property, or local type where ZEP-0106 storage is allowed.
    private boolean allowStoredAnonymousTypeParameters;
    /// Non-null only while parsing the target of an `is` type test. Opening binders are collected
    /// here so the parser can expose their names in the true branch only.
    private List<TypeParameterDescriptor> pendingOpeningTypeParameters;
    private boolean stopQualifiedTypeAtNamedPattern;
    /// The position of the type currently being parsed. Only parameter, receiver, and scoped-result
    /// positions consume a `scoped` marker first; every other position rejects a leading marker with
    /// a targeted diagnostic instead of reading `scoped` as a type name.
    private ScopedTypePosition scopedTypePosition = ScopedTypePosition.DECLARATION;

    private enum ScopedTypePosition {
        DECLARATION,
        TYPE_ARGUMENT,
        HOST_SIGNATURE
    }

    private record LoopMarker(LoopMarker enclosing) {}

    private record LevelMarker(LevelMarker enclosing) {}

    private LoopMarker loopMarker = null;
    private LevelMarker levelMarker = null;
    private boolean parsingDataClassInitializer;
    private boolean parsingStaticFunction;

    private Parser(List<Token> tokens, final RunDiagnostics runDiagnostics) {
        this.runDiagnostics = runDiagnostics == null ? new RunDiagnostics() : runDiagnostics;
        comments = tokens.stream().filter(token -> token.type().isComment()).toList();
        this.tokens = tokens.stream().filter(token -> !token.type().isComment()).toList();
        anonymousClassSourceId = anonymousClassSourceId(this.tokens);
        scopeIds = new ScopeIdAllocator(
                1_000_000_000 + (Integer.parseUnsignedInt(anonymousClassSourceId.substring(0, 8), 16) & 0x1fffffff));
    }

    private static String anonymousClassSourceId(final List<Token> tokens) {
        try {
            final var digest = MessageDigest.getInstance("SHA-256");
            for (final var token : tokens) {
                final var sourcePath = token.span().sourcePath();
                if (sourcePath != null) digest.update(sourcePath.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                digest.update(token.type().name().getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                digest.update(token.lexeme().getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
            }
            return HexFormat.of().formatHex(digest.digest(), 0, 8);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required for stable anonymous object names.", exception);
        }
    }

    private boolean isLiteralSuffixDeclaration() {
        return isSoftKeyword("suffix")
                && current + 2 < tokens.size()
                && tokens.get(current + 1).type() == IDENTIFIER
                && tokens.get(current + 2).type() == LEFT_BRACE;
    }

    private boolean isHandlerLiteralStart() {
        return check(IDENTIFIER)
                && peek().lexeme().equals("handler")
                && current + 1 < tokens.size()
                && tokens.get(current + 1).type() == LEFT_BRACE;
    }

    /// A witness declaration starts with an optional name when a `:` follows the identifier,
    /// either directly or after a type-parameter list.
    private boolean looksLikeWitnessName() {
        if (!check(IDENTIFIER)) return false;
        var index = current + 1;
        if (index < tokens.size() && tokens.get(index).type() == COLON) return true;
        if (index >= tokens.size() || tokens.get(index).type() != LESS) return false;
        var depth = 0;
        for (; index < tokens.size(); index++) {
            final var type = tokens.get(index).type();
            if (type == LESS) {
                depth++;
            } else if (type == GREATER) {
                depth--;
                if (depth == 0) {
                    index++;
                    break;
                }
            } else if (type == SEMICOLON || type == FOR || type == LEFT_BRACE || type == EOF) {
                return false;
            }
        }
        return index < tokens.size() && tokens.get(index).type() == COLON;
    }

    /// A `do` block starts with the soft keyword `do` followed by its clause block, optionally
    /// prefixed by a declared constructor in angle brackets.
    private boolean isDoExpressionStart() {
        if (!check(IDENTIFIER) || !peek().lexeme().equals("do") || current + 1 >= tokens.size()) {
            return false;
        }
        final var next = tokens.get(current + 1).type();
        return next == LEFT_BRACE || next == LESS;
    }

    private Stmt.LiteralSuffix literalSuffix(final Token keyword) {
        final var name = consume(IDENTIFIER, "Expect suffix identifier after 'suffix'.");
        consume(LEFT_BRACE, "Expect '{' after suffix identifier.");
        final var factories = new ArrayList<Stmt.LiteralSuffixFactory>();
        final var categories = new java.util.HashSet<Stmt.LiteralSuffixCategory>();
        while (!check(RIGHT_BRACE) && !isAtEnd()) {
            final var categoryToken = consume(IDENTIFIER, "Expect literal category in suffix declaration.");
            final var category = switch (categoryToken.lexeme()) {
                case "integer" -> Stmt.LiteralSuffixCategory.INTEGER;
                case "decimal" -> Stmt.LiteralSuffixCategory.DECIMAL;
                default ->
                    throw error(
                            categoryToken,
                            DiagnosticCatalog.INVALID_NUMERIC_LITERAL_SUFFIX,
                            "Suffix categories must be 'integer' or 'decimal'.");
            };
            if (!categories.add(category)) {
                error(
                        categoryToken,
                        DiagnosticCatalog.INVALID_NUMERIC_LITERAL_SUFFIX,
                        "A suffix can declare only one factory for each literal category.");
            }
            consume(COLON, "Expect ':' after suffix literal category.");
            final var signed = isTrailingFactoryMarker("signed");
            if (signed) advance();
            final var input = suffixInputForm();
            final var constructorName = consume(IDENTIFIER, "Expect named constructor for suffix factory.");
            consume(SEMICOLON, "Expect ';' after suffix factory.");
            factories.add(new Stmt.LiteralSuffixFactory(category, input, signed, constructorName));
        }
        consume(RIGHT_BRACE, "Expect '}' after suffix declaration.");
        if (factories.isEmpty()) {
            error(
                    keyword,
                    DiagnosticCatalog.INVALID_NUMERIC_LITERAL_SUFFIX,
                    "A suffix declaration must support at least one literal category.");
        }
        return new Stmt.LiteralSuffix(name, factories);
    }

    /// A soft keyword that introduces a factory form rather than naming the factory. It counts only
    /// when another identifier still follows it, so `ofInt` and a factory named `text` keep working.
    private boolean isTrailingFactoryMarker(final String lexeme) {
        return isSoftKeyword(lexeme)
                && current + 1 < tokens.size()
                && tokens.get(current + 1).type() == IDENTIFIER;
    }

    private Stmt.LiteralSuffixInput suffixInputForm() {
        for (final var form : new String[] {"text", "string", "int32", "int64", "float64", "exact"}) {
            if (!isTrailingFactoryMarker(form)) continue;
            advance();
            return switch (form) {
                case "text", "string" -> Stmt.LiteralSuffixInput.TEXT;
                case "int32" -> Stmt.LiteralSuffixInput.INT32;
                case "int64" -> Stmt.LiteralSuffixInput.INT64;
                case "float64" -> Stmt.LiteralSuffixInput.FLOAT64;
                default -> Stmt.LiteralSuffixInput.EXACT;
            };
        }
        return null;
    }

    public static Parser of(final List<Token> tokens) {
        return new Parser(tokens, new RunDiagnostics());
    }

    public static Parser of(final List<Token> tokens, final RunDiagnostics runDiagnostics) {
        return new Parser(tokens, runDiagnostics);
    }

    public static Parser of(final ScanResult scanResult) {
        return of(scanResult, new RunDiagnostics());
    }

    public static Parser of(final ScanResult scanResult, final RunDiagnostics runDiagnostics) {
        final var parser = new Parser(scanResult.tokens(), runDiagnostics);
        parser.diagnostics.addAll(scanResult.diagnostics());
        return parser;
    }

    public List<Token> forExpressionResultKeywords() {
        return List.copyOf(forExpressionResultKeywords);
    }

    public List<Token> dataClassInitializerNames() {
        return List.copyOf(dataClassInitializerNames);
    }

    public List<Token> doYieldKeywords() {
        return List.copyOf(doYieldKeywords);
    }

    public List<Token> collectIntoKeywords() {
        return List.copyOf(collectIntoKeywords);
    }

    public List<Token> contractRequiresKeywords() {
        return List.copyOf(contractRequiresKeywords);
    }

    public List<Stmt> parse() {
        return parseCompilationUnit(null).declarations();
    }

    public CompilationUnit parseCompilationUnit(final String sourcePath) {
        return parseCompilationUnit(sourcePath, "");
    }

    public CompilationUnit parseCompilationUnit(final String sourcePath, final String inheritedPackageName) {
        final var result = parseCompilationUnitWithDiagnostics(sourcePath, inheritedPackageName);
        return result.compilationUnit();
    }

    public ParseResult parseCompilationUnitWithDiagnostics(final String sourcePath) {
        return parseCompilationUnitWithDiagnostics(sourcePath, "");
    }

    public List<ParsedUnit> parsedUnits() {
        return List.copyOf(parsedUnits);
    }

    public ParseResult parseCompilationUnitWithDiagnostics(final String sourcePath, final String inheritedPackageName) {
        this.sourcePath = sourcePath;
        parsedUnits.clear();
        packageName = inheritedPackageName == null ? "" : inheritedPackageName;
        if (match(PACKAGE)) {
            try {
                if (!packageName.isEmpty())
                    error(
                            previous(),
                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                            "Bundled declarations cannot override their package.");
                packageName = parseQualifiedName("Expect package name.");
                consume(SEMICOLON, "Expect ';' after package declaration.");
            } catch (ParseError _) {
                synchronizeHeader();
            }
        }
        while (match(IMPORT)) {
            try {
                final var witnessImport = match(WITNESS);
                var target = advance();
                if (target.type() != IDENTIFIER) error(target, "Expect qualified import name.");
                final var suffixImport = !witnessImport && target.lexeme().equals("suffix");
                if (suffixImport) target = advance();
                if (target.type() != IDENTIFIER) error(target, "Expect suffix or qualified import name.");
                final var qualifiedName = new StringBuilder(target.lexeme());
                var onDemand = false;
                while (match(DOT)) {
                    if (match(STAR)) {
                        onDemand = true;
                        break;
                    }
                    qualifiedName
                            .append('.')
                            .append(consume(IDENTIFIER, "Expect name after '.'.")
                                    .lexeme());
                }
                final var localName = onDemand
                        ? ""
                        : match(AS)
                                ? consume(IDENTIFIER, "Expect import alias.").lexeme()
                                : qualifiedName.substring(qualifiedName.lastIndexOf(".") + 1);
                if (onDemand && match(AS))
                    error(
                            previous(),
                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                            "Star imports cannot have aliases.");
                if (suffixImport && onDemand)
                    error(
                            target,
                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                            "Suffix imports must name one suffix and cannot use a wildcard.");
                if (witnessImport && !onDemand && qualifiedName.indexOf(".") < 0) {
                    error(
                            target,
                            DiagnosticCatalog.INVALID_OR_CONFLICTING_IMPORT,
                            "A witness import must name a qualified witness.");
                }
                consume(SEMICOLON, "Expect ';' after import.");
                final var imported = new ImportDeclaration(
                        qualifiedName.toString(), localName, target, onDemand, suffixImport, witnessImport);
                imports.add(imported);
            } catch (ParseError _) {
                synchronizeHeader();
            }
        }
        final var statements = new ArrayList<Stmt>();
        while (!isAtEnd()) {
            final var unitStart = peek();
            final var parsed = declaration();
            if (parsed != null) {
                statements.add(parsed);
                recordParsedUnit(parsed, unitStart);
                if (parsed instanceof Stmt.NewtypeDecl newtype && newtype.validator() != null) {
                    statements.add(validatedNewtypeNamespace(newtype));
                }
            }
        }
        statements.removeIf(statement -> statement == null);
        validateDefaultWitnessPlacement(statements);

        return new ParseResult(
                new CompilationUnit(
                        sourcePath, packageName, imports, statements, false, documentation, annotationSites, tokens),
                diagnostics,
                comments);
    }

    private void recordParsedUnit(final Stmt parsed, final Token unitStart) {
        final var end = previous();
        final var name = declarationName(parsed);
        parsedUnits.add(new ParsedUnit(
                parsed instanceof Stmt.Expression ? UnitKind.EXPRESSION : UnitKind.DECLARATION,
                new SourceSpan(sourcePath, unitStart.span().start(), end.span().end()),
                name == null ? List.of() : List.of(name.lexeme())));
    }

    /// A default witness owns canonical evidence for a type, so it must be declared in the file
    /// that declares the head of its target type.
    private void validateDefaultWitnessPlacement(final List<Stmt> statements) {
        for (final var statement : statements) {
            if (!(statement instanceof Stmt.Witness witness) || !witness.isDefault()) continue;
            final var intrinsicOwner = BuiltinTypes.canonicalWitnessPackage(witness.targetType());
            if (intrinsicOwner != null) {
                if (!packageName.equals(intrinsicOwner)) {
                    error(
                            witness.name(),
                            DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                            "A 'default' witness for an intrinsic target must be declared in its "
                                    + "canonical package '" + intrinsicOwner + "'.");
                }
                continue;
            }
            final var targetName = witness.targetType().name();
            final var declaredHere =
                    statements.stream().anyMatch(candidate -> declaresTypeNamed(candidate, targetName));
            if (!declaredHere) {
                error(
                        witness.name(),
                        DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                        "A 'default' witness must be declared in the same file as the type it targets.");
            }
        }
    }

    private boolean declaresTypeNamed(final Stmt statement, final String targetName) {
        if (!(statement instanceof Stmt.ClassDecl
                || statement instanceof Stmt.SumDecl
                || statement instanceof Stmt.ProductDecl
                || statement instanceof Stmt.NewtypeDecl)) {
            return false;
        }
        final var name = declarationName(statement);
        if (name == null) return false;
        final var lexeme = name.lexeme();
        final var simple = lexeme.substring(lexeme.lastIndexOf('.') + 1);
        final var qualified = packageName.isEmpty() ? simple : packageName + "." + simple;
        return targetName.equals(simple) || targetName.equals(qualified);
    }

    private Stmt declaration() {
        try {
            final var annotations = annotationApplications();
            final var declarationStart = peek();
            final var doc = levelMarker == null ? documentationBefore(declarationStart) : null;
            final var parsedDeclaration = parseDeclaration();
            if (!annotations.isEmpty() && parsedDeclaration instanceof Stmt.Namespace) {
                throw error(
                        annotations.getFirst().location(),
                        DiagnosticCatalog.INVALID_ANNOTATION,
                        "Annotations cannot target namespaces.");
            }
            final var declaration = parsedDeclaration == null || annotations.isEmpty()
                    ? parsedDeclaration
                    : new Stmt.AnnotatedDeclaration(parsedDeclaration, annotations);
            if (parsedDeclaration != null && !annotations.isEmpty()) {
                final var target = annotationTarget(parsedDeclaration);
                final var targetName = declarationName(parsedDeclaration);
                if (targetName != null) {
                    final var signature = parsedDeclaration instanceof Stmt.FunctionDeclaration function
                            ? function.typeDescriptor().descriptor()
                            : null;
                    recordAnnotationSite(
                            target,
                            annotationTargetName(targetName.lexeme()),
                            signature,
                            -1,
                            isPublic(parsedDeclaration),
                            annotations);
                }
            }
            final var name = declarationName(declaration);
            if (doc != null
                    && name != null
                    && (!(declaration instanceof Stmt.Namespace) || declarationStart.type() == NAMESPACE)) {
                documentation.put(name, doc);
            }
            return declaration;
        } catch (ParseError error) {
            synchronize();
            return null;
        }
    }

    private Stmt parseDeclaration() {
        try {
            if (levelMarker == null && match(ANNOTATION)) return annotationDeclaration(false);
            if (match(LET)) return letDeclaration();
            if (levelMarker == null && looksLikePredicateDeclaration()) {
                advance();
                consume(FN, "Expect 'fn' after 'predicate'.");
                return fnDeclaration(false, true);
            }
            if (match(FN)) return fnDeclaration();
            if (levelMarker == null && matchSoftKeyword("delegating")) {
                consume(WITNESS, "Expect 'witness' after 'delegating'.");
                return witnessDeclaration(true);
            }
            if (levelMarker == null && match(WITNESS)) {
                return looksLikeBundleDeclaration() ? witnessBundleDeclaration(false, false) : witnessDeclaration();
            }
            if (levelMarker == null && match(DEFAULT)) {
                final var delegating = matchSoftKeyword("delegating");
                consume(
                        WITNESS,
                        delegating ? "Expect 'witness' after 'delegating'." : "Expect 'witness' after 'default'.");
                if (looksLikeBundleDeclaration()) return witnessBundleDeclaration(false, true);
                return witnessDeclaration(false, true, delegating);
            }
            if (levelMarker == null && matchSoftKeyword("handler")) return namedHandlerDeclaration(false);
            if (levelMarker == null && matchSoftKeyword("model")) return modelDeclaration(false);
            if (match(NAMESPACE)) return namespaceDeclaration();
            if (levelMarker == null && isImmutableClassModifierStart()) {
                return immutableClassDeclaration(advance(), false);
            }
            if (match(EFFECT)) return effectDeclarationOrAlias(false);
            if (match(EXTENSION)) return extensionDeclaration(false);
            if (match(EXTERNAL)) {
                if (match(CLASS)) return externalClassDeclaration(false);
                return externalFunctionDeclaration(false);
            }

            if (levelMarker == null && match(PUBLIC)) {
                if (match(LET)) return letDeclaration(true);
                if (match(ANNOTATION)) return annotationDeclaration(true);
                if (matchSoftKeyword("handler")) return namedHandlerDeclaration(true);
                if (matchSoftKeyword("model")) return modelDeclaration(true);
                if (isImmutableClassModifierStart()) return immutableClassDeclaration(advance(), true);
                if (isClassConstructorModeStart()) return qualifiedClassDeclaration(true);
                if (matchSoftKeyword("data")) {
                    consume(CLASS, "Expect 'class' after 'data'.");
                    return classDeclaration(true, false, true);
                }
                if (match(CLASS)) return classDeclaration(true);
                if (match(EFFECT)) return effectDeclarationOrAlias(true);
                if (match(CONTRACT)) return contractDeclaration(true);
                if (match(TYPE)) return typeDeclaration(true);
                if (match(WITNESS)) {
                    return looksLikeBundleDeclaration()
                            ? witnessBundleDeclaration(true, false)
                            : witnessDeclaration(true, false, false);
                }
                if (matchSoftKeyword("delegating")) {
                    consume(WITNESS, "Expect 'witness' after 'delegating'.");
                    return witnessDeclaration(true, false, true);
                }
                if (matchSoftKeyword("newtype")) return newtypeDeclaration(true);
                if (match(SEALED)) {
                    consume(
                            CONTRACT,
                            DiagnosticCatalog.INVALID_SEALED_CONTRACT_DECLARATION,
                            "Only contracts can be sealed.");
                    return contractDeclaration(true, true);
                }
                if (match(EXTERNAL)) {
                    if (match(CLASS)) return externalClassDeclaration(true);
                    return externalFunctionDeclaration(true);
                }
                if (looksLikePredicateDeclaration()) {
                    advance();
                    consume(FN, "Expect 'fn' after 'predicate'.");
                    return fnDeclaration(true, true);
                }
                if (match(FN)) return fnDeclaration(true);
                if (match(EXTENSION)) return extensionDeclaration(true);
                throw error(
                        previous(),
                        DiagnosticCatalog.INVALID_VISIBILITY,
                        "Only values, functions, classes, contracts, types, and extensions may be public.");
            }
            if (levelMarker == null && isClassConstructorModeStart()) return qualifiedClassDeclaration(false);
            if (levelMarker == null && matchSoftKeyword("data")) {
                consume(CLASS, "Expect 'class' after 'data'.");
                return classDeclaration(false, false, true);
            }
            if (levelMarker == null && match(CLASS)) return classDeclaration(false);
            if (levelMarker == null && match(WITNESS)) {
                return looksLikeBundleDeclaration() ? witnessBundleDeclaration(false, false) : witnessDeclaration();
            }
            if (levelMarker == null && match(EFFECT)) return effectDeclarationOrAlias(false);
            if (levelMarker == null && match(CONTRACT)) return contractDeclaration(false);
            if (levelMarker == null && match(TYPE)) return typeDeclaration(false);
            if (levelMarker == null && matchSoftKeyword("newtype")) return newtypeDeclaration(false);
            if (levelMarker == null && match(SEALED)) {
                consume(
                        CONTRACT,
                        DiagnosticCatalog.INVALID_SEALED_CONTRACT_DECLARATION,
                        "Only contracts can be sealed.");
                return contractDeclaration(false, true);
            }

            if (levelMarker != null) return statement();
            throw error(peek(), DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE, "Expected declaration at top level.");
        } catch (ParseError error) {
            synchronize();
            return null;
        }
    }

    private String documentationBefore(final Token declarationStart) {
        final var preceding = comments.stream()
                .filter(comment -> comment.span().end().offset() != null
                        && declarationStart.span().start().offset() != null
                        && comment.span().end().offset()
                                < declarationStart.span().start().offset())
                .toList();
        if (preceding.isEmpty()) return null;
        final var last = preceding.getLast();
        if (last.type() != DOC_COMMENT || last.span().end().line() + 1 != declarationStart.line()) return null;
        final var lines = new ArrayList<String>();
        var expectedLine = last.span().end().line();
        for (var index = preceding.size() - 1; index >= 0; index--) {
            final var comment = preceding.get(index);
            if (comment.type() != DOC_COMMENT || comment.span().end().line() != expectedLine) break;
            var content = comment.lexeme().substring(3);
            if (content.startsWith(" ")) content = content.substring(1);
            lines.addFirst(content);
            expectedLine = comment.span().start().line() - 1;
        }
        return String.join("\n", lines);
    }

    private static Token declarationName(final Stmt declaration) {
        if (declaration == null) return null;
        if (declaration instanceof Stmt.AnnotatedDeclaration annotated) {
            return declarationName(annotated.declaration());
        }
        return switch (declaration) {
            case Stmt.FunctionDeclaration function -> function.name();
            case Stmt.Var variable -> variable.name();
            case Stmt.Namespace namespace -> namespace.name();
            case Stmt.ExternalClass externalClass -> externalClass.name();
            case Stmt.ClassDecl classDeclaration -> classDeclaration.name();
            case Stmt.ContractDecl contract -> contract.name();
            case Stmt.SumDecl sum -> sum.name();
            case Stmt.ProductDecl product -> product.name();
            case Stmt.NewtypeDecl newtype -> newtype.name();
            case Stmt.EffectAliasDecl alias -> alias.name();
            case Stmt.AnnotationDeclaration annotation -> annotation.name();
            default -> null;
        };
    }

    private List<Stmt.AnnotationApplication> annotationApplications() {
        final var annotations = new ArrayList<Stmt.AnnotationApplication>();
        while (match(AT)) {
            final var at = previous();
            final var name = new StringBuilder(
                    consume(IDENTIFIER, "Expect annotation name after '@'.").lexeme());
            while (match(DOT)) {
                name.append('.')
                        .append(consume(IDENTIFIER, "Expect annotation name after '.'.")
                                .lexeme());
            }
            final var annotationName = new Token(IDENTIFIER, name.toString(), null, at.span());
            final var arguments = new ArrayList<Stmt.AnnotationArgument>();
            if (match(LEFT_PAREN)) {
                if (!check(RIGHT_PAREN)) {
                    do {
                        Token argumentName = null;
                        if (check(IDENTIFIER) && checkNext(EQUAL)) {
                            argumentName = advance();
                            advance();
                        }
                        arguments.add(new Stmt.AnnotationArgument(argumentName, expression()));
                    } while (match(COMMA));
                }
                consume(RIGHT_PAREN, "Expect ')' after annotation arguments.");
            }
            annotations.add(new Stmt.AnnotationApplication(annotationName, arguments, at));
        }
        return List.copyOf(annotations);
    }

    private Stmt.AnnotationDeclaration annotationDeclaration(final boolean isPublic) {
        final var name = qualifyDeclaredType(consume(IDENTIFIER, "Expect annotation name."));
        final var parameters = new ArrayList<Stmt.AnnotationParameter>();
        if (match(LEFT_PAREN)) {
            if (!check(RIGHT_PAREN)) {
                do {
                    final var parameterName = consume(IDENTIFIER, "Expect annotation parameter name.");
                    consume(COLON, "Expect ':' after annotation parameter name.");
                    final var type = collectType();
                    final var defaultValue = match(EQUAL) ? expression() : null;
                    parameters.add(new Stmt.AnnotationParameter(parameterName, type, defaultValue));
                } while (match(COMMA));
            }
            consume(RIGHT_PAREN, "Expect ')' after annotation parameters.");
        }
        consumeSoftKeyword("on");
        final var targets = new ArrayList<Stmt.AnnotationTarget>();
        do {
            final var target = advance();
            try {
                targets.add(Stmt.AnnotationTarget.valueOf(target.lexeme().toUpperCase()));
            } catch (IllegalArgumentException exception) {
                throw error(
                        target,
                        DiagnosticCatalog.INVALID_ANNOTATION,
                        "Unknown annotation target '" + target.lexeme() + "'.");
            }
        } while (match(COMMA));
        consume(SEMICOLON, "Expect ';' after annotation declaration.");
        if (targets.isEmpty()) {
            throw error(name, DiagnosticCatalog.INVALID_ANNOTATION, "An annotation must declare at least one target.");
        }
        return new Stmt.AnnotationDeclaration(name, parameters, targets, isPublic);
    }

    private void recordAnnotationSite(
            final Stmt.AnnotationTarget target,
            final String targetName,
            final String signature,
            final int parameterIndex,
            final boolean isPublic,
            final List<Stmt.AnnotationApplication> applications) {
        if (!applications.isEmpty()) {
            annotationSites.add(
                    new Stmt.AnnotationSite(target, targetName, signature, parameterIndex, isPublic, applications));
        }
    }

    private String annotationTargetName(final String name) {
        if (name.contains(".")) return name;
        if (currentNamespaceName != null) {
            final var namespace =
                    packageName.isEmpty() ? currentNamespaceName : packageName + "." + currentNamespaceName;
            return namespace + "." + name;
        }
        return packageName.isEmpty() ? name : packageName + "." + name;
    }

    private static Stmt.AnnotationTarget annotationTarget(final Stmt declaration) {
        return switch (declaration) {
            case Stmt.ClassDecl ignored -> Stmt.AnnotationTarget.CLASS;
            case Stmt.ExternalClass ignored -> Stmt.AnnotationTarget.CLASS;
            case Stmt.ContractDecl ignored -> Stmt.AnnotationTarget.CONTRACT;
            case Stmt.ProductDecl ignored -> Stmt.AnnotationTarget.PRODUCT;
            case Stmt.SumDecl ignored -> Stmt.AnnotationTarget.SUM;
            case Stmt.NewtypeDecl ignored -> Stmt.AnnotationTarget.NEWTYPE;
            case Stmt.ExternalFunction ignored -> Stmt.AnnotationTarget.FUNCTION;
            case Stmt.FunctionDeclaration function ->
                function instanceof Stmt.ExtensionMethod
                        ? Stmt.AnnotationTarget.METHOD
                        : Stmt.AnnotationTarget.FUNCTION;
            default -> null;
        };
    }

    private static boolean isPublic(final Stmt declaration) {
        return switch (declaration) {
            case Stmt.ClassDecl classDeclaration -> classDeclaration.isPublic();
            case Stmt.ExternalClass externalClass -> externalClass.isPublic();
            case Stmt.ContractDecl contractDeclaration -> contractDeclaration.isPublic();
            case Stmt.ProductDecl product -> product.isPublic();
            case Stmt.SumDecl sum -> sum.isPublic();
            case Stmt.NewtypeDecl newtype -> newtype.isPublic();
            case Stmt.EffectAliasDecl alias -> alias.isPublic();
            case Stmt.ExternalFunction externalFunction -> externalFunction.isPublic();
            case Stmt.FunctionDeclaration function -> function.isPublic();
            default -> false;
        };
    }

    private Stmt typeDeclaration(final boolean isPublic) {
        final var name = qualifyDeclaredType(consume(IDENTIFIER, "Expect type name."));
        final var typeParameters = typeParameterDeclaration(name, true, false, true);
        final var enclosingTypeParameters = activeTypeParameters;
        activeTypeParameters = typeParameters;
        try {
            final var derivedContracts = parseDerivedContracts();
            consume(EQUAL, "Expect '=' before type definition.");
            if (match(LEFT_PAREN)) {
                final var components = new ArrayList<Stmt.ProductComponent>();
                if (!check(RIGHT_PAREN)) {
                    do {
                        final var componentDocumentation = documentationBefore(peek());
                        final var componentAnnotations = annotationApplications();
                        final var componentName = consume(IDENTIFIER, "Expect product component name.");
                        consume(COLON, "Expect ':' after product component name.");
                        final var componentType = collectType();
                        components.add(new Stmt.ProductComponent(componentName, componentType));
                        recordAnnotationSite(
                                Stmt.AnnotationTarget.PRODUCT_COMPONENT,
                                annotationTargetName(name.lexeme()) + "." + componentName.lexeme(),
                                componentType.descriptor(),
                                components.size() - 1,
                                isPublic,
                                componentAnnotations);
                        if (componentDocumentation != null) {
                            documentation.put(componentName, componentDocumentation);
                        }
                    } while (match(COMMA));
                }
                consume(RIGHT_PAREN, "Expect ')' after product components.");
                consume(SEMICOLON, "Expect ';' after product declaration.");
                return new Stmt.ProductDecl(
                        name, List.copyOf(typeParameters.values()), components, isPublic, derivedContracts);
            }
            final var cases = new ArrayList<Stmt.SumCase>();
            do {
                final var caseDocumentation = documentationBefore(peek());
                final var caseAnnotations = annotationApplications();
                final var caseName = consume(IDENTIFIER, "Expect sum case name.");
                var caseTypeParameters = Map.<String, TypeParameterDescriptor>of();
                if (check(LESS)) {
                    caseTypeParameters = typeParameterDeclaration(caseName, true, false, false);
                    for (final var parameter : caseTypeParameters.values()) {
                        if (!parameter.bounds().isEmpty()) {
                            error(
                                    caseName,
                                    DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                                    "Contract bounds are not supported on case-local type parameters.");
                        }
                        if (typeParameters.containsKey(parameter.name())) {
                            error(
                                    caseName,
                                    DiagnosticCatalog.DUPLICATE_DECLARATION_COMPONENT,
                                    "A case-local type parameter cannot shadow a sum type parameter.");
                        }
                    }
                }
                final var caseScope = new LinkedHashMap<>(typeParameters);
                caseScope.putAll(caseTypeParameters);
                activeTypeParameters = caseScope;
                final var payloads = new ArrayList<Stmt.SumPayload>();
                try {
                    if (match(LEFT_PAREN)) {
                        if (!check(RIGHT_PAREN)) {
                            do {
                                final var payloadName = consume(IDENTIFIER, "Expect sum payload name.");
                                consume(COLON, "Expect ':' after sum payload name.");
                                payloads.add(new Stmt.SumPayload(payloadName, collectType()));
                            } while (match(COMMA));
                        }
                        consume(RIGHT_PAREN, "Expect ')' after sum payloads.");
                    }
                } finally {
                    activeTypeParameters = typeParameters;
                }
                cases.add(new Stmt.SumCase(caseName, List.copyOf(caseTypeParameters.values()), payloads));
                recordAnnotationSite(
                        Stmt.AnnotationTarget.SUM_CASE,
                        annotationTargetName(name.lexeme()) + "." + caseName.lexeme(),
                        null,
                        -1,
                        isPublic,
                        caseAnnotations);
                if (caseDocumentation != null) documentation.put(caseName, caseDocumentation);
            } while (match(PIPE));
            consume(SEMICOLON, "Expect ';' after sum declaration.");
            return new Stmt.SumDecl(name, List.copyOf(typeParameters.values()), cases, isPublic, derivedContracts);
        } finally {
            activeTypeParameters = enclosingTypeParameters;
        }
    }

    private Stmt.NewtypeDecl newtypeDeclaration(final boolean isPublic) {
        final var name = qualifyDeclaredType(consume(IDENTIFIER, "Expect newtype name."));
        final var typeParameters = typeParameterDeclaration(
                name,
                true,
                false,
                false,
                "Newtype type parameters are invariant; 'out' is not supported on a newtype.");
        final var enclosingTypeParameters = activeTypeParameters;
        activeTypeParameters = typeParameters;
        try {
            final var derivedContracts = parseDerivedContracts();
            consume(EQUAL, "Expect '=' before newtype representation.");
            final var underlyingType = collectType();
            final var validator = matchSoftKeyword("where") ? expression() : null;
            if (validator != null
                    && !(underlyingType instanceof IntDescriptor
                            || underlyingType instanceof FloatDescriptor
                            || underlyingType instanceof BooleanDescriptor
                            || underlyingType instanceof StringDescriptor)) {
                throw error(
                        previous(),
                        DiagnosticCatalog.INVALID_DECLARATION_OR_PROGRAM_STRUCTURE,
                        "Guarded newtypes require an immutable Int, Float, Boolean, or String representation.");
            }
            consume(SEMICOLON, "Expect ';' after newtype declaration.");
            return new Stmt.NewtypeDecl(
                    name, List.copyOf(typeParameters.values()), underlyingType, validator, isPublic, derivedContracts);
        } finally {
            activeTypeParameters = enclosingTypeParameters;
        }
    }

    private List<Token> parseDerivedContracts() {
        if (!matchSoftKeyword("deriving")) return List.of();
        final var contracts = new ArrayList<Token>();
        do {
            final var contract = consume(IDENTIFIER, "Expect a contract name after 'deriving'.");
            final var name = new StringBuilder(contract.lexeme());
            while (match(DOT)) {
                name.append('.')
                        .append(consume(IDENTIFIER, "Expect a contract name after '.'.")
                                .lexeme());
            }
            contracts.add(withLexeme(contract, name.toString()));
        } while (match(COMMA));
        return List.copyOf(contracts);
    }

    private Stmt.Namespace validatedNewtypeNamespace(final Stmt.NewtypeDecl newtype) {
        final var name = newtype.name();
        final var value = new Token(IDENTIFIER, "value", null, name.span());
        final var valueType = newtype.underlyingType();
        final var newtypeType = TypeDescriptor.ofName(name.lexeme());
        final var optionType = TypeDescriptor.genericOf(TypeDescriptor.ofName("zeron.lang.Option"), newtypeType);
        final var newtypeReceiver =
                new Expr.Variable(new Token(IDENTIFIER, name.lexeme(), null, name.span()), TypeDescriptor.ofInfer());
        final var constructor = new Expr.MemberCall(
                newtypeReceiver,
                new Token(IDENTIFIER, "new", null, name.span()),
                name,
                List.of(new Expr.Variable(value, valueType)),
                List.of(),
                TypeDescriptor.ofInfer());
        constructor.setInternalNewtypeConstructor(true);
        final var optionReceiver =
                new Expr.Variable(new Token(IDENTIFIER, "Option", null, name.span()), TypeDescriptor.ofInfer());
        final var some = new Expr.MemberCall(
                optionReceiver,
                new Token(IDENTIFIER, "Some", null, name.span()),
                name,
                List.of(constructor),
                List.of(),
                TypeDescriptor.ofInfer());
        final var none = new Expr.MemberCall(
                new Expr.Variable(new Token(IDENTIFIER, "Option", null, name.span()), TypeDescriptor.ofInfer()),
                new Token(IDENTIFIER, "None", null, name.span()),
                name,
                List.of(),
                List.of(),
                TypeDescriptor.ofInfer());
        final var functionName = new Token(IDENTIFIER, "tryNew", null, name.span());
        final var functionType = TypeDescriptor.functionOf("tryNew", optionType, valueType);
        final var function = new Stmt.Function(
                functionName,
                List.of(value),
                functionType,
                List.of(new Stmt.If(
                        name, newtype.validator(), new Stmt.Return(some, name), new Stmt.Return(none, name))),
                newtype.isPublic());
        final var namespaceName = name.lexeme().substring(name.lexeme().lastIndexOf('.') + 1);
        return new Stmt.Namespace(new Token(IDENTIFIER, namespaceName, null, name.span()), List.of(function));
    }

    private boolean looksLikeBundleDeclaration() {
        if (current >= tokens.size() || !tokens.get(current).lexeme().equals("bundle")) return false;
        return current + 1 >= tokens.size() || tokens.get(current + 1).type() != COLON;
    }

    private Stmt.WitnessBundle witnessBundleDeclaration(final boolean isPublic, final boolean isDefault) {
        final var bundleKeyword = advance();
        final Token sourceName;
        if (check(IDENTIFIER)) {
            sourceName = advance();
        } else {
            sourceName = null;
        }
        if (isDefault && sourceName != null) {
            error(
                    sourceName,
                    DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                    "A 'default' witness bundle cannot declare a name.");
        }
        final var header = sourceName == null ? bundleKeyword : sourceName;
        final var bundleParameters = typeParameterDeclaration(header, true);
        consume(FOR, "Expect 'for' after witness bundle target.");
        final var target = collectType();
        consume(LEFT_BRACE, "Expect '{' before witness bundle members.");
        final var members = new ArrayList<Stmt.Witness>();
        final var previousTarget = bundleTarget;
        final var previousParameters = bundleTypeParameters;
        final var previousDefault = bundleDefaultMembers;
        bundleTarget = target;
        bundleTypeParameters = List.copyOf(bundleParameters.values());
        bundleDefaultMembers = isDefault;
        try {
            while (!check(RIGHT_BRACE) && !isAtEnd()) {
                consume(WITNESS, "Expect 'witness' before each bundle member.");
                final var member = witnessDeclaration(false, false, false);
                member.setBundleName(sourceName == null ? null : sourceName.lexeme());
                members.add(member);
            }
        } finally {
            bundleTarget = previousTarget;
            bundleTypeParameters = previousParameters;
            bundleDefaultMembers = previousDefault;
        }
        final var closingBrace = consume(RIGHT_BRACE, "Expect '}' after witness bundle members.");
        return new Stmt.WitnessBundle(
                sourceName == null ? bundleKeyword : sourceName,
                isPublic,
                isDefault,
                List.copyOf(bundleParameters.values()),
                target,
                members,
                closingBrace);
    }

    private Stmt.Witness witnessDeclaration() {
        return witnessDeclaration(false, false, false);
    }

    private Stmt.Witness witnessDeclaration(final boolean delegating) {
        return witnessDeclaration(false, false, delegating);
    }

    private Stmt.Witness witnessDeclaration(final boolean isPublic, final boolean isDefault, final boolean delegating) {
        final var keyword = previous();
        final var sourceName = looksLikeWitnessName() ? advance() : null;
        final var header = sourceName == null ? keyword : sourceName;
        final var name = keyword;
        final var ownTypeParameters = typeParameterDeclaration(header, true);
        final var typeParameters = new LinkedHashMap<String, TypeParameterDescriptor>();
        for (final var parameter : bundleTypeParameters) typeParameters.put(parameter.name(), parameter);
        typeParameters.putAll(ownTypeParameters);
        final var enclosingTypeParameters = activeTypeParameters;
        activeTypeParameters = new LinkedHashMap<>(typeParameters);
        try {
            if (bundleTarget == null && sourceName != null) consume(COLON, "Expect ':' after witness name.");
            final var contractType = collectType();
            final TypeDescriptor targetType;
            if (bundleTarget != null) {
                targetType = bundleTarget;
            } else {
                consume(FOR, "Expect 'for' between witness contract and target type.");
                targetType = collectType();
            }
            final var higherKinded = targetType instanceof TypeConstructorDescriptor
                    && contractType instanceof GenericDescriptor generic
                    && generic.typeParameters().size() == 1
                    && generic.typeParameters().getFirst() instanceof TypeConstructorDescriptor;
            if ((targetType instanceof TypeConstructorDescriptor) != higherKinded) {
                error(
                        name,
                        DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                        "A constructor witness must use an HKT contract and matching constructor patterns.");
            }
            consume(LEFT_BRACE, "Expect '{' before witness members.");
            final var methods = new ArrayList<Stmt.WitnessMethod>();
            while (!check(RIGHT_BRACE) && !isAtEnd()) {
                final var isStatic = match(STATIC);
                final var markers = matchMethodMarkers();
                if (match(FN) || match(MUT)) {
                    final var declarationToken = previous();
                    if (declarationToken.type() == MUT) {
                        error(
                                declarationToken,
                                DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                                "Witness methods cannot be marked mut.");
                    }
                    final var methodName = consumeMemberName("Expect witness method name.");
                    final var methodTypeParameters = typeParameterDeclaration(methodName, true, true);
                    final var enclosingMethodTypeParameters = activeTypeParameters;
                    activeTypeParameters = new LinkedHashMap<>(enclosingMethodTypeParameters);
                    activeTypeParameters.putAll(methodTypeParameters);
                    final ParsedMethod parsed;
                    try {
                        parsed = methodSignature(
                                methodName,
                                false,
                                List.copyOf(methodTypeParameters.values()),
                                markers.scoped(),
                                markers.once(),
                                markers.borrow());
                        if (parsed.returnRefinement() != null) {
                            error(
                                    parsed.returnRefinement().where(),
                                    DiagnosticCatalog.UNSUPPORTED_RETURN_REFINEMENT_TARGET,
                                    "Witness methods do not support return refinements in version 1.");
                        }
                    } finally {
                        activeTypeParameters = enclosingMethodTypeParameters;
                    }
                    // A declared receiver names the reference the operation mutates, so it is also
                    // allowed for a mutating operation on a first-order contract.
                    final var sourceMethod = new Stmt.Function(
                            methodName,
                            parsed.parameters(),
                            parsed.typeDescriptor(),
                            parsed.body(),
                            false,
                            parsed.defaultValues(),
                            parsed.parameters().size()
                                    - (parsed.variadic() ? 1 : 0)
                                    - parsed.defaultValues().size(),
                            parsed.variadic());
                    final var helperName = new Token(
                            IDENTIFIER,
                            SyntheticNames.witnessMethod(
                                    name,
                                    parsed.typeDescriptor().receiverContext().jvmName(methodName.lexeme())),
                            null,
                            methodName.span());
                    final var helperParameters = new ArrayList<Token>();
                    final var implicitReceiver = !higherKinded && !isStatic && !parsed.receiverParameter();
                    if (implicitReceiver) {
                        helperParameters.add(new Token(THIS, "this", null, methodName.span()));
                    }
                    helperParameters.addAll(parsed.parameters());
                    final var helperTypes = new ArrayList<TypeDescriptor>();
                    if (implicitReceiver) helperTypes.add(targetType);
                    helperTypes.addAll(parsed.typeDescriptor().parameters());
                    final var helperTypeParameters = new ArrayList<TypeParameterDescriptor>(typeParameters.values());
                    helperTypeParameters.addAll(methodTypeParameters.values());
                    helperTypeParameters.addAll(parsed.typeDescriptor().anonymousExistentialTypeParameters());
                    final var helperType = witnessHelperType(
                            helperName.lexeme(),
                            parsed,
                            helperTypes,
                            helperTypeParameters,
                            implicitReceiver ? 0 : (parsed.receiverParameter() ? 0 : -1));
                    final var implementation = new Stmt.Function(
                            helperName,
                            helperParameters,
                            helperType,
                            parsed.body(),
                            false,
                            parsed.defaultValues(),
                            (implicitReceiver ? 1 : 0)
                                    + parsed.parameters().size()
                                    - (parsed.variadic() ? 1 : 0)
                                    - parsed.defaultValues().size(),
                            parsed.variadic());
                    methods.add(new Stmt.WitnessMethod(methodName, sourceMethod, implementation, isStatic));
                    continue;
                }
                if (isStatic) {
                    error(
                            previous(),
                            DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                            "The 'static' modifier is only valid on witness methods.");
                }
                if (markers.any()) {
                    error(
                            previous(),
                            DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                            "The receiver modifiers are only valid on witness methods.");
                }
                final var member = consume(IDENTIFIER, "Expect witness method declaration.");
                if (match(EQUAL)) {
                    throw error(
                            member,
                            DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                            "Witness factory mappings were removed with contract constructor requirements.");
                }
                throw error(
                        member,
                        DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                        "Witness members must be declared with 'fn'.");
            }
            final var closingBrace = consume(RIGHT_BRACE, "Expect '}' after witness members.");
            if (sourceName == null && bundleTarget == null) {
                if (!isDefault) {
                    runDiagnostics.lint(Diagnostic.atToken(
                                    DiagnosticCatalog.ANONYMOUS_WITNESS_DEPRECATED,
                                    keyword,
                                    keyword.span().sourcePath(),
                                    "Anonymous witness declarations are deprecated.")
                            .withHelps(List.of(new DiagnosticHelp("Name the witness and its declaration, for example "
                                    + "`witness BufferDisplay<T>: Display for Buffer<T>`."))));
                }
                if (isPublic)
                    error(
                            keyword,
                            DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                            "'public' witness declarations require a name.");
            } else if (isDefault) {
                error(
                        sourceName,
                        DiagnosticCatalog.INVALID_WITNESS_DECLARATION,
                        "A 'default' witness cannot declare a name; its identity is derived from its "
                                + "contract and target.");
            }
            final var effectiveDefault = isDefault || bundleDefaultMembers;
            final var witness = new Stmt.Witness(
                    keyword,
                    sourceName,
                    isPublic,
                    effectiveDefault,
                    List.copyOf(typeParameters.values()),
                    contractType,
                    targetType,
                    methods,
                    false,
                    List.of(),
                    higherKinded,
                    closingBrace,
                    delegating);
            return witness;
        } finally {
            activeTypeParameters = enclosingTypeParameters;
        }
    }

    private Stmt.Namespace namespaceDeclaration() {
        final var name = consume(IDENTIFIER, "Expect namespace name.");
        consume(LEFT_BRACE, "Expect '{' after namespace name.");
        final var members = new ArrayList<Stmt>();
        final var enclosingNamespace = currentNamespaceName;
        currentNamespaceName = name.lexeme();
        try {
            while (!check(RIGHT_BRACE) && !isAtEnd()) {
                final var member = declaration();
                final var underlying =
                        member instanceof Stmt.AnnotatedDeclaration annotated ? annotated.declaration() : member;
                if (underlying instanceof Stmt.FunctionDeclaration
                        || underlying instanceof Stmt.Var variable
                                && !variable.mutability().isReassignable()) {
                    members.add(member);
                } else {
                    error(
                            name,
                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                            "Namespaces may contain only functions and immutable values.");
                }
            }
        } finally {
            currentNamespaceName = enclosingNamespace;
        }
        consume(RIGHT_BRACE, "Expect '}' after namespace members.");
        return new Stmt.Namespace(name, members);
    }

    private Stmt.Namespace extensionDeclaration(final boolean isPublic) {
        final var declarationName = previous();
        final var extensionTypeParameters = typeParameterDeclaration(declarationName, true);
        final var enclosingTypeParameters = activeTypeParameters;
        final var enclosingSelfType = activeSelfType;
        activeTypeParameters = extensionTypeParameters;
        activeSelfType = null;
        try {
            final var receiverType = collectType();
            final var receiverBase =
                    receiverType instanceof GenericDescriptor generic ? generic.baseType() : receiverType;
            if (!(receiverBase instanceof NominalDescriptor) && !isSupportedBuiltinExtensionReceiver(receiverBase)) {
                error(
                        declarationName,
                        DiagnosticCatalog.INVALID_DECLARATION_OR_PROGRAM_STRUCTURE,
                        "Extensions can target only nominal Zeron types and supported built-in types.");
            }
            final var receiverName =
                    receiverBase instanceof NominalDescriptor nominal ? nominal.name() : receiverBase.name();
            final var simpleReceiverName = receiverName.substring(receiverName.lastIndexOf('.') + 1);
            consume(LEFT_BRACE, "Expect '{' before extension methods.");
            final var methods = new ArrayList<Stmt>();
            while (!check(RIGHT_BRACE) && !isAtEnd()) {
                final var memberDocumentation = documentationBefore(peek());
                final var memberAnnotations = annotationApplications();
                final var methodPublic = match(PUBLIC);
                final var markers = matchMethodMarkers();
                final var isScoped = markers.scoped();
                final var isOnce = markers.once();
                final var isBorrow = markers.borrow();
                final var isMutating = match(MUT);
                if (match(PROPERTY)) {
                    if (isScoped) {
                        error(
                                previous(),
                                DiagnosticCatalog.INVALID_PROPERTY_DECLARATION,
                                "Extension properties cannot be scoped; declare a scoped method instead.");
                    }
                    if (isOnce || isBorrow) {
                        error(
                                previous(),
                                DiagnosticCatalog.INVALID_PROPERTY_DECLARATION,
                                "Extension properties cannot consume or borrow their receiver.");
                    }
                    if (isMutating) {
                        error(
                                previous(),
                                DiagnosticCatalog.INVALID_PROPERTY_DECLARATION,
                                "Extension properties cannot be mutable.");
                    }
                    final var propertyName = consume(IDENTIFIER, "Expect extension property name.");
                    consume(COLON, "Expect ':' after extension property name.");
                    final var property = classProperty(propertyName, methodPublic, false);
                    if (property.getterBody() == null
                            || property.setterBody() != null
                            || property.initializer() != null) {
                        error(
                                propertyName,
                                DiagnosticCatalog.INVALID_PROPERTY_DECLARATION,
                                "An extension property requires a getter and cannot have an initializer or setter.");
                    }
                    final var receiverParameter = new Token(THIS, "this", null, propertyName.span());
                    final var functionType = TypeDescriptor.functionWithEffectsOf(
                            propertyName.lexeme(),
                            property.type(),
                            List.of(receiverType),
                            List.copyOf(extensionTypeParameters.values()),
                            List.of());
                    methods.add(new Stmt.ExtensionMethod(
                            propertyName,
                            List.of(receiverParameter),
                            functionType,
                            isPublic && property.isPublic(),
                            false,
                            property.getterBody(),
                            List.of(),
                            1,
                            false,
                            receiverType,
                            List.copyOf(extensionTypeParameters.values()),
                            List.of(),
                            true));
                    recordAnnotationSite(
                            Stmt.AnnotationTarget.PROPERTY,
                            receiverName + "." + propertyName.lexeme(),
                            property.type().descriptor(),
                            -1,
                            isPublic && methodPublic,
                            memberAnnotations);
                    if (memberDocumentation != null) {
                        documentation.put(propertyName, memberDocumentation);
                    }
                    continue;
                }
                consume(
                        FN,
                        markers.any()
                                ? "Expect 'fn' after the method modifiers."
                                : "Extension methods must be declared with 'fn'.");
                final var methodName = consumeMemberName("Expect extension method name.");
                final var methodTypeParameters = typeParameterDeclaration(methodName, true, true, false, true);
                final var enclosingMethodParameters = activeTypeParameters;
                activeTypeParameters = new LinkedHashMap<>(enclosingMethodParameters);
                activeTypeParameters.putAll(methodTypeParameters);
                try {
                    final var parsed = methodSignature(
                            methodName, false, List.copyOf(methodTypeParameters.values()), isScoped, isOnce, isBorrow);
                    if (parsed.returnRefinement() != null) {
                        error(
                                parsed.returnRefinement().where(),
                                DiagnosticCatalog.UNSUPPORTED_RETURN_REFINEMENT_TARGET,
                                "Extension methods do not support return refinements in version 1.");
                    }
                    if (parsed.receiverParameter()) {
                        error(
                                methodName,
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "Extension methods already have an implicit receiver.");
                    }
                    final var functionParameters = new ArrayList<TypeDescriptor>();
                    final TypeDescriptor callReceiverType =
                            isMutating ? new ReferenceDescriptor(receiverType) : receiverType;
                    functionParameters.add(callReceiverType);
                    functionParameters.addAll(parsed.typeDescriptor().parameters());
                    final var allTypeParameters =
                            new ArrayList<TypeParameterDescriptor>(extensionTypeParameters.values());
                    allTypeParameters.addAll(methodTypeParameters.values());
                    allTypeParameters.addAll(parsed.typeDescriptor().anonymousExistentialTypeParameters());
                    final var functionType = TypeDescriptor.functionWithEffectsOf(
                            methodName.lexeme(),
                            parsed.typeDescriptor().returnType(),
                            functionParameters,
                            allTypeParameters,
                            parsed.typeDescriptor().raisedEffects());
                    // An extension has no `Self`; its receiver is the first invocation parameter, so
                    // the scoped receiver flag is expressed as that parameter's flag.
                    final var scopedParameters =
                            new ArrayList<Boolean>(parsed.scopedParameters().size() + 1);
                    scopedParameters.add(isScoped);
                    scopedParameters.addAll(parsed.scopedParameters());
                    // The receiver is the first invocation parameter, so affinity and borrowing on the
                    // extension receiver are expressed through the method flags.
                    final var onceParameters = new ArrayList<Boolean>(
                            parsed.typeDescriptor().onceParameterFlags().size() + 1);
                    onceParameters.add(isOnce);
                    onceParameters.addAll(parsed.typeDescriptor().onceParameterFlags());
                    final var extensionModes = new ArrayList<ParameterMode>();
                    extensionModes.add(
                            isBorrow ? ParameterMode.BORROW : isOnce ? ParameterMode.ONCE : ParameterMode.ORDINARY);
                    extensionModes.addAll(parsed.typeDescriptor().parameterModes());
                    final var extensionBorrowOnce = new ArrayList<Boolean>();
                    extensionBorrowOnce.add(false);
                    extensionBorrowOnce.addAll(parsed.typeDescriptor().borrowOnceParameterFlags());
                    functionType
                            .withScopedSignature(List.copyOf(scopedParameters), false, parsed.scopedResult())
                            .withAffinitySignature(
                                    List.copyOf(onceParameters),
                                    false,
                                    parsed.typeDescriptor().onceResult(),
                                    isBorrow)
                            .withParameterModes(extensionModes, extensionBorrowOnce);
                    final var parameterTokens = new ArrayList<Token>();
                    parameterTokens.add(new Token(THIS, "this", null, methodName.span()));
                    parameterTokens.addAll(parsed.parameters());
                    final var extensionRefinements = new ArrayList<Stmt.ParameterRefinement>();
                    extensionRefinements.add(null);
                    extensionRefinements.addAll(parsed.parameterRefinements());
                    methods.add(new Stmt.ExtensionMethod(
                            methodName,
                            parameterTokens,
                            functionType,
                            isPublic && methodPublic,
                            isMutating,
                            parsed.body(),
                            parsed.defaultValues(),
                            parsed.parameters().size()
                                    + 1
                                    - parsed.defaultValues().size(),
                            parsed.variadic(),
                            receiverType,
                            List.copyOf(extensionTypeParameters.values()),
                            List.copyOf(methodTypeParameters.values()),
                            false,
                            Stmt.alignedList(extensionRefinements)));
                    recordAnnotationSite(
                            Stmt.AnnotationTarget.METHOD,
                            receiverName + "." + methodName.lexeme(),
                            functionType.descriptor(),
                            -1,
                            isPublic && methodPublic,
                            memberAnnotations);
                    for (var index = 0; index < parsed.parameterAnnotations().size(); index++) {
                        recordAnnotationSite(
                                Stmt.AnnotationTarget.PARAMETER,
                                receiverName + "." + methodName.lexeme(),
                                functionType.descriptor(),
                                index,
                                isPublic && methodPublic,
                                parsed.parameterAnnotations().get(index));
                    }
                    if (memberDocumentation != null) {
                        documentation.put(methodName, memberDocumentation);
                    }
                } finally {
                    activeTypeParameters = enclosingMethodParameters;
                }
            }
            consume(RIGHT_BRACE, "Expect '}' after extension methods.");
            return new Stmt.Namespace(new Token(IDENTIFIER, simpleReceiverName, null, declarationName.span()), methods);
        } finally {
            activeTypeParameters = enclosingTypeParameters;
            activeSelfType = enclosingSelfType;
        }
    }

    private static boolean isSupportedBuiltinExtensionReceiver(final TypeDescriptor receiverType) {
        return BuiltinTypes.supportsExtensionReceiver(receiverType);
    }

    private Stmt letDeclaration() {
        return letDeclaration(false);
    }

    private Stmt letDeclaration(final boolean isPublic) {
        final var mutability = match(MUT) ? BindingMutability.REASSIGNABLE : BindingMutability.IMMUTABLE;
        if (isPublic && mutability.isReassignable()) {
            error(peek(), DiagnosticCatalog.INVALID_TOP_LEVEL_VALUE, "Public top-level values must be immutable.");
        }
        final var name = consume(IDENTIFIER, "Expect binding name.");

        TypeDescriptor type = TypeDescriptor.ofInfer();
        if (match(COLON)) {
            type = collectStoredType();
        }

        Expr initializer = null;
        if (match(EQUAL)) {
            initializer = expression();
        }

        consume(SEMICOLON, "Expect ';' after variable declaration.");
        return new Stmt.Var(name, type, initializer, mutability, isPublic);
    }

    private Stmt.Var namedHandlerDeclaration(final boolean isPublic) {
        final var keyword = previous();
        final var name = consume(IDENTIFIER, "Expect handler name.");
        final var literal = handlerLiteral(keyword);
        return new Stmt.Var(name, TypeDescriptor.ofInfer(), literal, BindingMutability.IMMUTABLE, isPublic);
    }

    private Stmt.Var modelDeclaration(final boolean isPublic) {
        final var keyword = previous();
        final var name = consume(IDENTIFIER, "Expect model name.");
        consume(IS, "Expect 'is' after the model name.");
        final var contractName = unresolvedTypeToken(consume(IDENTIFIER, "Expect the contract after 'is'."));
        final var hasTypeArguments = match(LESS);
        final var typeArguments = hasTypeArguments ? collectTypeArguments() : List.<TypeDescriptor>of();
        if (hasTypeArguments) consume(GREATER, "Expect '>' after contract type arguments.");
        final var contract = new Stmt.ContractUse(contractName, typeArguments);
        consume(LEFT_BRACE, "Expect '{' before model clauses.");

        final var mappings = new ArrayList<Expr.ModelLiteral.Mapping>();
        final var assignments = new ArrayList<Expr.ModelLiteral.Assignment>();
        while (!check(RIGHT_BRACE) && !isAtEnd()) {
            final var annotations = annotationApplications();
            final var property = consume(IDENTIFIER, "Expect a property name in the model body.");
            if (match(ARROW)) {
                final var externalName = consume(STRING, "Expect a string literal after '->'.");
                mappings.add(new Expr.ModelLiteral.Mapping(property, externalName, annotations));
                recordAnnotationSite(
                        Stmt.AnnotationTarget.MAPPING,
                        annotationTargetName(name.lexeme()) + "." + property.lexeme(),
                        null,
                        -1,
                        isPublic,
                        annotations);
                match(SEMICOLON);
            } else if (match(EQUAL)) {
                if (!annotations.isEmpty()) {
                    throw error(
                            property,
                            DiagnosticCatalog.INVALID_ANNOTATION,
                            "Annotations are only valid on field-mapping clauses, not on model "
                                    + "property assignments.");
                }
                assignments.add(new Expr.ModelLiteral.Assignment(property, expression()));
                consume(SEMICOLON, "Expect ';' after a model property assignment.");
            } else {
                throw error(
                        peek(),
                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                        "Expect '->' or '=' after a property name in a model body.");
            }
        }
        consume(RIGHT_BRACE, "Expect '}' after model clauses.");
        return new Stmt.Var(
                name,
                TypeDescriptor.ofInfer(),
                new Expr.ModelLiteral(keyword, name, contract, mappings, assignments),
                BindingMutability.IMMUTABLE,
                isPublic);
    }

    private Stmt.Function fnDeclaration() {
        return fnDeclaration(false, false);
    }

    private Stmt.Function fnDeclaration(final boolean isPublic) {
        return fnDeclaration(isPublic, false);
    }

    private boolean looksLikePredicateDeclaration() {
        return check(IDENTIFIER) && peek().lexeme().equals("predicate") && checkNext(FN);
    }

    private Stmt.Function fnDeclaration(final boolean isPublic, final boolean predicate) {
        final var name = consume(IDENTIFIER, "Expect function name.");
        if (predicate && check(DOT)) {
            throw error(
                    peek(),
                    DiagnosticCatalog.INVALID_PREDICATE_DECLARATION,
                    "A predicate function cannot declare a receiver.");
        }
        final var typeParameters = typeParameterDeclaration(name, true, false, false, true);
        if (predicate && !typeParameters.isEmpty()) {
            throw error(
                    name,
                    DiagnosticCatalog.INVALID_PREDICATE_DECLARATION,
                    "Predicate functions cannot declare type parameters; use an ordinary Boolean function.");
        }
        final var enclosingTypeParameters = activeTypeParameters;
        activeTypeParameters = typeParameters;
        try {
            return parseFunctionDeclaration(name, typeParameters, isPublic, predicate);
        } finally {
            activeTypeParameters = enclosingTypeParameters;
        }
    }

    private Stmt.ExternalFunction externalFunctionDeclaration(final boolean isPublic) {
        if (levelMarker != null) {
            throw error(
                    previous(),
                    DiagnosticCatalog.INVALID_EXTERNAL_FUNCTION_DECLARATION,
                    "External JVM functions are only allowed at top level.");
        }
        consume(FN, "Expect 'fn' after 'external'.");
        final var name = consume(IDENTIFIER, "Expect external function name.");
        if (check(LESS)) {
            throw error(
                    peek(),
                    DiagnosticCatalog.UNSUPPORTED_JAVA_INTEROP_FEATURE,
                    "External JVM functions cannot be generic in this implementation.");
        }
        consume(LEFT_PAREN, "Expect '(' after external function name.");
        final var parameterNames = new ArrayList<Token>();
        final var parameterTypes = new ArrayList<TypeDescriptor>();
        final var defaultValues = new ArrayList<Expr>();
        final var parameterAnnotations = new ArrayList<List<Stmt.AnnotationApplication>>();
        var hasDefault = false;
        var variadic = false;
        if (!check(RIGHT_PAREN)) {
            do {
                if (variadic) {
                    throw error(
                            peek(),
                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                            "A variadic parameter must be last.");
                }
                if (parameterNames.size() >= 254)
                    error(
                            peek(),
                            DiagnosticCatalog.TOO_MANY_PARAMETERS_OR_ARGUMENTS,
                            "Can't have more than 254 parameters.");
                final var annotations = annotationApplications();
                final var parameterName = consume(IDENTIFIER, "Expect parameter name.");
                parameterNames.add(parameterName);
                parameterAnnotations.add(annotations);
                consume(COLON, "Expect ':' after parameter name.");
                final var parameterType = collectHostType();
                variadic = match(ELLIPSIS);
                parameterTypes.add(variadic ? TypeDescriptor.arrayOf(parameterType) : parameterType);
                if (variadic && check(EQUAL)) {
                    throw error(
                            peek(),
                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                            "A variadic parameter cannot have a default.");
                }
                if (match(EQUAL)) {
                    hasDefault = true;
                    defaultValues.add(expression());
                } else if (hasDefault && !variadic) {
                    error(
                            peek(),
                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                            "Parameters with defaults must form a trailing suffix.");
                }
            } while (match(COMMA));
        }
        consume(RIGHT_PAREN, "Expect ')' after parameters.");
        consume(COLON, "External JVM functions require an explicit return type.");
        final var returnType = collectHostType();
        if (matchSoftKeyword("where")) {
            error(
                    previous(),
                    DiagnosticCatalog.UNSUPPORTED_RETURN_REFINEMENT_TARGET,
                    "External functions do not support return refinements in version 1.");
        }
        final var exceptionMappings = parseExternalExceptionMappings();
        consume(SEMICOLON, "Expect ';' after external function declaration.");
        final var raisedEffects = exceptionMappings.stream()
                .map(Stmt.ExternalExceptionMapping::effectType)
                .distinct()
                .toList();
        final var descriptor = TypeDescriptor.functionWithEffectsOf(
                name.lexeme(), returnType, parameterTypes, List.of(), raisedEffects);
        for (var index = 0; index < parameterAnnotations.size(); index++) {
            recordAnnotationSite(
                    Stmt.AnnotationTarget.PARAMETER,
                    annotationTargetName(name.lexeme()),
                    descriptor.descriptor(),
                    index,
                    isPublic,
                    parameterAnnotations.get(index));
        }
        return new Stmt.ExternalFunction(
                name,
                List.copyOf(parameterNames),
                descriptor,
                isPublic,
                List.copyOf(defaultValues),
                parameterNames.size() - (variadic ? 1 : 0) - defaultValues.size(),
                variadic,
                exceptionMappings);
    }

    private Stmt.ExternalClass externalClassDeclaration(final boolean isPublic) {
        if (levelMarker != null) {
            throw error(
                    previous(),
                    DiagnosticCatalog.INVALID_EXTERNAL_FUNCTION_DECLARATION,
                    "External classes are only allowed at top level.");
        }
        final var name = consume(IDENTIFIER, "Expect external class name.");
        consume(EQUAL, "Expect '=' after external class name.");
        final var target = consume(STRING, "Expect Java binary class name string.");
        final var binaryName = (String) target.literal();
        if (binaryName == null || binaryName.isBlank()) {
            throw error(
                    target,
                    DiagnosticCatalog.INVALID_EXTERNAL_FUNCTION_DECLARATION,
                    "External class target must be a non-empty Java binary name.");
        }
        consume(LEFT_BRACE, "Expect '{' before external class members.");
        final var constructors = new ArrayList<Stmt.ExternalConstructor>();
        final var methods = new ArrayList<Stmt.ExternalMethod>();
        final var properties = new ArrayList<Stmt.ExternalStaticProperty>();
        while (!check(RIGHT_BRACE) && !isAtEnd()) {
            final var memberDocumentation = documentationBefore(peek());
            final var memberAnnotations = annotationApplications();
            final var isMemberPublic = match(PUBLIC);
            final var isMutating = match(MUT);
            final var isStatic = match(STATIC);
            if (isConstructorQualifierStart()) {
                error(
                        peek(),
                        DiagnosticCatalog.INVALID_EXTERNAL_FUNCTION_DECLARATION,
                        "External constructors cannot declare result qualifiers such as 'once'.");
                while (check(IDENTIFIER) && CONSTRUCTOR_QUALIFIERS.contains(peek().lexeme())) advance();
            }
            if (match(CONSTRUCTOR)) {
                if (isMutating)
                    throw error(
                            previous(),
                            DiagnosticCatalog.INVALID_EXTERNAL_FUNCTION_DECLARATION,
                            "External constructors cannot be marked mut.");
                if (isStatic)
                    throw error(
                            previous(),
                            DiagnosticCatalog.INVALID_EXTERNAL_FUNCTION_DECLARATION,
                            "External constructors cannot be marked static.");
                final var constructorName = consume(IDENTIFIER, "Expect constructor name.");
                if (!constructorName.lexeme().equals("new")) {
                    throw error(
                            constructorName,
                            DiagnosticCatalog.INVALID_EXTERNAL_FUNCTION_DECLARATION,
                            "External classes support only the canonical 'new' constructor.");
                }
                consume(LEFT_PAREN, "Expect '(' after constructor name.");
                final var parameters = new ArrayList<Token>();
                final var parameterTypes = new ArrayList<TypeDescriptor>();
                final var parameterAnnotations = new ArrayList<List<Stmt.AnnotationApplication>>();
                if (!check(RIGHT_PAREN)) {
                    do {
                        parameterAnnotations.add(annotationApplications());
                        parameters.add(consume(IDENTIFIER, "Expect constructor parameter name."));
                        consume(COLON, "Expect ':' after constructor parameter name.");
                        parameterTypes.add(collectHostType());
                    } while (match(COMMA));
                }
                consume(RIGHT_PAREN, "Expect ')' after constructor parameters.");
                final var exceptionMappings = parseExternalExceptionMappings();
                consume(SEMICOLON, "Expect ';' after external constructor.");
                final var constructorSignature = TypeDescriptor.functionWithEffectsOf(
                        constructorName.lexeme(),
                        TypeDescriptor.ofName(name.lexeme()),
                        parameterTypes,
                        List.of(),
                        exceptionMappings.stream()
                                .map(Stmt.ExternalExceptionMapping::effectType)
                                .distinct()
                                .toList());
                constructors.add(new Stmt.ExternalConstructor(
                        constructorName, parameters, parameterTypes, isMemberPublic, exceptionMappings));
                recordAnnotationSite(
                        Stmt.AnnotationTarget.CONSTRUCTOR,
                        annotationTargetName(name.lexeme()) + "." + constructorName.lexeme(),
                        constructorSignature.descriptor(),
                        -1,
                        isPublic && isMemberPublic,
                        memberAnnotations);
                for (var index = 0; index < parameterAnnotations.size(); index++) {
                    recordAnnotationSite(
                            Stmt.AnnotationTarget.PARAMETER,
                            annotationTargetName(name.lexeme()) + "." + constructorName.lexeme(),
                            constructorSignature.descriptor(),
                            index,
                            isPublic && isMemberPublic,
                            parameterAnnotations.get(index));
                }
                if (memberDocumentation != null) {
                    documentation.put(constructorName, memberDocumentation);
                }
                continue;
            }
            if (isStatic && check(PROPERTY)) {
                if (isMutating)
                    throw error(
                            previous(),
                            DiagnosticCatalog.INVALID_EXTERNAL_FUNCTION_DECLARATION,
                            "Static external properties cannot be mutating.");
                advance();
                final var propertyName = consume(IDENTIFIER, "Expect property name.");
                consume(COLON, "Expect ':' after property name.");
                final var type = collectHostType();
                consume(SEMICOLON, "Expect ';' after external property.");
                properties.add(new Stmt.ExternalStaticProperty(propertyName, type, isMemberPublic));
                recordAnnotationSite(
                        Stmt.AnnotationTarget.PROPERTY,
                        annotationTargetName(name.lexeme()) + "." + propertyName.lexeme(),
                        type.descriptor(),
                        -1,
                        isPublic && isMemberPublic,
                        memberAnnotations);
                if (memberDocumentation != null) {
                    documentation.put(propertyName, memberDocumentation);
                }
                continue;
            }
            if (isStatic && isMutating) {
                throw error(
                        previous(),
                        DiagnosticCatalog.INVALID_EXTERNAL_FUNCTION_DECLARATION,
                        "Static external methods cannot be marked mut.");
            }
            final var methodName = consumeMemberName("Expect external method name.");
            consume(LEFT_PAREN, "Expect '(' after external method name.");
            final var parameters = new ArrayList<Token>();
            final var parameterTypes = new ArrayList<TypeDescriptor>();
            final var parameterAnnotations = new ArrayList<List<Stmt.AnnotationApplication>>();
            if (!check(RIGHT_PAREN)) {
                do {
                    parameterAnnotations.add(annotationApplications());
                    parameters.add(consume(IDENTIFIER, "Expect parameter name."));
                    consume(COLON, "Expect ':' after parameter name.");
                    parameterTypes.add(collectHostType());
                } while (match(COMMA));
            }
            consume(RIGHT_PAREN, "Expect ')' after parameters.");
            consume(COLON, "External methods require an explicit return type.");
            final var returnType = collectHostType();
            final var exceptionMappings = parseExternalExceptionMappings();
            consume(SEMICOLON, "Expect ';' after external method.");
            final var raisedEffects = exceptionMappings.stream()
                    .map(Stmt.ExternalExceptionMapping::effectType)
                    .distinct()
                    .toList();
            final var methodType = TypeDescriptor.functionWithEffectsOf(
                    methodName.lexeme(), returnType, parameterTypes, List.of(), raisedEffects);
            methods.add(new Stmt.ExternalMethod(
                    methodName,
                    List.copyOf(parameters),
                    methodType,
                    isMemberPublic,
                    isStatic,
                    isMutating,
                    List.of(),
                    exceptionMappings));
            final var targetName = annotationTargetName(name.lexeme()) + "." + methodName.lexeme();
            recordAnnotationSite(
                    Stmt.AnnotationTarget.METHOD,
                    targetName,
                    methodType.descriptor(),
                    -1,
                    isPublic && isMemberPublic,
                    memberAnnotations);
            for (var index = 0; index < parameterAnnotations.size(); index++) {
                recordAnnotationSite(
                        Stmt.AnnotationTarget.PARAMETER,
                        targetName,
                        methodType.descriptor(),
                        index,
                        isPublic && isMemberPublic,
                        parameterAnnotations.get(index));
            }
            if (memberDocumentation != null) {
                documentation.put(methodName, memberDocumentation);
            }
        }
        consume(RIGHT_BRACE, "Expect '}' after external class members.");
        return new Stmt.ExternalClass(name, binaryName, isPublic, constructors, methods, properties);
    }

    private Stmt.Function parseFunctionDeclaration(
            final Token name, final Map<String, TypeParameterDescriptor> typeParameters, final boolean isPublic) {
        return parseFunctionDeclaration(name, typeParameters, isPublic, false);
    }

    private Stmt.Function parseFunctionDeclaration(
            final Token name,
            final Map<String, TypeParameterDescriptor> typeParameters,
            final boolean isPublic,
            final boolean predicate) {
        consume(LEFT_PAREN, "Expect '(' after function name.");
        final var enclosingLevelMarker = levelMarker;
        final var wasParsingInitializer = parsingDataClassInitializer;
        levelMarker = new LevelMarker(levelMarker);
        parsingDataClassInitializer = false;

        try {
            final var parameterNames = new ArrayList<Token>();
            final var parameterTypes = new ArrayList<TypeDescriptor>();
            final var scopedParameters = new ArrayList<Boolean>();
            final var parameterModes = new ArrayList<ParameterMode>();
            final var borrowOnceParameters = new ArrayList<Boolean>();
            final var defaultValues = new ArrayList<Expr>();
            final var parameterRefinements = new ArrayList<Stmt.ParameterRefinement>();
            final var parameterAnnotations = new ArrayList<List<Stmt.AnnotationApplication>>();
            final var anonymousTypeParameters = new ArrayList<TypeParameterDescriptor>();
            final var previousAnonymousSink = pendingAnonymousTypeParameters;
            var hasDefault = false;
            var variadic = false;
            pendingAnonymousTypeParameters = anonymousTypeParameters;
            try {
                if (!check(RIGHT_PAREN)) {
                    do {
                        if (variadic) {
                            throw error(
                                    peek(),
                                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                    "A variadic parameter must be last.");
                        }
                        if (parameterNames.size() >= 254) {
                            error(
                                    peek(),
                                    DiagnosticCatalog.TOO_MANY_PARAMETERS_OR_ARGUMENTS,
                                    "Can't have more than 254 parameters.");
                        }
                        parameterAnnotations.add(annotationApplications());
                        parameterNames.add(consume(IDENTIFIER, "Expect parameter name."));
                        consume(COLON, "Expect ':' after parameter name.");
                        final var markers = matchBindingMarkers();
                        final var scoped = markers.scoped();
                        final var once = markers.once();
                        final var parameterType = collectType();
                        variadic = match(ELLIPSIS);
                        if (variadic && scoped) {
                            error(
                                    parameterNames.getLast(),
                                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                    "A variadic parameter cannot be scoped.");
                        }
                        if (variadic && markers.borrow()) {
                            error(
                                    parameterNames.getLast(),
                                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                    "A variadic parameter cannot be borrowed.");
                        }
                        if (variadic && once && !markers.borrow()) {
                            error(
                                    parameterNames.getLast(),
                                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                    "A variadic 'once' parameter is only allowed on an admitted-container construction entry point.");
                        }
                        if (scoped) validateScopedType(parameterType, parameterNames.getLast(), false);
                        if (once && !markers.borrow()) validateAffineType(parameterType, parameterNames.getLast());
                        scopedParameters.add(scoped);
                        parameterModes.add(parameterMode(markers));
                        borrowOnceParameters.add(borrowOnce(markers));
                        final var effectiveParameterType =
                                variadic ? TypeDescriptor.arrayOf(parameterType) : parameterType;
                        validateAnonymousParameterType(effectiveParameterType, parameterNames.getLast());
                        parameterTypes.add(effectiveParameterType);
                        Stmt.ParameterRefinement parameterRefinement = null;
                        if (matchSoftKeyword("where")) {
                            final var whereToken = previous();
                            if (variadic) {
                                error(
                                        whereToken,
                                        DiagnosticCatalog.INVALID_PARAMETER_REFINEMENT,
                                        "A variadic parameter cannot have a refinement in version 1.");
                            }
                            parameterRefinement = new Stmt.ParameterRefinement(whereToken, expression(), null);
                        }
                        parameterRefinements.add(parameterRefinement);
                        if (variadic && check(EQUAL)) {
                            throw error(
                                    peek(),
                                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                    "A variadic parameter cannot have a default.");
                        }
                        if (match(EQUAL)) {
                            if (parameterRefinement != null) {
                                error(
                                        previous(),
                                        DiagnosticCatalog.INVALID_PARAMETER_REFINEMENT,
                                        "A refined parameter cannot have a default value in version 1.");
                            }
                            hasDefault = true;
                            final var sink = pendingAnonymousTypeParameters;
                            pendingAnonymousTypeParameters = null;
                            try {
                                defaultValues.add(expression());
                            } finally {
                                pendingAnonymousTypeParameters = sink;
                            }
                        } else if (hasDefault && !variadic) {
                            error(
                                    peek(),
                                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                    "Parameters with defaults must form a trailing suffix.");
                        }
                    } while (match(COMMA));
                }
            } finally {
                pendingAnonymousTypeParameters = previousAnonymousSink;
            }
            consume(RIGHT_PAREN, "Expect ')' after parameters.");

            TypeDescriptor returnType = predicate ? TypeDescriptor.ofBoolean() : TypeDescriptor.ofUnit();
            final var hasExplicitReturnType = match(COLON);
            final var onceResult = hasExplicitReturnType && matchSoftKeyword("once");
            if (hasExplicitReturnType) {
                returnType = collectType();
                if (onceResult) validateAffineType(returnType, name);
                if (predicate && !(returnType instanceof com.maruseron.zeron.domain.BooleanDescriptor)) {
                    throw error(
                            name,
                            DiagnosticCatalog.INVALID_PREDICATE_DECLARATION,
                            "A predicate function must return Boolean.");
                }
                if (predicate && onceResult) {
                    throw error(
                            name,
                            DiagnosticCatalog.INVALID_PREDICATE_DECLARATION,
                            "A predicate function cannot use an affinity result marker.");
                }
            }
            if ((!typeParameters.isEmpty() || !anonymousTypeParameters.isEmpty()) && !hasExplicitReturnType) {
                error(
                        name,
                        DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                        "Generic functions require an explicit return type.");
            }
            Stmt.ReturnRefinement returnRefinement = null;
            if (matchSoftKeyword("where")) {
                final var whereToken = previous();
                if (!hasExplicitReturnType) {
                    error(
                            whereToken,
                            DiagnosticCatalog.UNSUPPORTED_RETURN_REFINEMENT_TARGET,
                            "A return refinement requires an explicit return type on an eligible declaration.");
                }
                if (predicate) {
                    error(
                            whereToken,
                            DiagnosticCatalog.UNSUPPORTED_RETURN_REFINEMENT_TARGET,
                            "Predicate functions do not support return refinements in version 1.");
                }
                final var previousTrailingLambda = suppressTrailingLambda;
                suppressTrailingLambda = true;
                try {
                    returnRefinement = new Stmt.ReturnRefinement(whereToken, or(), null);
                } finally {
                    suppressTrailingLambda = previousTrailingLambda;
                }
            }
            final var raisedEffects = parseRaisedEffects();
            if (predicate && !raisedEffects.isEmpty()) {
                throw error(
                        name,
                        DiagnosticCatalog.INVALID_PREDICATE_DECLARATION,
                        "A predicate function cannot declare raised effects; use an ordinary Boolean function.");
            }

            final List<Stmt> body;
            if (match(EQUAL)) {
                if (!hasExplicitReturnType && !predicate) returnType = TypeDescriptor.ofInfer();
                body = List.of(expressionReturn());
                consume(SEMICOLON, "Expect ';' after expression.");
            } else {
                final var bodyStart = peek();
                consume(LEFT_BRACE, "Expect '{' before function body.");
                body = block();
                if (predicate) {
                    throw error(
                            bodyStart,
                            DiagnosticCatalog.INVALID_PREDICATE_BODY,
                            "A predicate function requires an expression body; use an ordinary Boolean function.");
                }
            }

            final var allTypeParameters = new ArrayList<TypeParameterDescriptor>(typeParameters.values());
            allTypeParameters.addAll(anonymousTypeParameters);
            final var descriptor = TypeDescriptor.functionWithEffectsOf(
                            name.lexeme(), returnType, parameterTypes, allTypeParameters, raisedEffects)
                    .withScopedSignature(scopedParameters, false, false)
                    .withAffinitySignature(
                            parameterModes.stream()
                                    .map(mode -> mode == ParameterMode.ONCE)
                                    .toList(),
                            false,
                            onceResult,
                            false)
                    .withParameterModes(parameterModes, borrowOnceParameters);
            final var targetName = annotationTargetName(name.lexeme());
            for (var index = 0; index < parameterAnnotations.size(); index++) {
                recordAnnotationSite(
                        Stmt.AnnotationTarget.PARAMETER,
                        targetName,
                        descriptor.descriptor(),
                        index,
                        isPublic,
                        parameterAnnotations.get(index));
            }
            final var function = new Stmt.Function(
                    name,
                    parameterNames,
                    descriptor,
                    body,
                    isPublic,
                    List.copyOf(defaultValues),
                    parameterNames.size() - (variadic ? 1 : 0) - defaultValues.size(),
                    variadic,
                    predicate,
                    null,
                    Stmt.alignedList(parameterRefinements),
                    returnRefinement);
            function.typeDescriptor().withScopedSignature(scopedParameters, false, false);
            return function;
        } finally {
            levelMarker = enclosingLevelMarker;
            parsingDataClassInitializer = wasParsingInitializer;
        }
    }

    /// Parses a type-parameter list. {@code allowBounds} controls whether contract bounds after
    /// {@code :} are admitted; marker constraints remain available when it is false. Callers also
    /// choose shadowing and covariance policy, so case-local and newtype parameters can reject the
    /// forms their declaration does not support.
    private Map<String, TypeParameterDescriptor> typeParameterDeclaration(
            final Token declarationName, final boolean allowBounds) {
        return typeParameterDeclaration(declarationName, allowBounds, false, false);
    }

    private Map<String, TypeParameterDescriptor> typeParameterDeclaration(
            final Token declarationName, final boolean allowBounds, final boolean rejectShadowing) {
        return typeParameterDeclaration(declarationName, allowBounds, rejectShadowing, false);
    }

    private Map<String, TypeParameterDescriptor> typeParameterDeclaration(
            final Token declarationName,
            final boolean allowBounds,
            final boolean rejectShadowing,
            final boolean allowCovariance) {
        return typeParameterDeclaration(
                declarationName,
                allowBounds,
                rejectShadowing,
                allowCovariance,
                false,
                "Covariance is supported only on generic classes, contracts, sums, and products.");
    }

    private Map<String, TypeParameterDescriptor> typeParameterDeclaration(
            final Token declarationName,
            final boolean allowBounds,
            final boolean rejectShadowing,
            final boolean allowCovariance,
            final boolean allowWitnessBinders) {
        return typeParameterDeclaration(
                declarationName,
                allowBounds,
                rejectShadowing,
                allowCovariance,
                allowWitnessBinders,
                "Covariance is supported only on generic classes, contracts, sums, and products.");
    }

    private Map<String, TypeParameterDescriptor> typeParameterDeclaration(
            final Token declarationName,
            final boolean allowBounds,
            final boolean rejectShadowing,
            final boolean allowCovariance,
            final String covarianceError) {
        return typeParameterDeclaration(
                declarationName, allowBounds, rejectShadowing, allowCovariance, false, covarianceError);
    }

    private Map<String, TypeParameterDescriptor> typeParameterDeclaration(
            final Token declarationName,
            final boolean allowBounds,
            final boolean rejectShadowing,
            final boolean allowCovariance,
            final boolean allowWitnessBinders,
            final String covarianceError) {
        if (!match(LESS)) return Map.of();
        final var declaredWitnessNames = new java.util.HashSet<String>();
        final var scopeId = scopeIds.nextTypeParameterScopeId();
        final var parameters = new LinkedHashMap<String, TypeParameterDescriptor>();
        do {
            var variance = TypeParameterDescriptor.Variance.INVARIANT;
            if (check(IDENTIFIER) && peek().lexeme().equals("out")) {
                final var varianceToken = advance();
                if (!allowCovariance) {
                    error(varianceToken, DiagnosticCatalog.INVALID_GENERIC_DECLARATION, covarianceError);
                }
                variance = TypeParameterDescriptor.Variance.COVARIANT;
            }
            var reified = false;
            if (check(IDENTIFIER)
                    && peek().lexeme().equals("reified")
                    && current + 1 < tokens.size()
                    && tokens.get(current + 1).type() == IDENTIFIER) {
                final var capability = advance();
                reified = true;
                if (variance != TypeParameterDescriptor.Variance.INVARIANT) {
                    error(
                            capability,
                            DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                            "A covariant type parameter cannot be reified.");
                }
            }
            final var parameter = consume(IDENTIFIER, "Expect type parameter name.");
            if (parameter.lexeme().equals("Self")) {
                error(
                        parameter,
                        DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                        "'Self' is a contextual type name and cannot be declared as a type parameter.");
            }
            if (parameters.containsKey(parameter.lexeme())) {
                error(parameter, DiagnosticCatalog.DUPLICATE_DECLARATION_COMPONENT, "Duplicate type parameter.");
            }
            if (rejectShadowing && activeTypeParameters.containsKey(parameter.lexeme())) {
                error(
                        parameter,
                        DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                        "Method type parameters cannot shadow enclosing type parameters.");
            }
            var higherKinded = false;
            if (match(LESS)) {
                final var kindSlot = consume(IDENTIFIER, "Expect '_' in a higher-kinded type parameter.");
                if (!kindSlot.lexeme().equals("_")) {
                    error(
                            kindSlot,
                            DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                            "The only supported higher-kinded parameter syntax is F<_>.");
                }
                consume(GREATER, "Expect '>' after the higher-kinded type parameter.");
                higherKinded = true;
            }
            if (higherKinded && variance != TypeParameterDescriptor.Variance.INVARIANT) {
                error(
                        parameter,
                        DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                        "Higher-kinded type parameters cannot be covariant.");
            }
            var descriptor =
                    new TypeParameterDescriptor(scopeId, parameter.lexeme(), List.of(), higherKinded, variance);
            parameters.put(parameter.lexeme(), descriptor);
            final var markers = new AdmissibilityMarkers();
            markers.reified = reified;
            final var parsedBounds = new ArrayList<TypeDescriptor>();
            final var parsedCanonical = new ArrayList<Boolean>();
            final var parsedBinders = new ArrayList<WitnessBinder>();
            final var enclosingTypeParameters = activeTypeParameters;
            activeTypeParameters = new LinkedHashMap<>(parameters);
            try {
                if (match(COLON)) {
                    if (!isAdmitsClause()) {
                        do {
                            final var canonicalToken = canonicalBoundQualifier();
                            final var legacyError = parseLegacyMarker(markers, parameter.lexeme(), false);
                            if (legacyError != null) break;
                            if (!allowBounds) {
                                throw error(
                                        parameter,
                                        DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                                        "Type-parameter bounds are supported only on generic classes, contracts, "
                                                + "sum types, functions, methods, and witnesses.");
                            }
                            if (canonicalToken != null && isBoundListEnd()) {
                                error(
                                        canonicalToken,
                                        DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                                        "Expected a contract bound after 'canonical'.");
                                break;
                            }
                            final var enclosingBound = parsingTypeParameterBound;
                            parsingTypeParameterBound = true;
                            try {
                                parsedBounds.add(collectType());
                            } finally {
                                parsingTypeParameterBound = enclosingBound;
                            }
                            parsedCanonical.add(canonicalToken != null);
                        } while (match(PLUS) && !isAdmitsClause());
                    }
                }
                while (matchSoftKeyword("with")) {
                    final var withToken = previous();
                    if (!allowWitnessBinders) {
                        error(
                                withToken,
                                DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                                "Witness binders are supported only on class and function type parameters.");
                    }
                    final var binderName = consume(IDENTIFIER, "Expect a witness binder name after 'with'.");
                    if (!declaredWitnessNames.add(binderName.lexeme())) {
                        error(
                                binderName,
                                DiagnosticCatalog.DUPLICATE_DECLARATION_COMPONENT,
                                "Duplicate witness binder '" + binderName.lexeme() + "' in the type parameter list.");
                    }
                    consume(COLON, "Expect ':' after a witness binder name.");
                    final var canonicalToken = canonicalBoundQualifier();
                    final var enclosingBound = parsingTypeParameterBound;
                    parsingTypeParameterBound = true;
                    final TypeDescriptor binderContract;
                    try {
                        binderContract = collectType();
                    } finally {
                        parsingTypeParameterBound = enclosingBound;
                    }
                    final var boundIndex = parsedBounds.size();
                    parsedBounds.add(binderContract);
                    parsedCanonical.add(canonicalToken != null);
                    parsedBinders.add(
                            new WitnessBinder(binderName.lexeme(), binderContract, canonicalToken != null, boundIndex));
                }
            } finally {
                activeTypeParameters = enclosingTypeParameters;
            }
            final var bounds = List.copyOf(parsedBounds);
            final var canonicalFlags = List.copyOf(parsedCanonical);
            if (!parsedBinders.isEmpty() && variance == TypeParameterDescriptor.Variance.COVARIANT) {
                error(
                        parameter,
                        DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                        "A covariant type parameter cannot carry a witness binder; indexed parameters are invariant.");
            }
            if (!parsedBinders.isEmpty() && higherKinded) {
                error(
                        parameter,
                        DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                        "A higher-kinded type parameter cannot carry a witness binder.");
            }
            if (!parsedBinders.isEmpty()) {
                for (final var binder : parsedBinders) {
                    var duplicate = false;
                    for (int boundIndex = 0; boundIndex < parsedBounds.size(); boundIndex++) {
                        var binderBound = false;
                        for (final var candidate : parsedBinders) {
                            if (candidate.boundIndex() == boundIndex) {
                                binderBound = true;
                                break;
                            }
                        }
                        if (binderBound) continue;
                        if (parsedBounds.get(boundIndex).equals(binder.contract())) {
                            duplicate = true;
                            break;
                        }
                    }
                    if (duplicate) {
                        error(
                                parameter,
                                DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                                "The contract of witness binder '" + binder.name()
                                        + "' is already repeated as an ordinary bound.");
                    }
                }
            }
            parseAdmitsClause(markers, parameter.lexeme(), true, DiagnosticCatalog.INVALID_GENERIC_DECLARATION);
            if (higherKinded
                    && (markers.nullable
                            || markers.effectKind
                            || markers.effectRowKind
                            || markers.mutable
                            || markers.immutable
                            || markers.scoped
                            || markers.once)) {
                error(
                        parameter,
                        DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                        "Admissibility markers cannot be applied to higher-kinded type parameters.");
                markers.nullable = false;
                markers.effectKind = false;
                markers.effectRowKind = false;
                markers.mutable = false;
                markers.immutable = false;
                markers.scoped = false;
                markers.once = false;
            }
            if (markers.immutable
                    && (markers.mutable
                            || markers.effectKind
                            || markers.effectRowKind
                            || markers.scoped
                            || markers.once)) {
                error(
                        parameter,
                        DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                        "'admits immutable' cannot be combined with another admissibility marker; "
                                + "a qualified container is a flow promise, not a deep-immutability fact.");
                markers.immutable = false;
            }
            if ((markers.effectKind || markers.effectRowKind)
                    && (markers.nullable || markers.mutable || markers.scoped || markers.once)) {
                error(
                        parameter,
                        DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                        "The 'effect' marker cannot be combined with 'nullable', 'mutable', " + "'scoped', or 'once'.");
                markers.nullable = false;
                markers.effectKind = false;
                markers.effectRowKind = false;
                markers.mutable = false;
                markers.scoped = false;
                markers.once = false;
            }
            if (markers.reified && higherKinded) {
                error(
                        parameter,
                        DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                        "A higher-kinded type parameter cannot be reified.");
                markers.reified = false;
            }
            if (markers.reified && markers.effectRowKind) {
                error(
                        parameter,
                        DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                        "An effect-row type parameter cannot be reified.");
                markers.reified = false;
            }
            if (higherKinded) {
                // Bounds are parsed while this parameter is the one in scope, so a higher-kinded
                // bound such as `S<_>: Monad<S>` must keep referring to this same descriptor.
                // Markers are rejected for higher-kinded parameters, so only the bounds change.
                descriptor.initializeBounds(bounds);
                descriptor.initializeCanonicalBounds(canonicalFlags);
            } else {
                descriptor = new TypeParameterDescriptor(
                        scopeId,
                        parameter.lexeme(),
                        bounds,
                        higherKinded,
                        variance,
                        markers.nullable,
                        markers.effectKind,
                        markers.effectRowKind,
                        markers.mutable,
                        markers.reified);
                descriptor.initializeCanonicalBounds(canonicalFlags);
                if (markers.immutable) descriptor.markImmutableArguments();
                if (markers.scoped) descriptor.markScopedArguments();
                if (markers.once) descriptor.markOnceArguments();
                parameters.put(parameter.lexeme(), descriptor);
            }
            if (!parsedBinders.isEmpty()) {
                descriptor.initializeWitnessBinders(List.copyOf(parsedBinders));
            }
        } while (match(COMMA));
        consume(GREATER, "Expect '>' after type parameters.");
        if (parameters.isEmpty())
            error(
                    declarationName,
                    DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                    "A generic declaration must declare a type parameter.");
        return parameters;
    }

    /// A qualified type argument is only meaningful on a generic container. Higher-kinded
    /// applications, holes, and the intrinsic array don't preserve the qualifier, so the marker is
    /// rejected with the general container message.
    private void rejectQualifiedArgumentsNoContainer(final Token where, final List<TypeArgumentQualifiers> qualifiers) {
        for (final var qualifier : qualifiers) {
            if (!qualifier.scoped() && !qualifier.once()) continue;
            error(
                    where,
                    DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    qualifier.scoped()
                            ? "A scoped type argument requires a generic container type."
                            : "A 'once' type argument requires a generic container type.");
        }
    }

    private boolean isAdmitsClause() {
        return check(IDENTIFIER) && peek().lexeme().equals("admits");
    }

    /// ZEP-0231: `canonical` is a soft keyword that qualifies one contract bound. It is not an
    /// admissibility marker and is never part of a type name.
    private Token canonicalBoundQualifier() {
        if (!check(IDENTIFIER) || !peek().lexeme().equals("canonical")) return null;
        return advance();
    }

    private boolean isBoundListEnd() {
        return isAdmitsClause()
                || check(GREATER)
                || check(COMMA)
                || check(PLUS)
                || check(SEMICOLON)
                || check(LEFT_BRACE)
                || check(RIGHT_BRACE)
                || check(LEFT_PAREN)
                || check(RIGHT_PAREN)
                || isAtEnd();
    }

    private ParseError parseLegacyMarker(
            final AdmissibilityMarkers markers, final String label, final boolean anonymous) {
        final Token marker;
        final String replacement;
        if (check(IDENTIFIER) && peek().lexeme().equals("nullable")) {
            marker = advance();
            replacement = "'" + label + " admits nullable'";
            markers.nullable = true;
        } else if (match(MUT)) {
            marker = previous();
            replacement = "'" + label + " admits mutable'";
            markers.mutable = true;
        } else if (check(EFFECT)) {
            marker = advance();
            markers.effectRowKind = match(ELLIPSIS);
            markers.effectKind = !markers.effectRowKind;
            replacement = "'" + label + " admits effect" + (markers.effectRowKind ? "..." : "") + "'";
        } else if (check(IDENTIFIER) && peek().lexeme().equals("reified")) {
            marker = advance();
            markers.reified = true;
            return error(
                    marker,
                    anonymous
                            ? DiagnosticCatalog.INVALID_REIFIED_TYPE_USE
                            : DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                    "'reified' is a leading capability; write 'reified " + label + "'.");
        } else {
            return null;
        }
        return error(
                marker,
                anonymous ? DiagnosticCatalog.INVALID_REIFIED_TYPE_USE : DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                "'" + marker.lexeme() + "' was replaced; write " + replacement + ".");
    }

    private void parseAdmitsClause(
            final AdmissibilityMarkers markers,
            final String label,
            final boolean recover,
            final DiagnosticCatalog.Entry entry) {
        if (!isAdmitsClause()) return;
        final var admits = advance();
        var found = false;
        do {
            if (check(IDENTIFIER) && peek().lexeme().equals("nullable")) {
                final var marker = advance();
                if (markers.nullable) {
                    markerError(marker, "Duplicate 'nullable' admissibility marker.", recover, entry);
                }
                markers.nullable = true;
                found = true;
            } else if (check(IDENTIFIER) && peek().lexeme().equals("mutable")) {
                final var marker = advance();
                if (markers.mutable) {
                    markerError(marker, "Duplicate 'mutable' admissibility marker.", recover, entry);
                }
                markers.mutable = true;
                found = true;
            } else if (check(IDENTIFIER) && peek().lexeme().equals("immutable")) {
                final var marker = advance();
                if (markers.immutable) {
                    markerError(marker, "Duplicate 'immutable' admissibility marker.", recover, entry);
                }
                markers.immutable = true;
                found = true;
            } else if (check(IDENTIFIER) && peek().lexeme().equals("scoped")) {
                final var marker = advance();
                if (markers.scoped) {
                    markerError(marker, "Duplicate 'scoped' admissibility marker.", recover, entry);
                }
                markers.scoped = true;
                found = true;
            } else if (check(IDENTIFIER) && peek().lexeme().equals("once")) {
                final var marker = advance();
                if (markers.once) {
                    markerError(marker, "Duplicate 'once' admissibility marker.", recover, entry);
                }
                markers.once = true;
                found = true;
            } else if (match(MUT)) {
                markerError(
                        previous(),
                        "'mut' was replaced by 'mutable'; write '" + label + " admits mutable'.",
                        recover,
                        entry);
                markers.mutable = true;
                found = true;
            } else if (check(EFFECT)) {
                final var marker = advance();
                if (match(LESS)) {
                    markerError(
                            marker,
                            "An effect marker does not take a response type; " + "use 'Responds<R>' in the bound list.",
                            recover,
                            entry);
                    skipTypeArgumentList();
                    found = true;
                } else {
                    if (markers.effectKind || markers.effectRowKind) {
                        markerError(marker, "Duplicate 'effect' admissibility marker.", recover, entry);
                    }
                    markers.effectRowKind = match(ELLIPSIS);
                    markers.effectKind = !markers.effectRowKind;
                    found = true;
                }
            } else if (check(IDENTIFIER) && peek().lexeme().equals("reified")) {
                final var marker = advance();
                markerError(
                        marker, "'reified' is a leading capability; write 'reified " + label + "'.", recover, entry);
                markers.reified = true;
                found = true;
            } else if (check(IDENTIFIER) && peek().lexeme().equals("canonical")) {
                final var marker = advance();
                markerError(
                        marker,
                        "'canonical' is a bound qualifier, not an admissibility marker; "
                                + "write 'canonical Contract' before the bound.",
                        recover,
                        entry);
                found = true;
            } else {
                final var err = error(peek(), entry, "Expected an admissibility marker after 'admits'.");
                if (!recover) throw err;
                if (!check(GREATER) && !check(COMMA) && !isAtEnd()) advance();
                break;
            }
        } while (match(PLUS));
        if (!found) {
            final var err = error(admits, entry, "An 'admits' clause requires at least one marker.");
            if (!recover) throw err;
        }
    }

    private void markerError(
            final Token token, final String message, final boolean recover, final DiagnosticCatalog.Entry entry) {
        final var err = error(token, entry, message);
        if (!recover) throw err;
    }

    private void skipTypeArgumentList() {
        var depth = 1;
        while (depth > 0 && !isAtEnd()) {
            if (match(LESS)) {
                depth++;
            } else if (match(GREATER)) {
                depth--;
            } else {
                advance();
            }
        }
    }

    private static final class AdmissibilityMarkers {
        private boolean nullable;
        private boolean mutable;
        private boolean immutable;
        private boolean effectKind;
        private boolean effectRowKind;
        private boolean scoped;
        private boolean once;
        private boolean reified;
    }

    private static final java.util.Set<String> CLASS_CONSTRUCTOR_MODES = java.util.Set.of("once", "scoped");

    private record ClassConstructorModes(boolean scoped, boolean once, Token first) {}

    /// ZEP-0259: whether leading soft `scoped`/`once` modifiers introduce a class declaration
    /// (including unsupported targets such as `data class`, `effect`, or `external class`, so they
    /// receive targeted diagnostics instead of falling through).
    private boolean isClassConstructorModeStart() {
        var index = current;
        var seen = false;
        while (index < tokens.size()
                && tokens.get(index).type() == IDENTIFIER
                && CLASS_CONSTRUCTOR_MODES.contains(tokens.get(index).lexeme())) {
            seen = true;
            index++;
        }
        if (!seen || index >= tokens.size()) return false;
        final var next = tokens.get(index);
        if (next.type() == CLASS || next.type() == EFFECT) return true;
        if (next.type() == EXTERNAL) {
            return index + 1 < tokens.size() && tokens.get(index + 1).type() == CLASS;
        }
        if (next.type() == IDENTIFIER && next.lexeme().equals("immutable")) return true;
        return next.type() == IDENTIFIER
                && next.lexeme().equals("data")
                && index + 1 < tokens.size()
                && tokens.get(index + 1).type() == CLASS;
    }

    /// ZEP-0260: whether a leading contextual `immutable` token introduces a declaration
    /// modifier. `immutable` remains an ordinary identifier outside this position.
    private boolean isImmutableClassModifierStart() {
        if (!(check(IDENTIFIER) && peek().lexeme().equals("immutable"))) return false;
        if (current + 1 >= tokens.size()) return false;
        final var next = tokens.get(current + 1);
        if (next.type() == CLASS
                || next.type() == EFFECT
                || next.type() == EXTERNAL
                || next.type() == CONTRACT
                || next.type() == TYPE
                || next.type() == SEALED
                || next.type() == LET
                || next.type() == FN
                || next.type() == WITNESS
                || next.type() == NAMESPACE
                || next.type() == EXTENSION) return true;
        return next.type() == IDENTIFIER
                && switch (next.lexeme()) {
                    case "data", "once", "scoped", "newtype", "model", "handler", "alias", "delegating" -> true;
                    default -> false;
                };
    }

    private Stmt immutableClassDeclaration(final Token modifier, final boolean isTopLevelPublic) {
        while (check(IDENTIFIER) && peek().lexeme().equals("immutable")) {
            final var duplicate = advance();
            error(duplicate, DiagnosticCatalog.INVALID_IMMUTABLE_DECLARATION, "Duplicate 'immutable' class modifier.");
        }
        final var modes = parseClassConstructorModes();
        while (check(IDENTIFIER) && peek().lexeme().equals("immutable")) {
            final var misplaced = advance();
            error(
                    misplaced,
                    DiagnosticCatalog.INVALID_IMMUTABLE_DECLARATION,
                    "'immutable' must precede 'once' and 'scoped' class constructor guarantees.");
        }
        final var label = modes.scoped() && modes.once() ? "scoped once" : modes.scoped() ? "scoped" : "once";
        if (matchSoftKeyword("data")) {
            if (modes.first() != null) {
                error(
                        modes.first(),
                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                        "Data classes cannot declare class-level '" + label + "' constructor guarantees.");
            }
            consume(CLASS, "Expect 'class' after 'data'.");
            return classDeclaration(isTopLevelPublic, false, true, false, false, modifier);
        }
        if (match(EFFECT)) {
            error(
                    modifier,
                    DiagnosticCatalog.INVALID_IMMUTABLE_DECLARATION,
                    "Effect classes cannot be marked 'immutable'; immutability remains componentwise derivation.");
            return effectDeclarationOrAlias(isTopLevelPublic);
        }
        if (match(EXTERNAL)) {
            error(
                    modifier,
                    DiagnosticCatalog.INVALID_IMMUTABLE_DECLARATION,
                    "External classes cannot be marked 'immutable'.");
            consume(CLASS, "Expect 'class' after 'external'.");
            return externalClassDeclaration(isTopLevelPublic);
        }
        if (match(CONTRACT)) {
            error(modifier, DiagnosticCatalog.INVALID_IMMUTABLE_DECLARATION, "Contracts cannot be marked 'immutable'.");
            return contractDeclaration(isTopLevelPublic);
        }
        if (match(TYPE)) {
            error(
                    modifier,
                    DiagnosticCatalog.INVALID_IMMUTABLE_DECLARATION,
                    "Products and sums cannot be marked 'immutable'.");
            return typeDeclaration(isTopLevelPublic);
        }
        if (matchSoftKeyword("newtype")) {
            error(modifier, DiagnosticCatalog.INVALID_IMMUTABLE_DECLARATION, "Newtypes cannot be marked 'immutable'.");
            return newtypeDeclaration(isTopLevelPublic);
        }
        if (match(SEALED)) {
            error(modifier, DiagnosticCatalog.INVALID_IMMUTABLE_DECLARATION, "Contracts cannot be marked 'immutable'.");
            consume(CONTRACT, DiagnosticCatalog.INVALID_SEALED_CONTRACT_DECLARATION, "Only contracts can be sealed.");
            return contractDeclaration(isTopLevelPublic, true);
        }
        if (matchSoftKeyword("model")) {
            error(
                    modifier,
                    DiagnosticCatalog.INVALID_IMMUTABLE_DECLARATION,
                    "Only ordinary and data class declarations may be marked 'immutable'.");
            return modelDeclaration(isTopLevelPublic);
        }
        if (matchSoftKeyword("handler")) {
            error(
                    modifier,
                    DiagnosticCatalog.INVALID_IMMUTABLE_DECLARATION,
                    "Only ordinary and data class declarations may be marked 'immutable'.");
            return namedHandlerDeclaration(isTopLevelPublic);
        }
        consume(CLASS, "Expect 'class' after 'immutable' class modifier.");
        return classDeclaration(isTopLevelPublic, false, false, modes.once(), modes.scoped(), modifier);
    }

    private ClassConstructorModes parseClassConstructorModes() {
        var scoped = false;
        var once = false;
        Token first = null;
        while (check(IDENTIFIER) && CLASS_CONSTRUCTOR_MODES.contains(peek().lexeme())) {
            final var mode = advance();
            if (first == null) first = mode;
            if (mode.lexeme().equals("scoped")) {
                if (scoped) {
                    error(
                            mode,
                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                            "Duplicate 'scoped' class constructor guarantee.");
                } else if (once) {
                    error(
                            mode,
                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                            "The canonical order is 'scoped once'.");
                }
                scoped = true;
            } else {
                if (once) {
                    error(
                            mode,
                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                            "Duplicate 'once' class constructor guarantee.");
                }
                once = true;
            }
        }
        return new ClassConstructorModes(scoped, once, first);
    }

    private Stmt qualifiedClassDeclaration(final boolean isTopLevelPublic) {
        final var modes = parseClassConstructorModes();
        Token immutableModifier = null;
        if (check(IDENTIFIER) && peek().lexeme().equals("immutable")) {
            immutableModifier = advance();
            error(
                    immutableModifier,
                    DiagnosticCatalog.INVALID_IMMUTABLE_DECLARATION,
                    "'immutable' must precede 'once' and 'scoped' class constructor guarantees.");
        }
        final var label = modes.scoped() && modes.once() ? "scoped once" : modes.scoped() ? "scoped" : "once";
        if (matchSoftKeyword("data")) {
            error(
                    modes.first(),
                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                    "Data classes cannot declare class-level '" + label + "' constructor guarantees.");
            consume(CLASS, "Expect 'class' after 'data'.");
            return classDeclaration(isTopLevelPublic, false, true, false, false, immutableModifier);
        }
        if (match(EFFECT)) {
            error(
                    modes.first(),
                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                    "Effect classes cannot declare class-level '" + label + "' constructor guarantees.");
            return effectDeclarationOrAlias(isTopLevelPublic);
        }
        if (match(EXTERNAL)) {
            error(
                    modes.first(),
                    DiagnosticCatalog.INVALID_EXTERNAL_FUNCTION_DECLARATION,
                    "External classes cannot declare class-level '" + label + "' constructor guarantees.");
            consume(CLASS, "Expect 'class' after 'external'.");
            return externalClassDeclaration(isTopLevelPublic);
        }
        consume(CLASS, "Expect 'class' after class-level constructor guarantee.");
        return classDeclaration(isTopLevelPublic, false, false, modes.once(), modes.scoped(), immutableModifier);
    }

    private Stmt.ClassDecl classDeclaration(final boolean isTopLevelPublic) {
        return classDeclaration(isTopLevelPublic, false, false, false, false);
    }

    private Stmt effectDeclarationOrAlias(final boolean isPublic) {
        if (matchSoftKeyword("alias")) return effectAliasDeclaration(isPublic);
        return classDeclaration(isPublic, true, false, false, false);
    }

    /// A named, closed effect row: `effect alias Name = { First, Second };`. `alias` is a soft
    /// keyword after `effect`, so no general `alias` token is claimed.
    private Stmt.EffectAliasDecl effectAliasDeclaration(final boolean isPublic) {
        final var name = qualifyDeclaredType(consume(IDENTIFIER, "Expect effect-row alias name."));
        rejectSelfDeclarationName(name, "Effect-row alias");
        consume(EQUAL, "Expect '=' after an effect-row alias name.");
        consume(LEFT_BRACE, "Expect '{' before the aliased effects.");
        final var members = new ArrayList<TypeDescriptor>();
        if (!check(RIGHT_BRACE)) {
            do {
                members.add(collectType());
            } while (match(COMMA));
        }
        consume(RIGHT_BRACE, "Expect '}' after the aliased effects.");
        consume(SEMICOLON, "Expect ';' after an effect-row alias declaration.");
        return new Stmt.EffectAliasDecl(name, List.copyOf(members), isPublic);
    }

    private Stmt.ClassDecl classDeclaration(
            final boolean isTopLevelPublic, final boolean isEffect, final boolean isDataClass) {
        return classDeclaration(isTopLevelPublic, isEffect, isDataClass, false, false);
    }

    private Stmt.ClassDecl classDeclaration(
            final boolean isTopLevelPublic,
            final boolean isEffect,
            final boolean isDataClass,
            final boolean onceConstructors,
            final boolean scopedConstructors) {
        return classDeclaration(isTopLevelPublic, isEffect, isDataClass, onceConstructors, scopedConstructors, null);
    }

    private Stmt.ClassDecl classDeclaration(
            final boolean isTopLevelPublic,
            final boolean isEffect,
            final boolean isDataClass,
            final boolean onceConstructors,
            final boolean scopedConstructors,
            final Token immutableModifier) {
        final var name = qualifyDeclaredType(consume(IDENTIFIER, "Expect class name."));
        rejectSelfDeclarationName(name, "Class");
        final var typeParameters = typeParameterDeclaration(name, true, false, true, true);
        final var enclosingTypeParameters = activeTypeParameters;
        final var enclosingSelfType = activeSelfType;
        activeTypeParameters = typeParameters;
        activeSelfType = classType(name, List.copyOf(typeParameters.values()));
        try {
            final var dataComponents = new ArrayList<Stmt.ProductComponent>();
            if (isDataClass) {
                consume(LEFT_PAREN, "Expect '(' before data-class components.");
                if (!check(RIGHT_PAREN)) {
                    do {
                        final var componentDocumentation = documentationBefore(peek());
                        final var componentAnnotations = annotationApplications();
                        final var componentName = consume(IDENTIFIER, "Expect data-class component name.");
                        consume(COLON, "Expect ':' after data-class component name.");
                        final var componentType = collectType();
                        if (match(EQUAL)) {
                            error(
                                    previous(),
                                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                    "Data-class components cannot have default values.");
                            expression();
                        }
                        dataComponents.add(new Stmt.ProductComponent(componentName, componentType));
                        recordAnnotationSite(
                                Stmt.AnnotationTarget.DATA_COMPONENT,
                                name.lexeme() + "." + componentName.lexeme(),
                                componentType.descriptor(),
                                dataComponents.size() - 1,
                                isTopLevelPublic,
                                componentAnnotations);
                        if (componentDocumentation != null) {
                            documentation.put(componentName, componentDocumentation);
                        }
                    } while (match(COMMA));
                }
                consume(RIGHT_PAREN, "Expect ')' after data-class components.");
            }
            final var contractUses = new ArrayList<Stmt.ContractUse>();
            final var higherKindedContractUses = new ArrayList<Stmt.ContractUse>();
            if (match(IS)) {
                do {
                    final var contractName =
                            unresolvedTypeToken(consume(IDENTIFIER, "Expect contract name after 'is'."));
                    final var hasTypeArguments = match(LESS);
                    final var typeArguments = hasTypeArguments ? collectTypeArguments() : List.<TypeDescriptor>of();
                    if (hasTypeArguments) consume(GREATER, "Expect '>' after contract type arguments.");
                    final var contractUse = new Stmt.ContractUse(contractName, typeArguments);
                    if (typeArguments.stream().anyMatch(TypeConstructorDescriptor.class::isInstance)) {
                        higherKindedContractUses.add(contractUse);
                    } else {
                        contractUses.add(contractUse);
                    }
                } while (match(COMMA));
            }
            if (match(UNDER)) {
                error(
                        previous(),
                        DiagnosticCatalog.INVALID_EFFECT_DECLARATION,
                        "User-declared effect subtyping with 'under' was removed: effects now match"
                                + " by exact identity. Group exact effects with an effect-row alias,"
                                + " name each effect in the handler, or use an explicit"
                                + " 'case Effect' for a catch-all.");
                // Recover the old spelling so later declarations are still parsed.
                do {
                    consume(IDENTIFIER, "Expect effect name after 'under'.");
                    if (check(LESS)) {
                        error(
                                peek(),
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "Effect supertypes cannot have type arguments.");
                    }
                } while (match(COMMA));
            }
            TypeDescriptor responseType = null;
            if (matchSoftKeyword("responds")) {
                if (!isEffect) {
                    error(
                            previous(),
                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                            "Only effect declarations may declare a response type with 'responds'.");
                }
                responseType = collectType();
            }
            final var derivedContracts = parseDerivedContracts();
            consume(LEFT_BRACE, "Expect '{' before class members.");

            final var fields = new ArrayList<Stmt.Field>();
            final var properties = new ArrayList<Stmt.Property>();
            final var namedConstructors = new ArrayList<Stmt.NamedConstructor>();
            final var methods = new ArrayList<Stmt.Method>();
            final var staticFunctions = new ArrayList<Stmt.Function>();
            final var patterns = new ArrayList<Stmt.Pattern>();
            final var higherKindedImplementations = new ArrayList<Stmt.Witness>();
            final var literalSuffixes = new ArrayList<Stmt.LiteralSuffix>();
            final var storedStateOrder = new ArrayList<Token>();
            final var initializerBlocks = new ArrayList<Stmt.InitializerBlock>();
            for (final var component : dataComponents) {
                properties.add(new Stmt.Property(
                        component.name(), component.type(), null, true, false, null, null, null, true));
                storedStateOrder.add(component.name());
            }
            Stmt.Constructor constructor = null;
            while (!check(RIGHT_BRACE) && !isAtEnd()) {
                final var memberDocumentation = documentationBefore(peek());
                final var memberAnnotations = annotationApplications();
                Token documentedMemberName = null;
                var memberTarget = (Stmt.AnnotationTarget) null;
                var memberSignature = (String) null;
                var memberIsPublic = false;
                if (isDataClass && isDataClassInitializerStart(name)) {
                    dataClassInitializerNames.add(advance());
                    final var raisedEffects = parseRaisedEffects();
                    consume(LEFT_BRACE, "Expect '{' before data-class initializer block.");
                    final var enclosingLevelMarker = levelMarker;
                    final var wasParsingInitializer = parsingDataClassInitializer;
                    levelMarker = new LevelMarker(levelMarker);
                    parsingDataClassInitializer = true;
                    try {
                        initializerBlocks.add(new Stmt.InitializerBlock(raisedEffects, block()));
                    } finally {
                        levelMarker = enclosingLevelMarker;
                        parsingDataClassInitializer = wasParsingInitializer;
                    }
                } else if (isSoftKeyword("delegating")
                        && current + 1 < tokens.size()
                        && tokens.get(current + 1).lexeme().equals("implementation")) {
                    advance();
                    consumeSoftKeyword("implementation");
                    higherKindedImplementations.add(
                            higherKindedImplementation(true, name, List.copyOf(typeParameters.values())));
                } else if (matchSoftKeyword("implementation")) {
                    higherKindedImplementations.add(
                            higherKindedImplementation(false, name, List.copyOf(typeParameters.values())));
                } else if (isLiteralSuffixDeclaration()) {
                    literalSuffixes.add(literalSuffix(advance()));
                } else if (match(PUBLIC, PRIVATE)) {
                    final var isPublic = previous().type() == PUBLIC;
                    var constructorOnce = false;
                    if (isConstructorQualifierStart()) {
                        while (check(IDENTIFIER) && CONSTRUCTOR_QUALIFIERS.contains(peek().lexeme())) {
                            final var qualifier = advance();
                            switch (qualifier.lexeme()) {
                                case "once" -> {
                                    if (constructorOnce) {
                                        error(
                                                qualifier,
                                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                                "Duplicate 'once' constructor qualifier.");
                                    }
                                    constructorOnce = true;
                                }
                                case "scoped" ->
                                    error(
                                            qualifier,
                                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                            "Constructors cannot be marked 'scoped'; relative origin follows the constructor signature.");
                                case "borrow" ->
                                    error(
                                            qualifier,
                                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                            "A constructor has no receiver to borrow.");
                                default ->
                                    error(
                                            qualifier,
                                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                            "Only 'once' is accepted as a constructor result qualifier.");
                            }
                        }
                    }
                    if (match(CONSTRUCTOR)) {
                        final var constructorName = consume(IDENTIFIER, "Expect constructor name after 'constructor'.");
                        memberTarget = Stmt.AnnotationTarget.CONSTRUCTOR;
                        memberSignature = constructorName.lexeme();
                        memberIsPublic = isTopLevelPublic && isPublic;
                        if (isDataClass) {
                            error(
                                    constructorName,
                                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                    constructorOnce
                                            ? "Data classes cannot declare a 'once' constructor."
                                            : "Data classes have only their canonical component constructor.");
                        }
                        if (constructorOnce && isEffect) {
                            error(
                                    constructorName,
                                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                    "Effect classes cannot declare a 'once' constructor.");
                        }
                        final var effectiveConstructorOnce = constructorOnce || onceConstructors;
                        if (constructorName.lexeme().equals("new")) {
                            if (constructor != null)
                                error(
                                        constructorName,
                                        DiagnosticCatalog.DUPLICATE_DECLARATION_COMPONENT,
                                        "A class can declare only one canonical constructor.");
                            consume(SEMICOLON, "Expect ';' after canonical constructor declaration.");
                            constructor =
                                    new Stmt.Constructor(constructorName, isPublic, effectiveConstructorOnce, false);
                            documentedMemberName = constructorName;
                        } else {
                            final var named = namedConstructor(
                                    constructorName,
                                    isPublic,
                                    name,
                                    List.copyOf(typeParameters.values()),
                                    isTopLevelPublic,
                                    effectiveConstructorOnce);
                            namedConstructors.add(named);
                            documentedMemberName = named.name();
                        }
                    } else {
                        final var markers = matchMethodMarkers();
                        final var isScoped = markers.scoped();
                        final var isOnce = markers.once();
                        final var isBorrow = markers.borrow();
                        final var isMutating = match(MUT);
                        if (markers.any()) match(FN);
                        if (match(STATIC)) {
                            if (isMutating) {
                                error(
                                        previous(),
                                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                        "Static functions cannot be marked mut.");
                            }
                            if (isScoped) {
                                error(
                                        previous(),
                                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                        "Static functions cannot be scoped.");
                            }
                            if (isOnce || isBorrow) {
                                error(
                                        previous(),
                                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                        "Static functions have no receiver to consume or borrow.");
                            }
                            consume(FN, "Expect 'fn' after 'static'.");
                            if (isEffect || isDataClass) {
                                error(
                                        previous(),
                                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                        "Only ordinary classes may declare static functions.");
                            }
                            final var memberName = consumeMemberName("Expect static function name.");
                            final var function = staticClassFunction(isPublic, memberName, name, isTopLevelPublic);
                            staticFunctions.add(function);
                            memberTarget = Stmt.AnnotationTarget.METHOD;
                            memberSignature = function.typeDescriptor().descriptor();
                            memberIsPublic = isTopLevelPublic && isPublic;
                            documentedMemberName = memberName;
                        } else if (match(PATTERN)) {
                            if (isMutating)
                                error(
                                        previous(),
                                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                        "Patterns cannot be marked mut.");
                            if (isScoped)
                                error(
                                        previous(),
                                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                        "Patterns cannot be scoped.");
                            if (isOnce || isBorrow)
                                error(
                                        previous(),
                                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                        "Patterns cannot consume or borrow a receiver.");
                            final var pattern = classPattern(isPublic);
                            patterns.add(pattern);
                            documentedMemberName = pattern.name();
                        } else if (match(PROPERTY)) {
                            if (isScoped)
                                error(
                                        previous(),
                                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                        "Properties cannot be scoped.");
                            if (isOnce || isBorrow && isMutating)
                                error(
                                        previous(),
                                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                        "Properties cannot consume a receiver or be borrow and mut.");
                            final var propertyName = consume(IDENTIFIER, "Expect property name.");
                            consume(COLON, "Expect ':' after property name.");
                            properties.add(classProperty(propertyName, isPublic, isMutating, isBorrow));
                            memberTarget = Stmt.AnnotationTarget.PROPERTY;
                            memberSignature = propertyName.lexeme();
                            memberIsPublic = isTopLevelPublic && isPublic;
                            storedStateOrder.add(propertyName);
                            documentedMemberName = propertyName;
                        } else {
                            final var memberName = consumeMemberName("Expect method name or 'property'.");
                            if (isScoped && (isEffect || isDataClass)) {
                                error(
                                        memberName,
                                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                        "Scoped methods are not supported on generic, effect, or data classes.");
                            }
                            if ((isOnce || isBorrow) && (isEffect || isDataClass)) {
                                error(
                                        memberName,
                                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                        "Consuming and borrowing methods are not supported on effect or "
                                                + "data classes.");
                            }
                            final var method = classMethod(
                                    isPublic,
                                    isMutating,
                                    isScoped,
                                    isOnce,
                                    isBorrow,
                                    memberName,
                                    name,
                                    isTopLevelPublic);
                            methods.add(method);
                            memberTarget = Stmt.AnnotationTarget.METHOD;
                            memberSignature = method.typeDescriptor().descriptor();
                            memberIsPublic = isTopLevelPublic && isPublic;
                            documentedMemberName = memberName;
                        }
                    }
                } else if (match(CONSTRUCTOR)) {
                    error(
                            previous(),
                            DiagnosticCatalog.INVALID_VISIBILITY,
                            "Constructors must declare 'public' or 'private' visibility.");
                } else {
                    final var markers = matchMethodMarkers();
                    final var isScoped = markers.scoped();
                    final var isOnce = markers.once();
                    final var isBorrow = markers.borrow();
                    final var isMutating = match(MUT);
                    if (markers.any()) match(FN);
                    if (match(STATIC)) {
                        if (isMutating) {
                            error(
                                    previous(),
                                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                    "Static functions cannot be marked mut.");
                        }
                        if (isScoped) {
                            error(
                                    previous(),
                                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                    "Static functions cannot be scoped.");
                        }
                        if (isOnce || isBorrow) {
                            error(
                                    previous(),
                                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                    "Static functions have no receiver to consume or borrow.");
                        }
                        consume(FN, "Expect 'fn' after 'static'.");
                        if (isEffect || isDataClass) {
                            error(
                                    previous(),
                                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                    "Only ordinary classes may declare static functions.");
                        }
                        final var memberName = consumeMemberName("Expect static function name.");
                        final var function = staticClassFunction(false, memberName, name, isTopLevelPublic);
                        staticFunctions.add(function);
                        memberTarget = Stmt.AnnotationTarget.METHOD;
                        memberSignature = function.typeDescriptor().descriptor();
                        documentedMemberName = memberName;
                    } else if (match(PROPERTY)) {
                        if (isScoped)
                            error(
                                    previous(),
                                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                    "Properties cannot be scoped.");
                        if (isOnce || isBorrow && isMutating)
                            error(
                                    previous(),
                                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                    "Properties cannot consume a receiver or be borrow and mut.");
                        final var propertyName = consume(IDENTIFIER, "Expect property name.");
                        consume(COLON, "Expect ':' after property name.");
                        properties.add(classProperty(propertyName, false, isMutating, isBorrow));
                        memberTarget = Stmt.AnnotationTarget.PROPERTY;
                        memberSignature = propertyName.lexeme();
                        storedStateOrder.add(propertyName);
                        documentedMemberName = propertyName;
                    } else if (isClassMethodStart()) {
                        final var memberName = consumeMemberName("Expect method name.");
                        if (isScoped && (isEffect || isDataClass)) {
                            error(
                                    memberName,
                                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                    "Scoped methods are not supported on effect or data classes.");
                        }
                        final var method = classMethod(
                                false, isMutating, isScoped, isOnce, isBorrow, memberName, name, isTopLevelPublic);
                        methods.add(method);
                        memberTarget = Stmt.AnnotationTarget.METHOD;
                        memberSignature = method.typeDescriptor().descriptor();
                        documentedMemberName = memberName;
                    } else if (isMutating) {
                        throw error(
                                previous(),
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "'mut' must precede a method or property.");
                    } else if (isOnce || isBorrow) {
                        throw error(
                                previous(),
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "'once' and 'borrow' must precede a class method.");
                    } else if (isScoped) {
                        throw error(
                                previous(),
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "'scoped' must precede a class method.");
                    } else {
                        final var fieldName = consume(IDENTIFIER, "Expect field name or method name.");
                        consume(COLON, "Expect ':' after field name.");
                        final var fieldType = collectStoredType();
                        final var initializer = match(EQUAL) ? expression() : null;
                        consume(SEMICOLON, "Expect ';' after field declaration.");
                        fields.add(new Stmt.Field(fieldName, fieldType, initializer));
                        memberTarget = Stmt.AnnotationTarget.FIELD;
                        memberSignature = fieldType.descriptor();
                        storedStateOrder.add(fieldName);
                        documentedMemberName = fieldName;
                    }
                }
                recordAnnotationSite(
                        memberTarget,
                        name.lexeme() + "."
                                + (documentedMemberName == null
                                        ? memberSignature == null ? "" : memberSignature
                                        : documentedMemberName.lexeme()),
                        memberSignature,
                        -1,
                        memberIsPublic,
                        memberAnnotations);
                if (memberDocumentation != null && documentedMemberName != null) {
                    documentation.put(documentedMemberName, memberDocumentation);
                }
            }
            final var closingBrace = consume(RIGHT_BRACE, "Expect '}' after class members.");
            if (isDataClass && !namedConstructors.isEmpty()) {
                error(
                        namedConstructors.getFirst().name(),
                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                        "Data classes cannot declare alternate named constructors.");
            }
            if (constructor == null) {
                final var canonicalName = new Token(IDENTIFIER, "new", null, name.span());
                constructor = new Stmt.Constructor(canonicalName, true, onceConstructors, true);
            }
            return new Stmt.ClassDecl(
                    name,
                    List.copyOf(typeParameters.values()),
                    List.copyOf(contractUses),
                    List.copyOf(fields),
                    List.copyOf(properties),
                    constructor,
                    List.copyOf(namedConstructors),
                    List.copyOf(methods),
                    List.copyOf(staticFunctions),
                    List.copyOf(patterns),
                    isTopLevelPublic,
                    isEffect,
                    derivedContracts,
                    storedStateOrder,
                    higherKindedContractUses,
                    higherKindedImplementations,
                    literalSuffixes,
                    isDataClass,
                    dataComponents,
                    initializerBlocks,
                    List.of(),
                    closingBrace,
                    responseType,
                    onceConstructors,
                    scopedConstructors,
                    immutableModifier);
        } finally {
            activeTypeParameters = enclosingTypeParameters;
            activeSelfType = enclosingSelfType;
        }
    }

    private void rejectSelfDeclarationName(final Token name, final String kind) {
        if (simpleName(name.lexeme()).equals("Self")) {
            error(
                    name,
                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                    kind + " declarations cannot be named 'Self'; it is a contextual type name.");
        }
    }

    private static String simpleName(final String qualifiedName) {
        final var separator = qualifiedName.lastIndexOf('.');
        return separator < 0 ? qualifiedName : qualifiedName.substring(separator + 1);
    }

    private boolean isDataClassInitializerStart(final Token className) {
        if (!check(IDENTIFIER)) return false;
        final var simpleName = className.lexeme().substring(className.lexeme().lastIndexOf('.') + 1);
        if (!peek().lexeme().equals(simpleName) || current + 1 >= tokens.size()) return false;
        final var next = tokens.get(current + 1).type();
        return next == PERFORMS || next == LEFT_BRACE;
    }

    private Stmt.Witness higherKindedImplementation(
            final boolean delegating, final Token className, final List<TypeParameterDescriptor> classTypeParameters) {
        final var keyword = previous();
        final var contractType = collectType();
        final boolean higherKinded = contractType instanceof GenericDescriptor generic
                && generic.typeParameters().size() == 1
                && generic.typeParameters().getFirst() instanceof TypeConstructorDescriptor;
        final TypeDescriptor targetType;
        final List<TypeParameterDescriptor> witnessTypeParameters;
        if (higherKinded) {
            targetType = ((GenericDescriptor) contractType).typeParameters().getFirst();
            witnessTypeParameters = activeTypeParameters.values().stream()
                    .filter(TypeParameterDescriptor.class::isInstance)
                    .map(TypeParameterDescriptor.class::cast)
                    .filter(parameter -> targetType instanceof TypeConstructorDescriptor constructor
                            && constructor.arguments().contains(parameter))
                    .toList();
        } else {
            targetType = classType(className, classTypeParameters);
            witnessTypeParameters = List.copyOf(classTypeParameters);
        }
        final var implementationName = new Token(
                IDENTIFIER,
                "$zeron$witness$implementation$" + keyword.span().start().offset(),
                null,
                keyword.span());
        consume(LEFT_BRACE, "Expect '{' before implementation methods.");
        final var methods = new ArrayList<Stmt.WitnessMethod>();
        while (!check(RIGHT_BRACE) && !isAtEnd()) {
            final var isStatic = match(STATIC);
            final var markers = matchMethodMarkers();
            consume(
                    FN,
                    markers.any()
                            ? "Expect 'fn' after the method modifiers."
                            : "Expect 'fn' before an implementation method.");
            final var methodName = consumeMemberName("Expect implementation operation name.");
            final var methodTypeParameters = typeParameterDeclaration(methodName, true, true);
            final var enclosingMethodTypeParameters = activeTypeParameters;
            activeTypeParameters = new LinkedHashMap<>(enclosingMethodTypeParameters);
            activeTypeParameters.putAll(methodTypeParameters);
            final ParsedMethod parsed;
            try {
                parsed = methodSignature(
                        methodName,
                        false,
                        List.copyOf(methodTypeParameters.values()),
                        markers.scoped(),
                        markers.once(),
                        markers.borrow());
                if (parsed.returnRefinement() != null) {
                    error(
                            parsed.returnRefinement().where(),
                            DiagnosticCatalog.UNSUPPORTED_RETURN_REFINEMENT_TARGET,
                            "Witness methods do not support return refinements in version 1.");
                }
            } finally {
                activeTypeParameters = enclosingMethodTypeParameters;
            }
            final var sourceMethod = new Stmt.Function(
                    methodName,
                    parsed.parameters(),
                    parsed.typeDescriptor(),
                    parsed.body(),
                    false,
                    parsed.defaultValues(),
                    parsed.parameters().size()
                            - (parsed.variadic() ? 1 : 0)
                            - parsed.defaultValues().size(),
                    parsed.variadic());
            final var helperName = new Token(
                    IDENTIFIER,
                    implementationName.lexeme() + "$"
                            + parsed.typeDescriptor().receiverContext().jvmName(methodName.lexeme()),
                    null,
                    methodName.span());
            final var helperTypeParameters = new ArrayList<TypeParameterDescriptor>(witnessTypeParameters);
            helperTypeParameters.addAll(methodTypeParameters.values());
            helperTypeParameters.addAll(parsed.typeDescriptor().anonymousExistentialTypeParameters());
            final var helperType = witnessHelperType(
                    helperName.lexeme(),
                    parsed,
                    parsed.typeDescriptor().parameters(),
                    helperTypeParameters,
                    parsed.receiverParameter() ? 0 : -1);
            final var implementation = new Stmt.Function(
                    helperName,
                    parsed.parameters(),
                    helperType,
                    parsed.body(),
                    false,
                    parsed.defaultValues(),
                    sourceMethod.minimumArity(),
                    parsed.variadic());
            methods.add(new Stmt.WitnessMethod(methodName, sourceMethod, implementation, isStatic));
        }
        final var closingBrace = consume(RIGHT_BRACE, "Expect '}' after implementation methods.");
        return new Stmt.Witness(
                implementationName,
                witnessTypeParameters,
                contractType,
                targetType,
                methods,
                false,
                List.of(),
                higherKinded,
                closingBrace,
                delegating);
    }

    private Stmt.Pattern classPattern(final boolean isPublic) {
        final var name = consume(IDENTIFIER, "Expect pattern name.");
        consume(LEFT_PAREN, "Expect '(' after pattern name.");
        final var outputs = new ArrayList<Stmt.PatternOutput>();
        if (!check(RIGHT_PAREN)) {
            do {
                final var outputName = consume(IDENTIFIER, "Expect pattern output name.");
                consume(COLON, "Expect ':' after pattern output name.");
                outputs.add(new Stmt.PatternOutput(outputName, collectType()));
            } while (match(COMMA));
        }
        consume(RIGHT_PAREN, "Expect ')' after pattern outputs.");
        final var condition = matchSoftKeyword("when") ? expression() : null;
        consume(LEFT_BRACE, "Expect '{' before pattern body.");
        final var previousLevelMarker = levelMarker;
        levelMarker = new LevelMarker(levelMarker);
        final List<Stmt> body;
        try {
            body = block();
        } finally {
            levelMarker = previousLevelMarker;
        }
        return new Stmt.Pattern(name, outputs, condition, body, isPublic);
    }

    private void validateScopedType(final TypeDescriptor type, final Token where, final boolean allowSelf) {
        var base = type;
        while (true) {
            if (base instanceof NullableDescriptor nullable) {
                base = nullable.baseType();
                continue;
            }
            if (base instanceof ReferenceDescriptor reference) {
                base = reference.baseType();
                continue;
            }
            break;
        }
        if (allowSelf && base instanceof SelfDescriptor) return;
        if (base instanceof GenericDescriptor) {
            // ZEP-0227: admitted generic carriers and cursors carry a receiver-tied scoped view.
        } else if (base instanceof ArrayDescriptor) {
            error(
                    where,
                    DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    "A scoped array is not supported in this version; indexing would expose the "
                            + "scoped value. Use a scoped concrete class or contract type.");
        } else if (base instanceof TypeParameterDescriptor parameter) {
            // ZEP-0224: a type parameter that opted in with `admits scoped` is relative-qualified
            // throughout its signature, so the derived callback forms `scoped T` and `scoped U` are
            // writable. A parameter without the marker keeps the version-1 rejection.
            if (parameter.admitsScopedArguments()) return;
            error(
                    where,
                    DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    "A scoped type parameter requires the deferred generic admissibility design in "
                            + "ZEP-0202. Use a scoped concrete class or contract type.");
        } else if (base instanceof FunctionDescriptor) {
            error(
                    where,
                    DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    "A scoped function type is not supported; mark the function type's receiver or "
                            + "parameter as scoped instead.");
        } else if (!(base instanceof NominalDescriptor)) {
            error(
                    where,
                    DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    "A scoped type must be a non-generic class or contract type, optionally with "
                            + "'&' or '?'. Built-in and effect-row scoped types are not supported.");
        }
    }

    /// The affinity and confinement markers of a binding position. The canonical order is
    /// `scoped once`; ZEP-0236 adds the leading `borrow` parameter mode.
    private record BindingMarkers(boolean scoped, boolean once, boolean borrow) {
        static BindingMarkers none() {
            return new BindingMarkers(false, false, false);
        }
    }

    private static ParameterMode parameterMode(final BindingMarkers markers) {
        if (markers.borrow()) return ParameterMode.BORROW;
        return markers.once() ? ParameterMode.ONCE : ParameterMode.ORDINARY;
    }

    private static boolean borrowOnce(final BindingMarkers markers) {
        return markers.borrow() && markers.once();
    }

    /// The modifiers before an instance method: `scoped`, `once`, `borrow`, or the composed
    /// `scoped once`.
    private record MethodMarkers(boolean scoped, boolean once, boolean borrow) {
        boolean any() {
            return scoped || once || borrow;
        }
    }

    /// Consumes the optional binding markers before a parameter or result type. ZEP-0236 adds
    /// `borrow` as a leading parameter mode; `borrow once T` borrows an at-most-once element view.
    private BindingMarkers matchBindingMarkers() {
        final var borrow = matchSoftKeyword("borrow");
        var once = false;
        if (matchSoftKeyword("scoped")) {
            once = matchSoftKeyword("once");
            return new BindingMarkers(true, once, borrow);
        }
        if (matchSoftKeyword("once")) {
            once = true;
            if (matchSoftKeyword("scoped")) {
                error(
                        previous(),
                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                        "The canonical order is 'scoped once' or 'borrow scoped once'.");
            }
        }
        return new BindingMarkers(false, once, borrow);
    }

    private BindingMarkers matchResultBindingMarkers() {
        final var markers = matchBindingMarkers();
        if (markers.borrow()) {
            error(
                    previous(),
                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                    "'borrow' is a parameter mode; it cannot mark a result type.");
        }
        return markers;
    }

    /// Consumes the optional method modifiers. `scoped` and `once` compose in that order; `borrow`
    /// is exclusive because it states that the receiver is not consumed.
    private MethodMarkers matchMethodMarkers() {
        var once = false;
        if (matchSoftKeyword("scoped")) {
            once = matchSoftKeyword("once");
            return new MethodMarkers(true, once, false);
        }
        if (matchSoftKeyword("once")) {
            once = true;
            if (matchSoftKeyword("scoped")) {
                error(
                        previous(),
                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                        "The canonical order is 'scoped once'.");
            }
        } else if (matchSoftKeyword("borrow")) {
            if (check(IDENTIFIER)
                    && (peek().lexeme().equals("scoped") || peek().lexeme().equals("once"))) {
                error(
                        peek(),
                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                        "A 'borrow' method cannot also be 'scoped' or 'once'.");
                advance();
            }
            return new MethodMarkers(false, false, true);
        }
        return new MethodMarkers(false, once, false);
    }

    /// Rejects an affinity marker on a value that cannot be consumed: primitives, `Unit`, arrays,
    /// function values, and effect types have no binding to restrict.
    private void validateAffineType(final TypeDescriptor type, final Token where) {
        var base = type instanceof ReferenceDescriptor reference ? reference.baseType() : type;
        if (base instanceof NullableDescriptor nullable) base = nullable.baseType();
        final var reason = switch (base) {
            case ArrayDescriptor ignored -> "an array";
            case FunctionDescriptor ignored -> "a function value";
            case IntDescriptor ignored -> "a primitive";
            case LongDescriptor ignored -> "a primitive";
            case FloatDescriptor ignored -> "a primitive";
            case ByteDescriptor ignored -> "a primitive";
            case BooleanDescriptor ignored -> "a primitive";
            case CharDescriptor ignored -> "a primitive";
            case UnitDescriptor ignored -> "'Unit'";
            case NullDescriptor ignored -> "'null'";
            case TypeParameterDescriptor parameter
            when parameter.isEffectKind() || parameter.isEffectRowKind() -> "an effect";
            default -> null;
        };
        if (reason != null) {
            error(
                    where,
                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                    "A 'once' binding cannot name " + reason
                            + "; only a class, contract, or type-parameter value can be consumed.");
        }
    }

    /// Rejects a `scoped` marker in a type position that does not admit one. A valid marker is
    /// consumed by the parameter, receiver, or scoped-result grammar before the type is parsed, so
    /// any marker reaching here is misplaced and would otherwise be read as a type name.
    private void rejectMisplacedScopedMarker() {
        if (!check(IDENTIFIER)) return;
        final var marker = peek().lexeme();
        final var scoped = marker.equals("scoped");
        final var once = marker.equals("once");
        final var borrow = marker.equals("borrow");
        if (!scoped && !once && !borrow) return;
        advance();
        if (borrow) {
            error(
                    previous(),
                    DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    scopedTypePosition == ScopedTypePosition.HOST_SIGNATURE
                            ? "A 'borrow' parameter cannot appear in an external (host) signature."
                            : "'borrow' is a parameter mode; it is only valid before a parameter type.");
            return;
        }
        if (once) {
            error(
                    previous(),
                    DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                    switch (scopedTypePosition) {
                        case TYPE_ARGUMENT ->
                            "A 'once' type cannot be used as a type argument; container "
                                    + "affinity is not enabled in this version. Consume the value through a "
                                    + "'once' parameter or member instead.";
                        case HOST_SIGNATURE -> "A 'once' type cannot appear in an external (host) signature.";
                        case DECLARATION ->
                            "A 'once' marker is only valid on a parameter, a receiver, " + "or a method result.";
                    });
            return;
        }
        error(
                previous(),
                DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                switch (scopedTypePosition) {
                    case TYPE_ARGUMENT ->
                        "A scoped type cannot be used as a type argument; a generic "
                                + "container would expose the scoped value through its members. Pass the "
                                + "scoped value directly instead.";
                    case HOST_SIGNATURE -> "A scoped type cannot appear in an external (host) signature.";
                    case DECLARATION ->
                        "A scoped marker is only valid on a parameter, a receiver, or " + "a scoped method result.";
                });
    }

    private TypeDescriptor collectHostType() {
        final var previous = scopedTypePosition;
        scopedTypePosition = ScopedTypePosition.HOST_SIGNATURE;
        try {
            return collectType();
        } finally {
            scopedTypePosition = previous;
        }
    }

    private Stmt.Method classMethod(
            final boolean isPublic,
            final boolean isMutating,
            final Token name,
            final Token className,
            final boolean classIsPublic) {
        return classMethod(isPublic, isMutating, false, name, className, classIsPublic);
    }

    private Stmt.Method classMethod(
            final boolean isPublic,
            final boolean isMutating,
            final boolean isScoped,
            final Token name,
            final Token className,
            final boolean classIsPublic) {
        return classMethod(isPublic, isMutating, isScoped, false, false, name, className, classIsPublic);
    }

    private Stmt.Method classMethod(
            final boolean isPublic,
            final boolean isMutating,
            final boolean isScoped,
            final boolean isOnce,
            final boolean isBorrow,
            final Token name,
            final Token className,
            final boolean classIsPublic) {
        final var methodTypeParameters = typeParameterDeclaration(name, true, true, false, true);
        final var enclosingTypeParameters = activeTypeParameters;
        activeTypeParameters = new LinkedHashMap<>(enclosingTypeParameters);
        activeTypeParameters.putAll(methodTypeParameters);
        try {
            final var signature = methodSignature(
                    name, false, List.copyOf(methodTypeParameters.values()), isScoped, isOnce, isBorrow);
            if (signature.receiverParameter()) {
                error(
                        name,
                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                        "Class methods do not declare receiver parameters.");
            }
            for (var index = 0; index < signature.parameterAnnotations().size(); index++) {
                if (className != null) {
                    recordAnnotationSite(
                            Stmt.AnnotationTarget.PARAMETER,
                            className.lexeme() + "." + name.lexeme(),
                            signature.typeDescriptor().descriptor(),
                            index,
                            classIsPublic && isPublic,
                            signature.parameterAnnotations().get(index));
                }
            }
            final var method = new Stmt.Method(
                    name,
                    signature.parameters(),
                    signature.typeDescriptor(),
                    isPublic,
                    isMutating,
                    signature.body(),
                    signature.defaultValues(),
                    signature.parameters().size()
                            - (signature.variadic() ? 1 : 0)
                            - signature.defaultValues().size(),
                    signature.variadic(),
                    signature.parameterRefinements(),
                    signature.returnRefinement());
            // Read the parsed flags before the affinity setter resets the mode representation.
            final var onceFlags = signature.typeDescriptor().onceParameterFlags();
            final var onceResult = signature.typeDescriptor().onceResult();
            final var parameterModes = signature.typeDescriptor().parameterModes();
            final var borrowOnceFlags = signature.typeDescriptor().borrowOnceParameterFlags();
            method.typeDescriptor()
                    .withScopedSignature(signature.scopedParameters(), isScoped, signature.scopedResult())
                    .withAffinitySignature(onceFlags, isOnce, onceResult, isBorrow)
                    .withParameterModes(parameterModes, borrowOnceFlags);
            return method;
        } finally {
            activeTypeParameters = enclosingTypeParameters;
        }
    }

    private Stmt.Method classMethod(final boolean isPublic, final boolean isMutating, final Token name) {
        return classMethod(isPublic, isMutating, name, null, false);
    }

    /// Parses a class-scoped static function without giving it access to the class's type
    /// parameters or receiver; it is lowered to a companion namespace function.
    private Stmt.Function staticClassFunction(
            final boolean isPublic, final Token name, final Token className, final boolean classIsPublic) {
        final var methodTypeParameters = typeParameterDeclaration(name, true, true, false, true);
        final var enclosingTypeParameters = activeTypeParameters;
        activeTypeParameters = new LinkedHashMap<>(methodTypeParameters);
        final var enclosingStaticFunction = parsingStaticFunction;
        parsingStaticFunction = true;
        try {
            final var signature = methodSignature(name, false, List.copyOf(methodTypeParameters.values()));
            if (signature.receiverParameter()) {
                error(
                        name,
                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                        "Static functions do not declare receiver parameters.");
            }
            for (var index = 0; index < signature.parameterAnnotations().size(); index++) {
                recordAnnotationSite(
                        Stmt.AnnotationTarget.PARAMETER,
                        className.lexeme() + "." + name.lexeme(),
                        signature.typeDescriptor().descriptor(),
                        index,
                        classIsPublic && isPublic,
                        signature.parameterAnnotations().get(index));
            }
            return new Stmt.Function(
                    name,
                    signature.parameters(),
                    signature.typeDescriptor(),
                    signature.body(),
                    isPublic,
                    signature.defaultValues(),
                    signature.parameters().size()
                            - (signature.variadic() ? 1 : 0)
                            - signature.defaultValues().size(),
                    signature.variadic(),
                    false,
                    null,
                    signature.parameterRefinements(),
                    signature.returnRefinement());
        } finally {
            parsingStaticFunction = enclosingStaticFunction;
            activeTypeParameters = enclosingTypeParameters;
        }
    }

    private boolean isClassMethodStart() {
        if (!check(IDENTIFIER)) return false;
        return checkNext(LEFT_PAREN) || checkNext(LESS);
    }

    private Stmt.Property classProperty(final Token name, final boolean isPublic, final boolean isMutating) {
        return classProperty(name, isPublic, isMutating, false);
    }

    private Stmt.Property classProperty(
            final Token name, final boolean isPublic, final boolean isMutating, final boolean isBorrow) {
        final var type = collectStoredType();
        final var initializer = match(EQUAL) ? expression() : null;
        List<Stmt> getterBody = null;
        List<Stmt> setterBody = null;
        Token setterParameter = null;
        if (match(LEFT_BRACE)) {
            final var previousLevel = levelMarker;
            levelMarker = new LevelMarker(levelMarker);
            try {
                while (!check(RIGHT_BRACE) && !isAtEnd()) {
                    if (matchSoftKeyword("get")) {
                        if (getterBody != null)
                            error(
                                    previous(),
                                    DiagnosticCatalog.DUPLICATE_DECLARATION_COMPONENT,
                                    "Duplicate property getter.");
                        getterBody = accessorBody("getter");
                    } else if (matchSoftKeyword("set")) {
                        if (setterBody != null)
                            error(
                                    previous(),
                                    DiagnosticCatalog.DUPLICATE_DECLARATION_COMPONENT,
                                    "Duplicate property setter.");
                        consume(LEFT_PAREN, "Expect '(' after 'set'.");
                        setterParameter = consume(IDENTIFIER, "Expect setter value parameter.");
                        consume(RIGHT_PAREN, "Expect ')' after setter parameter.");
                        setterBody = accessorBody("setter");
                    } else {
                        throw error(peek(), "Expect 'get' or 'set' in property accessor block.");
                    }
                }
                consume(RIGHT_BRACE, "Expect '}' after property accessors.");
            } finally {
                levelMarker = previousLevel;
            }
        } else {
            consume(SEMICOLON, "Expect ';' after property declaration.");
        }
        if (getterBody != null && setterBody == null && isMutating) {
            error(name, DiagnosticCatalog.INVALID_PROPERTY_DECLARATION, "A 'mut' property requires a setter.");
        }
        if ((getterBody != null || setterBody != null) && getterBody == null) {
            error(name, DiagnosticCatalog.INVALID_PROPERTY_DECLARATION, "A custom property requires a getter.");
        }
        if (!isMutating && setterBody != null) {
            error(name, DiagnosticCatalog.INVALID_PROPERTY_DECLARATION, "A property setter requires 'mut'.");
        }
        if (getterBody == null && setterBody != null) {
            error(name, DiagnosticCatalog.INVALID_PROPERTY_DECLARATION, "A custom setter requires a getter.");
        }
        if (initializer != null && getterBody != null) {
            error(
                    name,
                    DiagnosticCatalog.INVALID_PROPERTY_DECLARATION,
                    "A custom property cannot have an initializer.");
        }
        return new Stmt.Property(
                name,
                type,
                initializer,
                isPublic,
                isMutating,
                getterBody,
                setterParameter,
                setterBody,
                initializer == null && getterBody == null && setterBody == null,
                isBorrow);
    }

    private List<Stmt> accessorBody(final String accessorName) {
        if (match(EQUAL)) {
            final var location = peek();
            final var expression = expression();
            consume(SEMICOLON, "Expect ';' after " + accessorName + " expression.");
            return List.of(
                    accessorName.equals("getter")
                            ? new Stmt.Return(expression, location)
                            : new Stmt.Expression(expression));
        }
        consume(LEFT_BRACE, "Expect '=' or '{' before " + accessorName + " body.");
        return block();
    }

    private static final java.util.Set<String> CONSTRUCTOR_QUALIFIERS =
            java.util.Set.of("once", "scoped", "nullable", "readonly", "borrow");

    /// Whether the soft keywords at the cursor lead to a `constructor` keyword. This keeps
    /// `once`, `scoped`, and `borrow` usable as method markers without consuming a method name.
    private boolean isConstructorQualifierStart() {
        var index = current;
        while (index < tokens.size()
                && tokens.get(index).type() == IDENTIFIER
                && CONSTRUCTOR_QUALIFIERS.contains(tokens.get(index).lexeme())) {
            index++;
        }
        return index > current && index < tokens.size() && tokens.get(index).type() == CONSTRUCTOR;
    }

    private Stmt.NamedConstructor namedConstructor(
            final Token constructorName,
            final boolean isPublic,
            final Token className,
            final List<TypeParameterDescriptor> classTypeParameters,
            final boolean classIsPublic,
            final boolean onceResult) {
        consume(LEFT_PAREN, "Expect '(' after named constructor name.");
        final var parameterNames = new ArrayList<Token>();
        final var parameterTypes = new ArrayList<TypeDescriptor>();
        final var parameterModes = new ArrayList<ParameterMode>();
        final var borrowOnceParameters = new ArrayList<Boolean>();
        final var parameterAnnotations = new ArrayList<List<Stmt.AnnotationApplication>>();
        final var affineConstruction =
                classTypeParameters.stream().anyMatch(parameter -> parameter.admitsOnceArguments());
        var variadic = false;
        if (!check(RIGHT_PAREN)) {
            do {
                if (variadic) {
                    throw error(
                            peek(),
                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                            "A variadic parameter must be last.");
                }
                if (parameterNames.size() >= 254)
                    error(
                            peek(),
                            DiagnosticCatalog.TOO_MANY_PARAMETERS_OR_ARGUMENTS,
                            "Can't have more than 254 parameters.");
                parameterAnnotations.add(annotationApplications());
                parameterNames.add(consume(IDENTIFIER, "Expect parameter name."));
                consume(COLON, "Expect ':' after parameter name.");
                final var markers = matchBindingMarkers();
                final var once = markers.once();
                if (markers.scoped()) {
                    error(
                            parameterNames.getLast(),
                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                            "A named constructor parameter cannot be scoped.");
                }
                final var parameterType = collectType();
                variadic = match(ELLIPSIS);
                if (variadic && markers.borrow()) {
                    error(
                            parameterNames.getLast(),
                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                            "A variadic parameter cannot be borrowed.");
                }
                if (once && !markers.borrow()) {
                    // ZEP-0235: the construction-only variadic exception. The call expands into
                    // scalar arguments, so no reusable affine array is materialized.
                    if (!affineConstruction) {
                        error(
                                parameterNames.getLast(),
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "A 'once' parameter is only allowed on an admitted-container construction entry point.");
                    } else {
                        validateAffineType(parameterType, parameterNames.getLast());
                    }
                }
                parameterModes.add(parameterMode(markers));
                borrowOnceParameters.add(borrowOnce(markers));
                parameterTypes.add(variadic ? TypeDescriptor.arrayOf(parameterType) : parameterType);
            } while (match(COMMA));
        }
        consume(RIGHT_PAREN, "Expect ')' after named constructor parameters.");

        final var ownerType = classType(className, classTypeParameters);
        final TypeDescriptor returnType = new ReferenceDescriptor(ownerType);
        if (matchSoftKeyword("where")) {
            error(
                    previous(),
                    DiagnosticCatalog.UNSUPPORTED_RETURN_REFINEMENT_TARGET,
                    "Named constructors do not support return refinements in version 1.");
        }
        final var raisedEffects = parseRaisedEffects();
        final var descriptor = TypeDescriptor.functionWithEffectsOf(
                        constructorName.lexeme(), returnType, parameterTypes, List.of(), raisedEffects)
                .withAffinitySignature(
                        parameterModes.stream()
                                .map(mode -> mode == ParameterMode.ONCE)
                                .toList(),
                        false,
                        onceResult,
                        false)
                .withParameterModes(parameterModes, borrowOnceParameters);
        for (var index = 0; index < parameterAnnotations.size(); index++) {
            recordAnnotationSite(
                    Stmt.AnnotationTarget.PARAMETER,
                    className.lexeme() + "." + constructorName.lexeme(),
                    descriptor.descriptor(),
                    index,
                    classIsPublic && isPublic,
                    parameterAnnotations.get(index));
        }
        final var enclosingLevelMarker = levelMarker;
        levelMarker = new LevelMarker(levelMarker);
        try {
            final List<Stmt> body;
            if (match(EQUAL)) {
                body = List.of(expressionReturn());
                consume(SEMICOLON, "Expect ';' after named constructor expression.");
            } else {
                consume(LEFT_BRACE, "Expect '=' or '{' before named constructor body.");
                body = block();
            }
            return new Stmt.NamedConstructor(
                    constructorName, List.copyOf(parameterNames), descriptor, isPublic, body, variadic);
        } finally {
            levelMarker = enclosingLevelMarker;
        }
    }

    private TypeDescriptor classType(final Token className, final List<TypeParameterDescriptor> classTypeParameters) {
        if (classTypeParameters.isEmpty()) return TypeDescriptor.of(className.lexeme());
        return TypeDescriptor.binderGenericOf(TypeDescriptor.ofName(className.lexeme()), classTypeParameters);
    }

    private Stmt.ContractDecl contractDeclaration(final boolean isTopLevelPublic) {
        return contractDeclaration(isTopLevelPublic, false);
    }

    private Stmt.ContractDecl contractDeclaration(final boolean isTopLevelPublic, final boolean isSealed) {
        final var name = qualifyDeclaredType(consume(IDENTIFIER, "Expect contract name."));
        rejectSelfDeclarationName(name, "Contract");
        final var typeParameters = typeParameterDeclaration(name, true, false, true);
        final var higherKindedParameters = typeParameters.values().stream()
                .filter(TypeParameterDescriptor::isHigherKinded)
                .count();
        if (higherKindedParameters > 0 && (higherKindedParameters != 1 || typeParameters.size() != 1)) {
            error(
                    name,
                    DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                    "An HKT contract must declare exactly one higher-kinded parameter.");
        }
        final var isHigherKinded = higherKindedParameters == 1;
        final var enclosingTypeParameters = activeTypeParameters;
        final var enclosingSelfType = activeSelfType;
        activeTypeParameters = typeParameters;
        activeSelfType = new SelfDescriptor(name.lexeme());
        try {
            final var requiredContracts = new ArrayList<Stmt.ContractUse>();
            if (isSoftKeyword("requires")) {
                contractRequiresKeywords.add(consumeSoftKeyword("requires"));
                do {
                    final var requiredName = unresolvedTypeToken(consume(IDENTIFIER, "Expect required contract name."));
                    final var hasTypeArguments = match(LESS);
                    final var typeArguments = hasTypeArguments ? collectTypeArguments() : List.<TypeDescriptor>of();
                    if (hasTypeArguments) consume(GREATER, "Expect '>' after required contract type arguments.");
                    requiredContracts.add(new Stmt.ContractUse(requiredName, typeArguments));
                } while (match(PLUS));
            }
            final var permittedClasses = new ArrayList<Stmt.ContractUse>();
            if (matchSoftKeyword("permits")) {
                do {
                    final var className = unresolvedTypeToken(consume(IDENTIFIER, "Expect permitted class name."));
                    final var hasTypeArguments = match(LESS);
                    final var typeArguments = hasTypeArguments ? collectTypeArguments() : List.<TypeDescriptor>of();
                    if (hasTypeArguments) consume(GREATER, "Expect '>' after permitted class type arguments.");
                    permittedClasses.add(new Stmt.ContractUse(className, typeArguments));
                } while (match(COMMA));
            }
            if (isSealed != !permittedClasses.isEmpty()) {
                error(
                        name,
                        DiagnosticCatalog.INVALID_SEALED_CONTRACT_DECLARATION,
                        isSealed
                                ? "A sealed contract must declare at least one permitted class."
                                : "Only sealed contracts may declare permitted classes.");
            }
            consume(LEFT_BRACE, "Expect '{' before contract members.");
            final var methods = new ArrayList<Stmt.ContractMethod>();
            final var properties = new ArrayList<Stmt.ContractProperty>();
            while (!check(RIGHT_BRACE) && !isAtEnd()) {
                final var memberDocumentation = documentationBefore(peek());
                final var memberAnnotations = annotationApplications();
                final var isDefault = match(DEFAULT);
                final var markers = matchMethodMarkers();
                final var isScoped = markers.scoped();
                final var isOnce = markers.once();
                final var isBorrow = markers.borrow();
                final var isMutating = match(MUT);
                final var isStatic = match(STATIC);
                if (markers.any()) match(FN);
                if (match(CONSTRUCTOR)) {
                    throw error(
                            previous(),
                            DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                            "Contract constructor requirements were removed; pass a factory explicitly "
                                    + "or use an HKT capability.");
                }
                if (match(PROPERTY)) {
                    if (isStatic)
                        error(
                                previous(),
                                DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                                "Contract properties are instance requirements and cannot be static.");
                    if (isHigherKinded)
                        error(
                                previous(),
                                DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                                "HKT contracts cannot declare instance properties.");
                    if (isDefault)
                        error(
                                previous(),
                                DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                                "Contract properties cannot have default implementations.");
                    final var propertyName = consume(IDENTIFIER, "Expect property name.");
                    if (isScoped) {
                        error(
                                propertyName,
                                DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                                "Contract properties cannot be scoped; declare a scoped method instead.");
                    }
                    if (isOnce) {
                        error(
                                propertyName,
                                DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                                "Contract properties cannot consume a receiver.");
                    }
                    consume(COLON, "Expect ':' after property name.");
                    final var propertyType = collectStoredType();
                    properties.add(new Stmt.ContractProperty(propertyName, propertyType, isMutating, isBorrow));
                    recordAnnotationSite(
                            Stmt.AnnotationTarget.PROPERTY,
                            name.lexeme() + "." + propertyName.lexeme(),
                            propertyType.descriptor(),
                            -1,
                            isTopLevelPublic,
                            memberAnnotations);
                    if (memberDocumentation != null) documentation.put(propertyName, memberDocumentation);
                    consume(SEMICOLON, "Expect ';' after contract property requirement.");
                    continue;
                }
                final var methodName = consumeMemberName("Expect contract method name.");
                if (isScoped && isStatic) {
                    error(
                            methodName,
                            DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                            "Static contract methods cannot be scoped.");
                }
                if (isHigherKinded && isDefault && isStatic) {
                    error(
                            methodName,
                            DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                            "HKT contract default methods cannot be static.");
                }
                if (isStatic && (isOnce || isBorrow)) {
                    error(
                            methodName,
                            DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                            "Static contract methods have no receiver to consume or borrow.");
                }
                final var methodTypeParameters = typeParameterDeclaration(methodName, true, true);
                final var enclosingMethodTypeParameters = activeTypeParameters;
                activeTypeParameters = new LinkedHashMap<>(enclosingMethodTypeParameters);
                activeTypeParameters.putAll(methodTypeParameters);
                try {
                    final var signature = methodSignature(
                            methodName,
                            !isDefault,
                            List.copyOf(methodTypeParameters.values()),
                            isScoped,
                            isOnce,
                            isBorrow);
                    if (signature.receiverParameter() && !isHigherKinded) {
                        error(
                                methodName,
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "Only HKT contract methods may declare a receiver parameter.");
                    }
                    if (signature.receiverParameter() && isStatic) {
                        error(
                                methodName,
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "Static contract methods cannot declare a receiver parameter.");
                    }
                    if (isStatic && isMutating) {
                        error(
                                methodName,
                                DiagnosticCatalog.INVALID_CONTRACT_MEMBER,
                                "Static contract methods cannot be mutating.");
                    }
                    recordAnnotationSite(
                            Stmt.AnnotationTarget.METHOD,
                            name.lexeme() + "." + methodName.lexeme(),
                            signature.typeDescriptor().descriptor(),
                            -1,
                            isTopLevelPublic,
                            memberAnnotations);
                    for (var index = 0; index < signature.parameterAnnotations().size(); index++) {
                        recordAnnotationSite(
                                Stmt.AnnotationTarget.PARAMETER,
                                name.lexeme() + "." + methodName.lexeme(),
                                signature.typeDescriptor().descriptor(),
                                index,
                                isTopLevelPublic,
                                signature.parameterAnnotations().get(index));
                    }
                    methods.add(new Stmt.ContractMethod(
                            methodName,
                            signature.parameters(),
                            signature.typeDescriptor(),
                            isMutating,
                            isDefault,
                            isDefault ? signature.body() : List.of(),
                            signature.defaultValues(),
                            signature.parameters().size()
                                    - (signature.variadic() ? 1 : 0)
                                    - signature.defaultValues().size(),
                            signature.variadic(),
                            isStatic));
                    if (memberDocumentation != null) documentation.put(methodName, memberDocumentation);
                } finally {
                    activeTypeParameters = enclosingMethodTypeParameters;
                }
            }
            consume(RIGHT_BRACE, "Expect '}' after contract members.");
            return new Stmt.ContractDecl(
                    name,
                    List.copyOf(typeParameters.values()),
                    List.copyOf(requiredContracts),
                    List.copyOf(methods),
                    List.copyOf(properties),
                    isTopLevelPublic,
                    isSealed,
                    isHigherKinded,
                    permittedClasses);
        } finally {
            activeTypeParameters = enclosingTypeParameters;
            activeSelfType = enclosingSelfType;
        }
    }

    private record ParsedMethod(
            List<Token> parameters,
            com.maruseron.zeron.domain.FunctionDescriptor typeDescriptor,
            List<Stmt> body,
            List<Expr> defaultValues,
            boolean variadic,
            boolean receiverParameter,
            List<List<Stmt.AnnotationApplication>> parameterAnnotations,
            List<Boolean> scopedParameters,
            boolean scopedResult,
            List<Stmt.ParameterRefinement> parameterRefinements,
            Stmt.ReturnRefinement returnRefinement) {}

    private ParsedMethod methodSignature(
            final Token name, final boolean isContract, final List<TypeParameterDescriptor> typeParameters) {
        return methodSignature(name, isContract, typeParameters, false, false, false);
    }

    private ParsedMethod methodSignature(
            final Token name,
            final boolean isContract,
            final List<TypeParameterDescriptor> typeParameters,
            final boolean scopedMethod) {
        return methodSignature(name, isContract, typeParameters, scopedMethod, false, false);
    }

    private ParsedMethod methodSignature(
            final Token name,
            final boolean isContract,
            final List<TypeParameterDescriptor> typeParameters,
            final boolean scopedMethod,
            final boolean onceMethod,
            final boolean borrowMethod) {
        consume(LEFT_PAREN, "Expect '(' after method name.");
        final var parameterNames = new ArrayList<Token>();
        final var parameterTypes = new ArrayList<TypeDescriptor>();
        final var scopedParameters = new ArrayList<Boolean>();
        final var parameterModes = new ArrayList<ParameterMode>();
        final var borrowOnceParameters = new ArrayList<Boolean>();
        final var defaultValues = new ArrayList<Expr>();
        final var parameterAnnotations = new ArrayList<List<Stmt.AnnotationApplication>>();
        final var parameterRefinements = new ArrayList<Stmt.ParameterRefinement>();
        final var anonymousTypeParameters = new ArrayList<TypeParameterDescriptor>();
        final var previousAnonymousSink = pendingAnonymousTypeParameters;
        var hasDefault = false;
        var variadic = false;
        var receiverParameter = false;
        pendingAnonymousTypeParameters = anonymousTypeParameters;
        try {
            if (!check(RIGHT_PAREN)) {
                do {
                    if (variadic) {
                        throw error(
                                peek(),
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "A variadic parameter must be last.");
                    }
                    if (parameterNames.size() >= 254)
                        error(
                                peek(),
                                DiagnosticCatalog.TOO_MANY_PARAMETERS_OR_ARGUMENTS,
                                "Can't have more than 254 parameters.");
                    final var annotations = annotationApplications();
                    if (match(THIS)) {
                        if (!parameterNames.isEmpty()) {
                            error(
                                    previous(),
                                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                    "The receiver parameter must be first.");
                        }
                        receiverParameter = true;
                        parameterNames.add(previous());
                        parameterAnnotations.add(annotations);
                    } else {
                        parameterAnnotations.add(annotations);
                        parameterNames.add(consume(IDENTIFIER, "Expect parameter name."));
                    }
                    consume(COLON, "Expect ':' after parameter name.");
                    final var markers = matchBindingMarkers();
                    final var scoped = markers.scoped();
                    final var once = markers.once();
                    final var parameterType = collectType();
                    variadic = match(ELLIPSIS);
                    if (receiverParameter && (variadic || check(EQUAL))) {
                        error(
                                previous(),
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "The receiver parameter cannot be variadic or have a default.");
                    }
                    if (receiverParameter && scoped) {
                        error(
                                parameterNames.getLast(),
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "A receiver parameter cannot be scoped.");
                    }
                    if (receiverParameter && markers.borrow()) {
                        error(
                                parameterNames.getLast(),
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "A receiver parameter cannot be borrowed; mark the method 'borrow' instead.");
                    }
                    if (variadic && scoped) {
                        error(
                                parameterNames.getLast(),
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "A variadic parameter cannot be scoped.");
                    }
                    if (variadic && markers.borrow()) {
                        error(
                                parameterNames.getLast(),
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "A variadic parameter cannot be borrowed.");
                    }
                    if (variadic && once && !markers.borrow()) {
                        error(
                                parameterNames.getLast(),
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "A variadic parameter cannot be consumed once; its array is reusable.");
                    }
                    if (scoped) validateScopedType(parameterType, parameterNames.getLast(), false);
                    if (once && !markers.borrow()) validateAffineType(parameterType, parameterNames.getLast());
                    scopedParameters.add(scoped);
                    parameterModes.add(parameterMode(markers));
                    borrowOnceParameters.add(borrowOnce(markers));
                    final var effectiveParameterType = variadic ? TypeDescriptor.arrayOf(parameterType) : parameterType;
                    validateAnonymousParameterType(effectiveParameterType, parameterNames.getLast());
                    if (receiverParameter && containsAnonymousExistential(effectiveParameterType)) {
                        error(
                                parameterNames.getLast(),
                                DiagnosticCatalog.INVALID_OPENING_PATTERN,
                                "An anonymous existential is not allowed in a receiver parameter.");
                    }
                    parameterTypes.add(effectiveParameterType);
                    Stmt.ParameterRefinement parameterRefinement = null;
                    if (matchSoftKeyword("where")) {
                        final var whereToken = previous();
                        if (receiverParameter) {
                            error(
                                    whereToken,
                                    DiagnosticCatalog.INVALID_PARAMETER_REFINEMENT,
                                    "A receiver parameter cannot have a refinement; use an explicit parameter.");
                        }
                        if (variadic) {
                            error(
                                    whereToken,
                                    DiagnosticCatalog.INVALID_PARAMETER_REFINEMENT,
                                    "A variadic parameter cannot have a refinement in version 1.");
                        }
                        if (isContract) {
                            error(
                                    whereToken,
                                    DiagnosticCatalog.INVALID_PARAMETER_REFINEMENT,
                                    "Contract methods do not support parameter refinements in version 1.");
                        }
                        parameterRefinement = new Stmt.ParameterRefinement(whereToken, expression(), null);
                    }
                    parameterRefinements.add(parameterRefinement);
                    if (variadic && check(EQUAL)) {
                        throw error(
                                peek(),
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "A variadic parameter cannot have a default.");
                    }
                    if (match(EQUAL)) {
                        if (parameterRefinement != null) {
                            error(
                                    previous(),
                                    DiagnosticCatalog.INVALID_PARAMETER_REFINEMENT,
                                    "A refined parameter cannot have a default value in version 1.");
                        }
                        hasDefault = true;
                        final var sink = pendingAnonymousTypeParameters;
                        pendingAnonymousTypeParameters = null;
                        try {
                            defaultValues.add(expression());
                        } finally {
                            pendingAnonymousTypeParameters = sink;
                        }
                    } else if (hasDefault && !variadic) {
                        error(
                                peek(),
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "Parameters with defaults must form a trailing suffix.");
                    }
                } while (match(COMMA));
            }
        } finally {
            pendingAnonymousTypeParameters = previousAnonymousSink;
        }
        consume(RIGHT_PAREN, "Expect ')' after parameters.");

        final var allTypeParameters = new ArrayList<TypeParameterDescriptor>(typeParameters);
        allTypeParameters.addAll(anonymousTypeParameters);
        final var hasReturnType = match(COLON);
        final var resultMarkers = hasReturnType ? matchResultBindingMarkers() : BindingMarkers.none();
        final var scopedResult = resultMarkers.scoped();
        final var onceResult = resultMarkers.once();
        final var returnType = hasReturnType ? collectType() : TypeDescriptor.ofUnit();
        if (onceResult) validateAffineType(returnType, name);
        Stmt.ReturnRefinement returnRefinement = null;
        if (matchSoftKeyword("where")) {
            final var whereToken = previous();
            if (!hasReturnType) {
                error(
                        whereToken,
                        DiagnosticCatalog.UNSUPPORTED_RETURN_REFINEMENT_TARGET,
                        "A return refinement requires an explicit return type on an eligible declaration.");
            }
            if (isContract) {
                error(
                        whereToken,
                        DiagnosticCatalog.UNSUPPORTED_RETURN_REFINEMENT_TARGET,
                        "Contract methods do not support return refinements in version 1.");
            }
            final var previousTrailingLambda = suppressTrailingLambda;
            suppressTrailingLambda = true;
            try {
                returnRefinement = new Stmt.ReturnRefinement(whereToken, or(), null);
            } finally {
                suppressTrailingLambda = previousTrailingLambda;
            }
        }
        final var raisedEffects = parseRaisedEffects();
        if (!hasReturnType)
            error(
                    name,
                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                    "Class and contract methods require an explicit return type.");
        if (scopedResult && !scopedMethod) {
            error(
                    name,
                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                    "Only a scoped method can declare a scoped result.");
        }
        if (scopedResult) validateScopedType(returnType, name, true);

        final var descriptor = TypeDescriptor.functionWithEffectsOf(
                        name.lexeme(), returnType, parameterTypes, allTypeParameters, raisedEffects)
                .withScopedSignature(scopedParameters, scopedMethod, scopedResult)
                .withAffinitySignature(
                        parameterModes.stream()
                                .map(mode -> mode == ParameterMode.ONCE)
                                .toList(),
                        onceMethod,
                        onceResult,
                        borrowMethod)
                .withParameterModes(parameterModes, borrowOnceParameters);
        if (isContract) {
            consume(SEMICOLON, "Expect ';' after contract method signature.");
            return new ParsedMethod(
                    List.copyOf(parameterNames),
                    descriptor,
                    List.of(),
                    List.copyOf(defaultValues),
                    variadic,
                    receiverParameter,
                    List.copyOf(parameterAnnotations),
                    List.copyOf(scopedParameters),
                    scopedResult,
                    Stmt.alignedList(parameterRefinements),
                    returnRefinement);
        }

        levelMarker = new LevelMarker(levelMarker);
        List<Stmt> body;
        if (match(EQUAL)) {
            body = List.of(expressionReturn());
            consume(SEMICOLON, "Expect ';' after method expression.");
            levelMarker = levelMarker.enclosing();
            return new ParsedMethod(
                    List.copyOf(parameterNames),
                    TypeDescriptor.functionWithEffectsOf(
                                    name.lexeme(), returnType, parameterTypes, allTypeParameters, raisedEffects)
                            .withScopedSignature(scopedParameters, scopedMethod, scopedResult)
                            .withAffinitySignature(
                                    parameterModes.stream()
                                            .map(mode -> mode == ParameterMode.ONCE)
                                            .toList(),
                                    onceMethod,
                                    onceResult,
                                    borrowMethod)
                            .withParameterModes(parameterModes, borrowOnceParameters),
                    body,
                    List.copyOf(defaultValues),
                    variadic,
                    receiverParameter,
                    List.copyOf(parameterAnnotations),
                    List.copyOf(scopedParameters),
                    scopedResult,
                    Stmt.alignedList(parameterRefinements),
                    returnRefinement);
        }

        consume(LEFT_BRACE, "Expect '{' before method body.");
        body = block();
        levelMarker = levelMarker.enclosing();
        return new ParsedMethod(
                List.copyOf(parameterNames),
                descriptor,
                body,
                List.copyOf(defaultValues),
                variadic,
                receiverParameter,
                List.copyOf(parameterAnnotations),
                List.copyOf(scopedParameters),
                scopedResult,
                Stmt.alignedList(parameterRefinements),
                returnRefinement);
    }

    private TypeDescriptor collectType() {
        return collectType(true);
    }

    /// Parses a type in a storing position. Anonymous existentials are permitted here and are
    /// marked as stored instead of becoming hidden parameters of an enclosing callable.
    private TypeDescriptor collectStoredType() {
        final var previous = allowStoredAnonymousTypeParameters;
        allowStoredAnonymousTypeParameters = true;
        try {
            return collectType();
        } finally {
            allowStoredAnonymousTypeParameters = previous;
        }
    }

    private TypeDescriptor collectType(final boolean allowUnaryFunctionArrow) {
        rejectMisplacedScopedMarker();
        final var isMutable = match(AMPERSAND);
        TypeDescriptor type;
        var scopedReceiverType = false;

        if (check(LEFT_BRACE)) {
            if (isMutable) {
                error(previous(), DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE, "An effect row cannot be mutable.");
            }
            return parseEffectRowType();
        }

        if (check(LESS)) {
            type = rank2FunctionType();
        } else if (match(LEFT_PAREN)) {
            final var previousStored = allowStoredAnonymousTypeParameters;
            allowStoredAnonymousTypeParameters = false;
            try {
                final var parameters = new ArrayList<TypeDescriptor>();
                final var scopedParameters = new ArrayList<Boolean>();
                final var parameterModes = new ArrayList<ParameterMode>();
                final var borrowOnceParameters = new ArrayList<Boolean>();
                if (!check(RIGHT_PAREN)) {
                    do {
                        final var markers = matchBindingMarkers();
                        final var scoped = markers.scoped();
                        final var once = markers.once();
                        scopedParameters.add(scoped);
                        parameterModes.add(parameterMode(markers));
                        borrowOnceParameters.add(borrowOnce(markers));
                        parameters.add(collectType());
                        if (scoped) validateScopedType(parameters.getLast(), previous(), false);
                        if (once && !markers.borrow()) validateAffineType(parameters.getLast(), previous());
                    } while (match(COMMA));
                }
                consume(RIGHT_PAREN, "Expect ')' after lambda parameter types.");
                if (match(ARROW)) {
                    final var resultMarkers = matchResultBindingMarkers();
                    final var scopedResult = resultMarkers.scoped();
                    final var onceResult = resultMarkers.once();
                    final var returnType = collectType();
                    final var raisedEffects = parseRaisedEffects();
                    if (scopedResult) validateScopedType(returnType, previous(), false);
                    if (onceResult) validateAffineType(returnType, previous());
                    type = TypeDescriptor.functionWithEffectsOf("", returnType, parameters, List.of(), raisedEffects)
                            .withScopedSignature(scopedParameters, false, scopedResult)
                            .withAffinitySignature(
                                    parameterModes.stream()
                                            .map(mode -> mode == ParameterMode.ONCE)
                                            .toList(),
                                    false,
                                    onceResult,
                                    false)
                            .withParameterModes(parameterModes, borrowOnceParameters);
                } else if (parameters.size() == 1 && !(check(DOT) && checkNext(LEFT_PAREN))) {
                    if (scopedParameters.getFirst() || parameterModes.getFirst() != ParameterMode.ORDINARY) {
                        error(
                                previous(),
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "A scoped, 'once', or 'borrow' parameter is only valid in a function type.");
                    }
                    type = parameters.getFirst();
                } else if (parameters.size() == 1) {
                    // `(scoped &File).() -> T`: the parenthesized type is the receiver of a
                    // receiver function type, so the scoped marker applies to the receiver.
                    scopedReceiverType = scopedParameters.getFirst();
                    if (parameterModes.getFirst() != ParameterMode.ORDINARY) {
                        error(
                                previous(),
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "A 'once' or 'borrow' receiver type is not supported in this version; "
                                        + "declare a method instead.");
                    }
                    type = parameters.getFirst();
                } else {
                    error(previous(), DiagnosticCatalog.EXPECTED_SYNTAX, "Expect '->' after function parameter types.");
                    type = TypeDescriptor.ofInfer();
                }
            } finally {
                allowStoredAnonymousTypeParameters = previousStored;
            }
        } else {
            final var firstTypeName = consume(IDENTIFIER, "Expect bind name.");
            final var qualifiedTypeName = unresolvedTypeToken(firstTypeName);
            final var isSelf = qualifiedTypeName.lexeme().equals("Self");
            final var isOuterSelf = qualifiedTypeName.lexeme().endsWith(".Self");

            var isGeneric = false;
            List<TypeDescriptor> inner = null;
            List<TypeArgumentQualifiers> innerQualifiers = List.of();
            List<List<WitnessReference>> innerWitnesses = List.of();
            while (match(LESS)) {
                isGeneric = true;
                inner = collectTypeArguments(true, true);
                innerQualifiers = lastTypeArgumentQualifiers;
                innerWitnesses = lastTypeArgumentWitnesses;
                consume(GREATER, "Expect '>' after type.");
            }
            final var hasWitnesses = innerWitnesses.stream().anyMatch(position -> !position.isEmpty());

            if (isOuterSelf) {
                error(
                        firstTypeName,
                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                        "Outer-type qualification such as 'Outer.Self' is not supported; 'Self' names "
                                + "the nearest enclosing class body.");
            }
            if (isSelf) {
                type = activeSelfType;
                if (type == null) {
                    error(
                            firstTypeName,
                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                            "'Self' is available only inside a class body; extensions and top-level "
                                    + "declarations must name the receiver type explicitly.");
                }
                if (parsingTypeParameterBound) {
                    error(
                            firstTypeName,
                            DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                            "'Self' cannot be used as a type-parameter bound.");
                }
                if (isGeneric) {
                    error(
                            firstTypeName,
                            DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                            "'Self' already names the enclosing class applied to its type parameters "
                                    + "and cannot take type arguments.");
                }
                if (type == null) type = TypeDescriptor.ofName("Self");
            } else {
                type = qualifiedTypeName.lexeme().indexOf('.') < 0
                        ? activeTypeParameters.get(qualifiedTypeName.lexeme())
                        : null;
                if (type == null) type = TypeDescriptor.of(qualifiedTypeName.lexeme());
            }
            if (isGeneric && !isSelf) {
                if (type instanceof TypeParameterDescriptor parameter && parameter.isHigherKinded()) {
                    if (inner.size() != 1) {
                        error(
                                firstTypeName,
                                DiagnosticCatalog.ARGUMENT_OR_PARAMETER_COUNT_MISMATCH,
                                "A higher-kinded type parameter takes exactly one type argument.");
                    }
                    if (hasWitnesses) {
                        error(
                                firstTypeName,
                                DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                                "A higher-kinded type application cannot carry a witness index.");
                    }
                    rejectQualifiedArgumentsNoContainer(firstTypeName, innerQualifiers);
                    type = new AppliedConstructorDescriptor(parameter, inner.getFirst());
                } else if (type instanceof NominalDescriptor nominal && inner.contains(TypeDescriptor.ofInfer())) {
                    if (hasWitnesses) {
                        error(
                                firstTypeName,
                                DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                                "A type constructor cannot carry a witness index.");
                    }
                    rejectQualifiedArgumentsNoContainer(firstTypeName, innerQualifiers);
                    type = new TypeConstructorDescriptor(nominal, inner);
                } else if (type.name().equals("Array")) {
                    if (hasWitnesses) {
                        error(
                                firstTypeName,
                                DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                                "An Array type argument cannot carry a witness index.");
                    }
                    if (inner.size() != 1)
                        error(
                                firstTypeName,
                                DiagnosticCatalog.INVALID_ARRAY_TYPE_OR_LITERAL,
                                "Array expects one element type.");
                    for (final var qualifier : innerQualifiers) {
                        if (!qualifier.scoped() && !qualifier.once()) continue;
                        error(
                                firstTypeName,
                                DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                                qualifier.scoped()
                                        ? "A scoped array is not supported in this version; indexing "
                                                + "would expose the scoped value. Use a scoped concrete "
                                                + "class or an admitted container."
                                        : "An affine array is not supported; its elements could be "
                                                + "extracted more than once.");
                    }
                    type = TypeDescriptor.arrayOf(inner.getFirst());
                } else if (type instanceof NominalDescriptor nominal) {
                    var scopedContainer = false;
                    var onceContainer = false;
                    var qualifiedCount = 0;
                    final var scopedPositions = new java.util.ArrayList<Boolean>();
                    final var oncePositions = new java.util.ArrayList<Boolean>();
                    for (final var qualifier : innerQualifiers) {
                        final var isScoped = qualifier.scoped();
                        final var isOnce = qualifier.once();
                        if (isScoped) qualifiedCount++;
                        if (isOnce) qualifiedCount++;
                        scopedContainer |= isScoped;
                        onceContainer |= isOnce;
                        scopedPositions.add(isScoped);
                        oncePositions.add(isOnce);
                    }
                    // ZEP-0237: a declared multi-parameter container carries one qualifier per
                    // position. A single-argument application still carries exactly one.
                    if (qualifiedCount > 1 && inner.size() < 2) {
                        error(
                                firstTypeName,
                                DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                                "Only one type argument can be qualified; an admitted container "
                                        + "carries one element qualifier.");
                    }
                    type = new com.maruseron.zeron.domain.GenericDescriptor(
                            nominal,
                            inner,
                            scopedContainer,
                            onceContainer,
                            scopedPositions,
                            oncePositions,
                            innerWitnesses);
                } else {
                    error(
                            firstTypeName,
                            DiagnosticCatalog.INVALID_GENERIC_DECLARATION,
                            "Only nominal types can have type arguments.");
                }
            } else if (type.name().equals("Array")) {
                error(
                        firstTypeName,
                        DiagnosticCatalog.INVALID_ARRAY_TYPE_OR_LITERAL,
                        "Array requires an element type.");
            }
        }

        if (check(DOT) && checkNext(LEFT_PAREN)) {
            if (isMutable) type = new ReferenceDescriptor(type);
            advance();
            advance();
            final var previousStored = allowStoredAnonymousTypeParameters;
            allowStoredAnonymousTypeParameters = false;
            try {
                final var parameters = new ArrayList<TypeDescriptor>();
                final var scopedParameters = new ArrayList<Boolean>();
                final var parameterModes = new ArrayList<ParameterMode>();
                final var borrowOnceParameters = new ArrayList<Boolean>();
                if (!check(RIGHT_PAREN)) {
                    do {
                        final var markers = matchBindingMarkers();
                        scopedParameters.add(markers.scoped());
                        parameterModes.add(parameterMode(markers));
                        borrowOnceParameters.add(borrowOnce(markers));
                        parameters.add(collectType());
                        if (markers.scoped()) validateScopedType(parameters.getLast(), previous(), false);
                        if (markers.once() && !markers.borrow()) validateAffineType(parameters.getLast(), previous());
                    } while (match(COMMA));
                }
                consume(RIGHT_PAREN, "Expect ')' after receiver function parameter types.");
                consume(ARROW, "Expect '->' after receiver function parameter types.");
                final var returnType = collectType();
                final var receiverFunction = TypeDescriptor.receiverFunctionOf(
                        "", type, returnType, parameters, List.of(), parseRaisedEffects());
                return receiverFunction
                        .withScopedSignature(scopedParameters, scopedReceiverType, false)
                        .withAffinitySignature(
                                parameterModes.stream()
                                        .map(mode -> mode == ParameterMode.ONCE)
                                        .toList(),
                                false,
                                false,
                                false)
                        .withParameterModes(parameterModes, borrowOnceParameters);
            } finally {
                allowStoredAnonymousTypeParameters = previousStored;
            }
        }

        if (match(TILDE)) {
            consume(GREATER, "Expect '>' after '~' in a handler type.");
            final var handledEffects = parseEffectTypeSet();
            final var raisedEffects = match(PERFORMS) ? parseEffectTypeSet() : List.<TypeDescriptor>of();
            type = TypeDescriptor.handlerOf(type, handledEffects, raisedEffects);
        }

        if (isMutable) type = new ReferenceDescriptor(type);
        if (match(HUH)) type = type.toNullable();
        if (allowUnaryFunctionArrow && match(ARROW)) {
            final var previousStored = allowStoredAnonymousTypeParameters;
            allowStoredAnonymousTypeParameters = false;
            try {
                type = TypeDescriptor.functionOf("", collectType(), type);
            } finally {
                allowStoredAnonymousTypeParameters = previousStored;
            }
        }

        return type;
    }

    /// Parses the leading binder list of a polymorphic function type, for example
    /// {@code <T: Display> (T) -> String}.
    private TypeDescriptor rank2FunctionType() {
        final var binders = typeParameterDeclaration(peek(), true, true);
        final var enclosingTypeParameters = activeTypeParameters;
        activeTypeParameters = new LinkedHashMap<>(enclosingTypeParameters);
        activeTypeParameters.putAll(binders);
        try {
            if (!match(LEFT_PAREN)) {
                throw error(
                        peek(),
                        DiagnosticCatalog.EXPECTED_SYNTAX,
                        "Expect '(' after polymorphic function type parameters.");
            }
            final var previousStored = allowStoredAnonymousTypeParameters;
            allowStoredAnonymousTypeParameters = false;
            try {
                final var parameters = new ArrayList<TypeDescriptor>();
                final var scopedParameters = new ArrayList<Boolean>();
                if (!check(RIGHT_PAREN)) {
                    do {
                        final var scoped = matchSoftKeyword("scoped");
                        scopedParameters.add(scoped);
                        parameters.add(collectType());
                        if (scoped) validateScopedType(parameters.getLast(), previous(), false);
                    } while (match(COMMA));
                }
                consume(RIGHT_PAREN, "Expect ')' after polymorphic function parameter types.");
                consume(ARROW, "Expect '->' after polymorphic function parameter types.");
                final var returnType = collectType();
                return TypeDescriptor.functionWithEffectsOf(
                                "", returnType, parameters, List.copyOf(binders.values()), parseRaisedEffects())
                        .withScopedSignature(scopedParameters, false, false);
            } finally {
                allowStoredAnonymousTypeParameters = previousStored;
            }
        } finally {
            activeTypeParameters = enclosingTypeParameters;
        }
    }

    private List<TypeDescriptor> parseEffectTypeSet() {
        consume(LEFT_BRACE, "Expect '{' before handler effect types.");
        final var effects = new ArrayList<TypeDescriptor>();
        if (!check(RIGHT_BRACE)) {
            do {
                effects.add(collectType());
            } while (match(COMMA));
        }
        consume(RIGHT_BRACE, "Expect '}' after handler effect types.");
        return List.copyOf(effects);
    }

    private EffectRowDescriptor parseEffectRowType() {
        consume(LEFT_BRACE, "Expect '{' before an effect row.");
        final var effects = new ArrayList<TypeDescriptor>();
        final var variables = new ArrayList<TypeParameterDescriptor>();
        if (!check(RIGHT_BRACE)) {
            do {
                final var member = collectType();
                if (member instanceof TypeParameterDescriptor parameter && parameter.isEffectRowKind()) {
                    if (!variables.isEmpty()) {
                        error(
                                previous(),
                                DiagnosticCatalog.INVALID_EFFECT_DECLARATION,
                                "An effect row may contain at most one row variable.");
                    }
                    variables.add(parameter);
                } else if (member instanceof EffectRowDescriptor row) {
                    effects.addAll(row.effects());
                    variables.addAll(row.variables());
                } else {
                    effects.add(member);
                }
            } while (match(COMMA));
        }
        consume(RIGHT_BRACE, "Expect '}' after an effect row.");
        if (variables.size() > 1) {
            error(
                    previous(),
                    DiagnosticCatalog.INVALID_EFFECT_DECLARATION,
                    "An effect row may contain at most one row variable.");
        }
        return new EffectRowDescriptor(effects, variables);
    }

    private List<TypeDescriptor> collectTypeArguments() {
        return collectTypeArguments(false, false);
    }

    private List<TypeDescriptor> collectTypeArguments(final boolean allowProjections) {
        return collectTypeArguments(allowProjections, false);
    }

    private List<TypeDescriptor> collectTypeArguments(final boolean allowProjections, final boolean allowQualifiers) {
        final var previousScopedPosition = scopedTypePosition;
        // A host signature keeps its boundary inside nested type arguments, so a qualified
        // argument there is rejected rather than read as a container opt-in.
        scopedTypePosition = previousScopedPosition == ScopedTypePosition.HOST_SIGNATURE
                ? ScopedTypePosition.HOST_SIGNATURE
                : ScopedTypePosition.TYPE_ARGUMENT;
        try {
            return collectTypeArgumentsInPosition(allowProjections, allowQualifiers);
        } finally {
            scopedTypePosition = previousScopedPosition;
        }
    }

    /// The qualifier flags of the most recent type-argument list. ZEP-0202 normalizes
    /// `Box<scoped T>` to the container-level form, so the enclosing generic application reads these
    /// flags immediately after parsing its argument list and never sees an argument-level qualifier.
    private record TypeArgumentQualifiers(boolean scoped, boolean once) {
        static final TypeArgumentQualifiers NONE = new TypeArgumentQualifiers(false, false);
    }

    private List<TypeArgumentQualifiers> lastTypeArgumentQualifiers = List.of();
    private List<List<WitnessReference>> lastTypeArgumentWitnesses = List.of();

    private List<TypeDescriptor> collectTypeArgumentsInPosition(
            final boolean allowProjections, final boolean allowQualifiers) {
        final var typeArgs = new ArrayList<TypeDescriptor>();
        final var qualifiers = new ArrayList<TypeArgumentQualifiers>();
        final var witnessLists = new ArrayList<List<WitnessReference>>();
        do {
            var argumentScoped = false;
            var argumentOnce = false;
            if (allowQualifiers && matchSoftKeyword("scoped")) {
                if (scopedTypePosition == ScopedTypePosition.HOST_SIGNATURE) {
                    error(
                            previous(),
                            DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                            "A scoped type argument cannot appear in an external (host) signature.");
                } else {
                    argumentScoped = true;
                    argumentOnce = matchSoftKeyword("once");
                }
            } else if (allowQualifiers && matchSoftKeyword("once")) {
                if (scopedTypePosition == ScopedTypePosition.HOST_SIGNATURE) {
                    error(
                            previous(),
                            DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                            "A 'once' type argument cannot appear in an external (host) signature.");
                } else {
                    argumentOnce = true;
                    if (matchSoftKeyword("scoped")) {
                        error(
                                previous(),
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "The canonical order is 'scoped once'.");
                    }
                }
            }
            qualifiers.add(new TypeArgumentQualifiers(argumentScoped, argumentOnce));
            if (match(LET)) {
                final var keyword = previous();
                if (pendingOpeningTypeParameters == null) {
                    throw error(
                            keyword,
                            DiagnosticCatalog.INVALID_OPENING_PATTERN,
                            "An opening binder is allowed only in a direct if or while type-test pattern.");
                }
                final var name = consume(IDENTIFIER, "Expect a type name after 'let' in an opening pattern.");
                if (match(COLON)) {
                    throw error(
                            previous(),
                            DiagnosticCatalog.INVALID_OPENING_PATTERN,
                            "An opening binder cannot declare bounds or markers; the source type carries them.");
                }
                if (activeTypeParameters.containsKey(name.lexeme())
                        || pendingOpeningTypeParameters.stream()
                                .anyMatch(parameter -> parameter.name().equals(name.lexeme()))) {
                    throw error(
                            name,
                            DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                            "An opening binder cannot shadow another type parameter or repeat in one pattern.");
                }
                final var parameter = new TypeParameterDescriptor(scopeIds.nextTypeParameterScopeId(), name.lexeme());
                parameter.markOpeningBinder();
                pendingOpeningTypeParameters.add(parameter);
                typeArgs.add(parameter);
                qualifiers.set(qualifiers.size() - 1, TypeArgumentQualifiers.NONE);
                continue;
            }
            if (match(STAR)) {
                if (!allowProjections) {
                    throw error(
                            previous(),
                            DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                            "A star projection is not allowed in this type-argument position.");
                }
                typeArgs.add(new TypeProjectionDescriptor(
                        TypeProjectionDescriptor.Kind.OUT,
                        TypeDescriptor.ofAny().toNullable()));
                qualifiers.set(qualifiers.size() - 1, TypeArgumentQualifiers.NONE);
                continue;
            }
            if (check(IDENTIFIER)
                    && peek().lexeme().equals("reified")
                    && current + 1 < tokens.size()
                    && tokens.get(current + 1).type() == IDENTIFIER
                    && tokens.get(current + 1).lexeme().equals("_")) {
                final var leading = advance();
                advance();
                consume(COLON, "Expect ':' after 'reified _'.");
                typeArgs.add(anonymousExistential(leading, true));
                qualifiers.set(qualifiers.size() - 1, TypeArgumentQualifiers.NONE);
                continue;
            }
            if (check(IDENTIFIER)
                    && peek().lexeme().equals("reified")
                    && current + 1 < tokens.size()
                    && tokens.get(current + 1).type() == COLON) {
                final var leading = advance();
                consume(COLON, "Expect ':' after 'reified'.");
                error(
                        leading,
                        DiagnosticCatalog.INVALID_REIFIED_TYPE_USE,
                        "'reified' is a leading capability; write 'reified _:'.");
                typeArgs.add(anonymousExistential(leading, true));
                qualifiers.set(qualifiers.size() - 1, TypeArgumentQualifiers.NONE);
                continue;
            }
            if (match(COLON)) {
                typeArgs.add(anonymousExistential(previous(), false));
                qualifiers.set(qualifiers.size() - 1, TypeArgumentQualifiers.NONE);
                continue;
            }
            final TypeProjectionDescriptor.Kind projectionKind;
            if (allowProjections && match(IN)) {
                projectionKind = TypeProjectionDescriptor.Kind.IN;
            } else if (allowProjections && check(IDENTIFIER) && peek().lexeme().equals("out")) {
                advance();
                projectionKind = TypeProjectionDescriptor.Kind.OUT;
            } else {
                projectionKind = null;
            }
            final TypeDescriptor argument;
            if (check(IDENTIFIER) && peek().lexeme().equals("_")) {
                advance();
                argument = TypeDescriptor.ofInfer();
            } else {
                argument = collectType();
            }
            if (argumentScoped || argumentOnce) {
                if (projectionKind != null) {
                    error(
                            previous(),
                            DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                            "A projection cannot be qualified; write the qualifier on the element "
                                    + "type of an admitted container.");
                }
                if (argument instanceof TypeParameterDescriptor parameter
                        && (parameter.isEffectKind() || parameter.isEffectRowKind())) {
                    error(
                            previous(),
                            DiagnosticCatalog.INVALID_SCOPED_VALUE_USE,
                            "An effect type argument cannot be scoped or affine.");
                }
            }
            final var witnessRefs = new ArrayList<WitnessReference>();
            while (matchSoftKeyword("with")) {
                final var withToken = previous();
                if (argument instanceof InferDescriptor || projectionKind != null) {
                    throw error(
                            withToken,
                            DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                            "A wildcard type argument cannot carry a witness.");
                }
                witnessRefs.add(parseWitnessReference(withToken));
            }
            witnessLists.add(List.copyOf(witnessRefs));
            typeArgs.add(projectionKind == null ? argument : new TypeProjectionDescriptor(projectionKind, argument));
        } while (match(COMMA));
        lastTypeArgumentQualifiers = List.copyOf(qualifiers);
        lastTypeArgumentWitnesses = List.copyOf(witnessLists);
        return typeArgs;
    }

    private WitnessReference parseWitnessReference(final Token withToken) {
        final var start = consume(IDENTIFIER, "Expect a witness reference after 'with'.");
        final var name = new StringBuilder(start.lexeme());
        while (match(DOT)) {
            final var part = consume(IDENTIFIER, "Expect a witness name after '.'.");
            name.append('.').append(part.lexeme());
        }
        if (check(COLON)) {
            throw error(
                    peek(),
                    DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                    "A witness reference in a type does not repeat a contract; declare the contract on the binder.");
        }
        final var raw = name.toString();
        if (raw.equals("canonical")) {
            throw error(
                    start,
                    DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                    "The canonical index is written by omitting the witness or forwarding a canonical-bound binder.");
        }
        if (raw.indexOf('.') < 0) {
            for (final var parameter : activeTypeParameters.values()) {
                final var binders = parameter.witnessBinders();
                for (int index = 0; index < binders.size(); index++) {
                    final var binder = binders.get(index);
                    if (binder.name().equals(raw)) {
                        return WitnessReference.boundVariable(parameter, index, raw, binder.contract(), parameter);
                    }
                }
            }
        }
        return WitnessReference.named(raw);
    }

    private TypeParameterDescriptor anonymousExistential(final Token where, final boolean leadingReified) {
        if (pendingAnonymousTypeParameters == null && !allowStoredAnonymousTypeParameters) {
            throw error(
                    where,
                    DiagnosticCatalog.INVALID_OPENING_PATTERN,
                    "An anonymous existential is allowed only in a parameter type or a stored "
                            + "field, property, or local type.");
        }
        final var storing = pendingAnonymousTypeParameters == null;
        final var markers = new AdmissibilityMarkers();
        markers.reified = leadingReified;
        final var bounds = new ArrayList<TypeDescriptor>();
        final var canonicalFlags = new ArrayList<Boolean>();
        final var previousSink = pendingAnonymousTypeParameters;
        pendingAnonymousTypeParameters = null;
        try {
            if (!isAdmitsClause() && !check(GREATER) && !check(COMMA)) {
                do {
                    final var canonicalToken = canonicalBoundQualifier();
                    final var legacyError = parseLegacyMarker(markers, "_", true);
                    if (legacyError != null) throw legacyError;
                    if (canonicalToken != null && isBoundListEnd()) {
                        throw error(
                                canonicalToken,
                                DiagnosticCatalog.INVALID_OPENING_PATTERN,
                                "Expected a contract bound after 'canonical'.");
                    }
                    bounds.add(collectType());
                    canonicalFlags.add(canonicalToken != null);
                } while (match(PLUS) && !isAdmitsClause());
            }
            parseAdmitsClause(markers, "_", false, DiagnosticCatalog.INVALID_OPENING_PATTERN);
            if (markers.scoped || markers.once) {
                error(
                        where,
                        DiagnosticCatalog.INVALID_OPENING_PATTERN,
                        "'admits scoped' and 'admits once' are declared on a named type parameter; "
                                + "an anonymous existential cannot admit a qualified argument.");
                markers.scoped = false;
                markers.once = false;
            }
        } finally {
            pendingAnonymousTypeParameters = previousSink;
        }
        if (bounds.isEmpty()
                && !markers.nullable
                && !markers.mutable
                && !markers.reified
                && !markers.effectKind
                && !markers.effectRowKind) {
            throw error(
                    where,
                    DiagnosticCatalog.INVALID_OPENING_PATTERN,
                    "An anonymous existential requires a bound or marker.");
        }
        final var id = scopeIds.nextTypeParameterScopeId();
        final var parameter = new TypeParameterDescriptor(
                id,
                TypeParameterDescriptor.ANONYMOUS_EXISTENTIAL_PREFIX + id,
                bounds,
                false,
                TypeParameterDescriptor.Variance.INVARIANT,
                markers.nullable,
                markers.effectKind,
                markers.effectRowKind,
                markers.mutable,
                markers.reified);
        parameter.initializeCanonicalBounds(canonicalFlags);
        if (storing) {
            parameter.markStoredExistential();
        } else {
            previousSink.add(parameter);
        }
        return parameter;
    }

    private void validateAnonymousParameterType(final TypeDescriptor type, final Token where) {
        var outer = type;
        while (outer instanceof NullableDescriptor nullable) outer = nullable.baseType();
        while (outer instanceof ReferenceDescriptor reference) outer = reference.baseType();
        if (outer instanceof GenericDescriptor generic) {
            for (final var argument : generic.typeParameters()) {
                if (argument instanceof TypeParameterDescriptor parameter && parameter.isAnonymousExistential())
                    continue;
                if (containsAnonymousExistential(argument)) {
                    throw error(
                            where,
                            DiagnosticCatalog.INVALID_OPENING_PATTERN,
                            "An anonymous existential must be a direct type argument of the "
                                    + "parameter's outermost applied type.");
                }
            }
            return;
        }
        if (containsAnonymousExistential(outer)) {
            throw error(
                    where,
                    DiagnosticCatalog.INVALID_OPENING_PATTERN,
                    "An anonymous existential must be a direct type argument of the "
                            + "parameter's outermost applied type.");
        }
    }

    private boolean containsAnonymousExistential(final TypeDescriptor type) {
        return switch (type) {
            case TypeParameterDescriptor parameter -> parameter.isAnonymousExistential();
            case NullableDescriptor nullable -> containsAnonymousExistential(nullable.baseType());
            case ReferenceDescriptor reference -> containsAnonymousExistential(reference.baseType());
            case ArrayDescriptor array -> containsAnonymousExistential(array.elementType());
            case GenericDescriptor generic ->
                generic.typeParameters().stream().anyMatch(this::containsAnonymousExistential);
            case TypeProjectionDescriptor projection -> containsAnonymousExistential(projection.bound());
            case FunctionDescriptor function ->
                function.parameters().stream().anyMatch(this::containsAnonymousExistential)
                        || containsAnonymousExistential(function.returnType())
                        || (function.receiverType() != null && containsAnonymousExistential(function.receiverType()));
            default -> false;
        };
    }

    private List<TypeDescriptor> parseRaisedEffects() {
        if (check(IDENTIFIER) && peek().lexeme().equals("raises")) {
            final var keyword = advance();
            error(keyword, DiagnosticCatalog.EXPECTED_SYNTAX, "'raises' was removed; use 'performs'.");
        } else if (!match(PERFORMS)) {
            return List.of();
        }
        final var effects = new ArrayList<TypeDescriptor>();
        do {
            effects.add(collectType());
        } while (match(COMMA));
        return List.copyOf(effects);
    }

    private List<Stmt.ExternalExceptionMapping> parseExternalExceptionMappings() {
        if (!match(THROWS)) return List.of();
        final var mappings = new ArrayList<Stmt.ExternalExceptionMapping>();
        do {
            final var javaExceptionType = collectType(false);
            consume(ARROW, "Expect '->' between Java exception type and Zeron effect constructor.");
            final var effectType = collectType();
            consume(COLON_COLON, "Expect '::' before effect constructor name.");
            final var constructorName = consume(IDENTIFIER, "Expect effect constructor name.");
            mappings.add(new Stmt.ExternalExceptionMapping(javaExceptionType, effectType, constructorName));
        } while (match(COMMA));
        return List.copyOf(mappings);
    }

    private String parseQualifiedName(final String message) {
        final var name = new StringBuilder(consume(IDENTIFIER, message).lexeme());
        while (match(DOT))
            name.append('.')
                    .append(consume(IDENTIFIER, "Expect name after '.'.").lexeme());
        return name.toString();
    }

    private Token qualifyDeclaredType(final Token token) {
        return withLexeme(token, packageName.isEmpty() ? token.lexeme() : packageName + "." + token.lexeme());
    }

    private Token unresolvedTypeToken(final Token token) {
        final var name = new StringBuilder(token.lexeme());
        while (check(DOT) && !checkNext(LEFT_PAREN) && !isNamedPatternSuffix()) {
            advance();
            name.append('.')
                    .append(consume(IDENTIFIER, "Expect name after '.'.").lexeme());
        }
        return withLexeme(token, name.toString());
    }

    private boolean isNamedPatternSuffix() {
        return stopQualifiedTypeAtNamedPattern
                && current + 2 < tokens.size()
                && tokens.get(current + 1).type() == IDENTIFIER
                && (tokens.get(current + 2).type() == LEFT_PAREN
                        || tokens.get(current + 2).type() == LESS
                                && current + 3 < tokens.size()
                                && tokens.get(current + 3).type() == LET);
    }

    private Token withLexeme(final Token token, final String lexeme) {
        return new Token(token.type(), lexeme, token.literal(), token.span());
    }

    private Stmt statement() {
        if (match(BREAK)) return new Stmt.Break(break_());
        if (match(CONTINUE)) return new Stmt.Continue(continue_());
        if (match(RETURN)) {
            final var location = check(SEMICOLON) ? previous() : peek();
            return new Stmt.Return(return_(), location);
        }
        if (match(FOR)) return forStatement();
        if (match(USING)) return usingStatement(previous());
        if (match(IF)) return ifStatement();
        if (match(LOOP, WHILE, UNTIL)) return unboundLoopStatement();
        if (match(LEFT_BRACE)) return new Stmt.Block(block());

        return expressionStatement();
    }

    private List<Token> witnessProviderReferences() {
        consume(LEFT_PAREN, "Expect '(' before witness providers.");
        final var providers = new ArrayList<Token>();
        do {
            final var start = consume(IDENTIFIER, "Expect a witness provider name.");
            final var name = new StringBuilder(start.lexeme());
            while (match(DOT)) {
                final var part = consume(IDENTIFIER, "Expect a name after '.'.");
                name.append('.').append(part.lexeme());
            }
            providers.add(new Token(IDENTIFIER, name.toString(), null, start.span()));
        } while (match(COMMA));
        consume(RIGHT_PAREN, "Expect ')' after witness providers.");
        return List.copyOf(providers);
    }

    private Stmt usingStatement(final Token keyword) {
        if (match(WITNESS)) {
            final var providers = witnessProviderReferences();
            consume(LEFT_BRACE, "Expect '{' before witness selection body.");
            return new Stmt.WitnessSelection(keyword, providers, new Stmt.Block(block()));
        }
        consume(LEFT_PAREN, "Expect '(' after 'using'.");
        final var resources = new ArrayList<Stmt.UsingResource>();
        do {
            consume(LET, "Expect 'let' before each resource binding.");
            final var name = consume(IDENTIFIER, "Expect resource binding name.");
            TypeDescriptor type = TypeDescriptor.ofInfer();
            if (match(COLON)) type = collectStoredType();
            consume(EQUAL, "Expect '=' before resource initializer.");
            resources.add(new Stmt.UsingResource(new Stmt.Var(name, type, expression(), BindingMutability.IMMUTABLE)));
        } while (match(COMMA));
        consume(RIGHT_PAREN, "Expect ')' after resource bindings.");
        consume(LEFT_BRACE, "Expect '{' before using body.");
        return new Stmt.Using(keyword, resources, block());
    }

    private Token break_() {
        if (loopMarker == null)
            error(previous(), DiagnosticCatalog.CONTROL_STATEMENT_OUTSIDE_CONTEXT, "Can only break inside of a loop.");

        consume(SEMICOLON, "Expect ';' after break.");
        return previous();
    }

    private Token continue_() {
        if (loopMarker == null)
            error(
                    previous(),
                    DiagnosticCatalog.CONTROL_STATEMENT_OUTSIDE_CONTEXT,
                    "Can only continue inside of a loop.");

        consume(SEMICOLON, "Expect ';' after continue.");
        return previous();
    }

    private Expr return_() {
        if (parsingDataClassInitializer)
            error(
                    previous(),
                    DiagnosticCatalog.CONTROL_STATEMENT_OUTSIDE_CONTEXT,
                    "Cannot return from a data-class initializer block.");
        else if (levelMarker == null)
            error(
                    previous(),
                    DiagnosticCatalog.CONTROL_STATEMENT_OUTSIDE_CONTEXT,
                    "Can only return inside of a function.");

        final var expr = check(SEMICOLON) ? null : expression();
        consume(SEMICOLON, "Expect ';' after return.");
        return expr;
    }

    private Stmt.Return expressionReturn() {
        final var location = peek();
        return new Stmt.Return(expression(), location);
    }

    private Stmt forStatement() {
        // wrap into loop level
        this.loopMarker = new LoopMarker(loopMarker);
        consume(LEFT_PAREN, "Expect '(' after 'for'.");

        consume(LET, "Expect iteration bind after '('");
        final var iterationBind = consume(IDENTIFIER, "Expect bind name after 'let'.");
        final var in = consume(IN, "Expect 'in' after iteration bind.");
        final var expression = expression();
        consume(RIGHT_PAREN, "Expect ')' after iterable expression.");

        final var body = statement();

        // unwrap into enclosing
        this.loopMarker = loopMarker.enclosing();
        return new Stmt.For(iterationBind, in, expression, body);
    }

    private Stmt ifStatement() {
        final var paren = consume(LEFT_PAREN, "Expect '(' after 'if'.");
        final var condition = expression();
        consume(RIGHT_PAREN, "Expect ')' after if condition.");

        final var openingBinders = directOpeningBinders(condition);
        final var enclosingTypeParameters = activeTypeParameters;
        if (!openingBinders.isEmpty()) {
            activeTypeParameters = new LinkedHashMap<>(enclosingTypeParameters);
            for (final var binder : openingBinders) activeTypeParameters.put(binder.name(), binder);
        }
        final Stmt thenBranch;
        try {
            thenBranch = statement();
        } finally {
            activeTypeParameters = enclosingTypeParameters;
        }
        Stmt elseBranch = null;
        if (match(ELSE)) {
            elseBranch = statement();
        }

        return new Stmt.If(paren, condition, thenBranch, elseBranch);
    }

    private List<TypeParameterDescriptor> directOpeningBinders(final Expr expression) {
        var condition = expression;
        while (condition instanceof Expr.Grouping grouping) condition = grouping.expression;
        return condition instanceof Expr.TypeTest test ? test.openingBinders() : List.of();
    }

    private Stmt unboundLoopStatement() {
        // wrap into loop level
        this.loopMarker = new LoopMarker(loopMarker);
        final var keyword = previous();
        Expr condition = switch (keyword.type()) {
            // LOOP condition is always true
            case LOOP -> new Expr.Literal(true, TypeDescriptor.ofBoolean());
            case WHILE -> {
                consume(LEFT_PAREN, "Expect '(' after while.");
                final var res = expression();
                consume(RIGHT_PAREN, "Expect ')' after condition.");
                yield res;
            }
            case UNTIL -> {
                consume(LEFT_PAREN, "Expect '(' after until.");
                // UNTIL generates a synthetic negation for while.
                // It uses a fake NOT operator with "until" as lexeme
                final var res = new Expr.Unary(
                        new Token(NOT, previous().lexeme(), null, previous().span()),
                        expression(),
                        TypeDescriptor.ofInfer());
                consume(RIGHT_PAREN, "Expect ')' after condition.");
                yield res;
            }
            default -> throw new IllegalStateException("unreachable");
        };
        if (keyword.type() == WHILE
                && condition instanceof Expr.Literal literal
                && Boolean.TRUE.equals(literal.value)) {
            runDiagnostics.lint(Diagnostic.atToken(
                    DiagnosticCatalog.WHILE_TRUE_LOOP,
                    keyword,
                    keyword.span().sourcePath(),
                    "'while (true)' can be written as 'loop'."));
        }
        final var openingBinders = directOpeningBinders(condition);
        final var enclosingTypeParameters = activeTypeParameters;
        if (!openingBinders.isEmpty()) {
            activeTypeParameters = new LinkedHashMap<>(enclosingTypeParameters);
            for (final var binder : openingBinders) activeTypeParameters.put(binder.name(), binder);
        }
        final Stmt body;
        try {
            body = statement();
        } finally {
            activeTypeParameters = enclosingTypeParameters;
        }
        // unwrap into enclosing
        this.loopMarker = loopMarker.enclosing();
        return new Stmt.While(keyword, condition, body);
    }

    private Stmt expressionStatement() {
        final var expr = expression();
        consume(SEMICOLON, "Expect ';' after expression.");
        return new Stmt.Expression(expr);
    }

    private List<Stmt> block() {
        final var statements = new ArrayList<Stmt>();

        while (!check(RIGHT_BRACE) && !isAtEnd()) {
            final var statement = declaration();
            if (statement != null) statements.add(statement);
        }

        consume(RIGHT_BRACE, "Expect '}' after block.");
        return statements;
    }

    private Expr valueBlock(final Token openingBrace) {
        final var statements = new ArrayList<Stmt>();
        while (!check(RIGHT_BRACE) && !isAtEnd() && !isSoftKeyword("yield")) {
            final var statement = declaration();
            if (statement != null) statements.add(statement);
        }
        if (!isSoftKeyword("yield")) {
            throw error(peek(), DiagnosticCatalog.EXPECTED_SYNTAX, "A value block must end with a 'yield' clause.");
        }
        final var yieldKeyword = advance();
        final var value = expression();
        consume(SEMICOLON, "Expect ';' after the value block's yielded expression.");
        if (!check(RIGHT_BRACE)) {
            throw error(
                    peek(),
                    DiagnosticCatalog.EXPECTED_SYNTAX,
                    "A value block's 'yield' clause must be its final clause.");
        }
        consume(RIGHT_BRACE, "Expect '}' after the value block.");
        return new Expr.ValueBlock(openingBrace, statements, value, yieldKeyword);
    }

    private Expr expression() {
        final var start = assignment();
        if (match(DOT_DOT, DOT_DOT_LT)) {
            final var operator = previous();
            return intRange(start, operator, expression());
        }
        return start;
    }

    private static Expr intRange(final Expr start, final Token operator, final Expr end) {
        final var className = new Token(IDENTIFIER, "zeron.ranges.IntRange", null, operator.span());
        final var factoryName =
                new Token(IDENTIFIER, operator.type() == DOT_DOT_LT ? "halfOpen" : "closed", null, operator.span());
        final var receiver = new Expr.Variable(className, TypeDescriptor.ofInfer());
        return new Expr.MemberCall(
                receiver, factoryName, operator, List.of(start, end), List.of(), TypeDescriptor.ofInfer());
    }

    private Expr assignment() {
        var expr = coalesce();

        if (match(HUH_HUH_EQUAL)) {
            final var operator = previous();
            final var value = expression();
            if (expr instanceof Expr.Variable variable) {
                return new Expr.CoalesceAssignment(variable.name, value);
            }
            error(
                    operator,
                    DiagnosticCatalog.INVALID_ASSIGNMENT_FORM,
                    "'??=' can only assign to a mutable local variable.");
        }

        if (match(
                PLUS_EQUAL,
                MINUS_EQUAL,
                STAR_EQUAL,
                SLASH_EQUAL,
                PERCENT_EQUAL,
                AMPERSAND_EQUAL,
                PIPE_EQUAL,
                CARET_EQUAL,
                SHIFT_LEFT_EQUAL,
                SHIFT_RIGHT_EQUAL,
                UNSIGNED_SHIFT_RIGHT_EQUAL,
                EQUAL)) {
            final var operator = previous();
            final var value = expression();

            if (expr instanceof Expr.Property property) {
                if (operator.type() != EQUAL) {
                    return new Expr.PropertyCompoundAssignment(property, compoundOperator(operator), value);
                }
                return new Expr.PropertyAssignment(property, value, TypeDescriptor.ofInfer());
            }

            if (expr instanceof Expr.Index index) {
                if (operator.type() != EQUAL)
                    error(operator, DiagnosticCatalog.INVALID_ASSIGNMENT_FORM, "Indexed assignment only supports '='.");
                return new Expr.IndexAssignment(index.array, index.index, value, operator, TypeDescriptor.ofUnit());
            }

            // left assign_op right === left = left op right
            if (expr instanceof Expr.Variable variable) {
                final var name = variable.name;
                return switch (operator.type()) {
                    case EQUAL -> new Expr.Assignment(name, value, null);
                    case PLUS_EQUAL ->
                        new Expr.Assignment(
                                name,
                                new Expr.Binary(
                                        expr,
                                        // synthetic plus token from plus_equal
                                        new Token(PLUS, "+", null, operator.span()),
                                        value,
                                        TypeDescriptor.ofInfer()),
                                TypeDescriptor.ofInfer());
                    case MINUS_EQUAL ->
                        new Expr.Assignment(
                                name,
                                new Expr.Binary(
                                        expr,
                                        // synthetic minus token from minus_equal
                                        new Token(MINUS, "-", null, operator.span()),
                                        value,
                                        TypeDescriptor.ofInfer()),
                                TypeDescriptor.ofInfer());
                    case STAR_EQUAL ->
                        new Expr.Assignment(
                                name,
                                new Expr.Binary(
                                        expr,
                                        // synthetic star token from star_equal
                                        new Token(STAR, "*", null, operator.span()),
                                        value,
                                        TypeDescriptor.ofInfer()),
                                TypeDescriptor.ofInfer());
                    case SLASH_EQUAL ->
                        new Expr.Assignment(
                                name,
                                new Expr.Binary(
                                        expr,
                                        // synthetic slash token from slash_equal
                                        new Token(SLASH, "/", null, operator.span()),
                                        value,
                                        TypeDescriptor.ofInfer()),
                                TypeDescriptor.ofInfer());
                    case PERCENT_EQUAL -> compoundAssignment(name, expr, PERCENT, "%", value, operator);
                    case AMPERSAND_EQUAL -> compoundAssignment(name, expr, AMPERSAND, "&", value, operator);
                    case PIPE_EQUAL -> compoundAssignment(name, expr, PIPE, "|", value, operator);
                    case CARET_EQUAL -> compoundAssignment(name, expr, CARET, "^", value, operator);
                    case SHIFT_LEFT_EQUAL -> compoundAssignment(name, expr, SHIFT_LEFT, "<<", value, operator);
                    case SHIFT_RIGHT_EQUAL -> compoundAssignment(name, expr, SHIFT_RIGHT, ">>", value, operator);
                    case UNSIGNED_SHIFT_RIGHT_EQUAL ->
                        compoundAssignment(name, expr, UNSIGNED_SHIFT_RIGHT, ">>>", value, operator);
                    default -> throw new IllegalStateException("unreachable");
                };
            }

            error(operator, DiagnosticCatalog.INVALID_ASSIGNMENT_FORM, "Invalid assignment target.");
        }

        return expr;
    }

    private Token compoundOperator(final Token assignmentOperator) {
        final var operator = switch (assignmentOperator.type()) {
            case PLUS_EQUAL -> PLUS;
            case MINUS_EQUAL -> MINUS;
            case STAR_EQUAL -> STAR;
            case SLASH_EQUAL -> SLASH;
            case PERCENT_EQUAL -> PERCENT;
            case AMPERSAND_EQUAL -> AMPERSAND;
            case PIPE_EQUAL -> PIPE;
            case CARET_EQUAL -> CARET;
            case SHIFT_LEFT_EQUAL -> SHIFT_LEFT;
            case SHIFT_RIGHT_EQUAL -> SHIFT_RIGHT;
            case UNSIGNED_SHIFT_RIGHT_EQUAL -> UNSIGNED_SHIFT_RIGHT;
            default -> throw new IllegalArgumentException("Not a compound assignment operator.");
        };
        return new Token(
                operator,
                assignmentOperator
                        .lexeme()
                        .substring(0, assignmentOperator.lexeme().length() - 1),
                null,
                assignmentOperator.span());
    }

    /// Tracks whether the pipe stage currently being parsed mentions the `_` placeholder. A
    /// nested pipe saves and restores the flag, so its placeholders belong to its own stage.
    private boolean pipePlaceholderSeen;

    /// Suppresses trailing-lambda call syntax while parsing a return predicate, so a block
    /// function body after the predicate is never consumed as a lambda argument to the last
    /// predicate operand.
    private boolean suppressTrailingLambda;

    private Expr coalesce() {
        final var expr = pipeline();
        if (match(HUH_HUH)) {
            final var operator = previous();
            return new Expr.Coalesce(expr, operator, coalesce());
        }
        return expr;
    }

    private Expr pipeline() {
        var expr = or();
        while (match(PIPE_APPLY, PIPE_MAP, PIPE_FILTER, PIPE_BIND)) {
            final var operator = previous();
            final var enclosingPlaceholder = pipePlaceholderSeen;
            pipePlaceholderSeen = false;
            final Expr stage;
            final boolean placeholder;
            try {
                stage = or();
                placeholder = pipePlaceholderSeen;
            } finally {
                pipePlaceholderSeen = enclosingPlaceholder;
            }
            expr = new Expr.Pipe(operator, expr, stage, placeholder);
        }
        return expr;
    }

    private Expr compoundAssignment(
            final Token name,
            final Expr target,
            final TokenType operatorType,
            final String operatorLexeme,
            final Expr value,
            final Token assignmentOperator) {
        return new Expr.Assignment(
                name,
                new Expr.Binary(
                        target,
                        new Token(operatorType, operatorLexeme, null, assignmentOperator.span()),
                        value,
                        TypeDescriptor.ofInfer()),
                TypeDescriptor.ofInfer());
    }

    private Expr or() {
        var expr = and();

        while (match(OR)) {
            final var operator = previous();
            final var right = and();
            expr = new Expr.Logical(expr, operator, right);
        }

        return expr;
    }

    private Expr and() {
        var expr = bitwiseOr();

        while (match(AND)) {
            final var operator = previous();
            final var right = bitwiseOr();
            expr = new Expr.Logical(expr, operator, right);
        }

        return expr;
    }

    private Expr bitwiseOr() {
        var expr = bitwiseXor();
        while (match(PIPE)) {
            final var operator = previous();
            expr = new Expr.Binary(expr, operator, bitwiseXor(), TypeDescriptor.ofInfer());
        }
        return expr;
    }

    private Expr bitwiseXor() {
        var expr = bitwiseAnd();
        while (match(CARET)) {
            final var operator = previous();
            expr = new Expr.Binary(expr, operator, bitwiseAnd(), TypeDescriptor.ofInfer());
        }
        return expr;
    }

    private Expr bitwiseAnd() {
        var expr = equality();
        while (match(AMPERSAND)) {
            final var operator = previous();
            expr = new Expr.Binary(expr, operator, equality(), TypeDescriptor.ofInfer());
        }
        return expr;
    }

    private Expr equality() {
        var expr = typeTest();

        while (match(BANG_EQUAL, EQUAL_EQUAL, EQUAL_EQUAL_EQUAL)) {
            final var operator = previous();
            final var right = typeTest();
            expr = new Expr.Binary(expr, operator, right, TypeDescriptor.ofBoolean());
        }

        return expr;
    }

    private Expr typeTest() {
        final var value = comparison();
        if (match(IS)) {
            final var operator = previous();
            final var negation = match(NOT) ? previous() : null;
            final Expr.TypeTest test;
            if (match(NULL)) {
                test = new Expr.TypeTest(value, operator);
            } else {
                final var previousOpeningParameters = pendingOpeningTypeParameters;
                final var openingParameters = new ArrayList<TypeParameterDescriptor>();
                pendingOpeningTypeParameters = openingParameters;
                final TypeDescriptor targetType;
                try {
                    targetType = collectType();
                } finally {
                    pendingOpeningTypeParameters = previousOpeningParameters;
                }
                test = new Expr.TypeTest(value, operator, targetType, openingParameters);
            }
            return negation == null ? test : new Expr.Unary(negation, test, TypeDescriptor.ofBoolean());
        }
        if (matchSoftKeyword("matches")) {
            final var operator = previous();
            return new Expr.SumCaseTest(value, operator, matchPattern(true));
        }
        return value;
    }

    private Expr comparison() {
        var expr = shift();

        while (match(GREATER, GREATER_EQUAL, LESS, LESS_EQUAL)) {
            final var operator = previous();
            final var right = shift();
            expr = new Expr.Binary(expr, operator, right, TypeDescriptor.ofBoolean());
        }

        return expr;
    }

    private Expr shift() {
        var expr = term();
        while (check(SHIFT_LEFT) || check(GREATER) && checkNext(GREATER)) {
            final Token operator;
            if (match(SHIFT_LEFT)) {
                operator = previous();
            } else {
                final var first = advance();
                advance();
                if (match(GREATER)) {
                    operator = new Token(UNSIGNED_SHIFT_RIGHT, ">>>", null, first.span());
                } else {
                    operator = new Token(SHIFT_RIGHT, ">>", null, first.span());
                }
            }
            expr = new Expr.Binary(expr, operator, term(), TypeDescriptor.ofInfer());
        }
        return expr;
    }

    private Expr term() {
        var expr = factor();

        while (match(MINUS, PLUS)) {
            final var operator = previous();
            final var right = factor();
            expr = new Expr.Binary(expr, operator, right, TypeDescriptor.ofInfer());
        }

        return expr;
    }

    private Expr factor() {
        var expr = unary();

        while (match(SLASH, STAR, PERCENT)) {
            final var operator = previous();
            final var right = unary();
            expr = new Expr.Binary(expr, operator, right, TypeDescriptor.ofInfer());
        }

        return expr;
    }

    private Expr unary() {
        if (match(UNSAFE)) {
            final var keyword = previous();
            return new Expr.Unsafe(keyword, unary());
        }
        if (check(IDENTIFIER)
                && peek().lexeme().equals("raise")
                && current + 1 < tokens.size()
                && switch (tokens.get(current + 1).type()) {
                    case IDENTIFIER, THIS -> true;
                    default -> false;
                }) {
            final var keyword = advance();
            error(keyword, DiagnosticCatalog.EXPECTED_SYNTAX, "'raise' was removed; use 'perform'.");
            return new Expr.Raise(keyword, unary());
        }
        if (match(PERFORM)) {
            final var keyword = previous();
            return new Expr.Raise(keyword, unary());
        }
        if (check(MINUS)
                && checkNext(LONG)
                && ((java.math.BigInteger) tokens.get(current + 1).literal())
                        .equals(java.math.BigInteger.ONE.shiftLeft(63))) {
            advance();
            advance();
            return new Expr.Literal(Long.MIN_VALUE, TypeDescriptor.ofLong());
        }
        if (match(NOT, MINUS, PLUS, TYPEOF, TILDE)) {
            final var operator = previous();
            final var right = unary();
            return new Expr.Unary(operator, right, TypeDescriptor.ofInfer());
        }

        var expr = call();
        while (true) {
            if (match(AS)) {
                final var operator = previous();
                final var safe = match(HUH);
                expr = new Expr.Cast(expr, operator, collectType(), safe);
            } else if (match(BANG_BANG)) {
                expr = new Expr.Unary(previous(), expr, TypeDescriptor.ofInfer());
            } else {
                break;
            }
        }
        return expr;
    }

    private Expr call() {
        var expr = primary();

        while (true) {
            if (expr instanceof Expr.Variable variable && match(COLON_COLON)) {
                if (check(LESS)) {
                    advance();
                    final var typeArguments = collectTypeArguments();
                    consume(GREATER, "Expect '>' after function type arguments.");
                    expr = new Expr.Variable(variable.name, TypeDescriptor.ofInfer(), typeArguments);
                } else {
                    expr = propertyReference(previous(), variable.name.lexeme(), List.of());
                }
            } else if ((expr instanceof Expr.Variable || expr instanceof Expr.Property)
                    && check(LESS)
                    && looksLikeGenericPropertyReference()
                    && staticExpressionPath(expr) != null) {
                final var ownerName = staticExpressionPath(expr);
                advance();
                final var typeArguments = collectTypeArguments();
                consume(GREATER, "Expect '>' after owner type arguments.");
                final var operator = consume(COLON_COLON, "Expect '::' after owner type.");
                expr = propertyReference(operator, ownerName, typeArguments);
            } else if (expr instanceof Expr.PropertyReference reference
                    && check(COLON_COLON)
                    && current + 1 < tokens.size()
                    && tokens.get(current + 1).type() == LESS) {
                advance();
                advance();
                final var typeArguments = collectTypeArguments();
                consume(GREATER, "Expect '>' after callable type arguments.");
                reference.setExplicitTypeArguments(typeArguments);
            } else if (expr instanceof Expr.Property && match(COLON_COLON)) {
                expr = propertyReference(previous(), staticExpressionPath(expr), List.of());
            } else if (expr instanceof Expr.Variable variable && check(LESS) && looksLikeGenericFactoryCall()) {
                advance();
                final var ownerTypeArguments = collectTypeArguments();
                final var ownerTypeArgumentWitnesses = lastTypeArgumentWitnesses;
                consume(GREATER, "Expect '>' after class type arguments.");
                consume(DOT, "Expect named constructor after class type arguments.");
                final var constructor = consume(IDENTIFIER, "Expect named constructor after '.'.");
                final List<TypeDescriptor> methodTypeArguments;
                final List<List<WitnessReference>> methodTypeArgumentWitnesses;
                if (check(LESS)) {
                    methodTypeArguments = collectExplicitMethodTypeArguments();
                    methodTypeArgumentWitnesses = lastTypeArgumentWitnesses;
                } else {
                    methodTypeArguments = List.of();
                    methodTypeArgumentWitnesses = List.of();
                }
                consume(LEFT_PAREN, "Expect '(' after constructor name.");
                final var call = (Expr.MemberCall) finishMemberCall(
                        new Expr.Property(variable, constructor, TypeDescriptor.ofInfer()),
                        methodTypeArguments,
                        methodTypeArgumentWitnesses);
                call.setExplicitOwnerTypeArguments(ownerTypeArguments);
                call.setExplicitOwnerTypeArgumentWitnesses(ownerTypeArgumentWitnesses);
                expr = call;
            } else if (expr instanceof Expr.Variable variable
                    && check(LESS)
                    && looksLikeTypeArgumentsTrailingLambda()) {
                advance();
                final var typeArguments = collectTypeArguments();
                consume(GREATER, "Expect '>' after type arguments.");
                expr = new Expr.Variable(variable.name, TypeDescriptor.ofInfer(), typeArguments);
            } else if (expr instanceof Expr.Variable variable && check(LESS) && looksLikeTypeArgumentsCall()) {
                advance();
                final var typeArguments = collectTypeArguments();
                final var typeArgumentWitnesses = lastTypeArgumentWitnesses;
                consume(GREATER, "Expect '>' after type arguments.");
                consume(LEFT_PAREN, "Expect '(' after type arguments.");
                expr = finishCall(variable.name, typeArguments, typeArgumentWitnesses);
            } else if (expr instanceof Expr.Property property && check(LESS) && looksLikeTypeArgumentsCall()) {
                advance();
                final var typeArguments = collectTypeArguments();
                final var typeArgumentWitnesses = lastTypeArgumentWitnesses;
                consume(GREATER, "Expect '>' after method type arguments.");
                consume(LEFT_PAREN, "Expect '(' after method type arguments.");
                expr = finishMemberCall(property, typeArguments, typeArgumentWitnesses);
            } else if (match(LEFT_PAREN)) {
                if (expr instanceof Expr.Variable variable) {
                    expr = finishCall(variable.name, variable.explicitFunctionTypeArguments);
                } else if (expr instanceof Expr.Property property) {
                    expr = finishMemberCall(property);
                } else {
                    final var calleeEnd = current >= 2 ? tokens.get(current - 2) : previous();
                    expr = finishInvoke(expr, calleeEnd, false);
                }
            } else if (check(HUH_DOT)
                    && current + 1 < tokens.size()
                    && tokens.get(current + 1).type() == LEFT_PAREN) {
                advance();
                final var calleeEnd = current >= 3 ? tokens.get(current - 2) : previous();
                advance();
                expr = finishInvoke(expr, calleeEnd, true);
            } else if (!suppressTrailingLambda
                    && check(LEFT_BRACE)
                    && (expr instanceof Expr.Variable
                            || expr instanceof Expr.Property
                            || expr instanceof Expr.Call
                            || expr instanceof Expr.MemberCall
                            || expr instanceof Expr.Invoke)) {
                final var lambda = trailingLambda();
                if (expr instanceof Expr.Variable variable) {
                    expr = new Expr.Call(
                            variable.name,
                            lambda.arrow,
                            List.of(lambda),
                            variable.explicitFunctionTypeArguments,
                            TypeDescriptor.ofInfer());
                } else if (expr instanceof Expr.Property property) {
                    expr = new Expr.MemberCall(
                            property.receiver,
                            property.name,
                            lambda.arrow,
                            List.of(lambda),
                            List.of(),
                            TypeDescriptor.ofInfer(),
                            property.safeNavigation());
                } else if (expr instanceof Expr.Call call) {
                    call.appendArgument(lambda);
                } else if (expr instanceof Expr.MemberCall call) {
                    call.appendArgument(lambda);
                } else if (expr instanceof Expr.Invoke call) {
                    call.appendArgument(lambda);
                }
            } else if (match(BANG_BANG)) {
                expr = new Expr.Unary(previous(), expr, TypeDescriptor.ofInfer());
            } else if (match(LEFT_BRACKET)) {
                final var index = expression();
                consume(RIGHT_BRACKET, "Expect ']' after array index.");
                expr = new Expr.Index(expr, index, TypeDescriptor.ofInfer());
            } else if (match(DOT, HUH_DOT)) {
                final var safeNavigation = previous().type() == HUH_DOT;
                if (!safeNavigation && match(THIS)) {
                    final var receiverTypeName = staticExpressionPath(expr);
                    if (receiverTypeName == null) {
                        error(
                                previous(),
                                DiagnosticCatalog.INVALID_MEMBER_ACCESS,
                                "A qualified 'this' must name an enclosing receiver type.");
                    }
                    expr = new Expr.Variable(
                            withLexeme(previous(), receiverTypeName + ".this"), TypeDescriptor.ofInfer());
                } else {
                    final var property = consumeMemberName("Expect member name after '.'.");
                    expr = new Expr.Property(expr, property, TypeDescriptor.ofInfer(), safeNavigation);
                }
            } else {
                break;
            }
        }

        return expr;
    }

    private static String staticExpressionPath(final Expr expression) {
        return switch (expression) {
            case Expr.Variable variable -> variable.name.lexeme();
            case Expr.Property property -> {
                final var receiverPath = staticExpressionPath(property.receiver);
                yield receiverPath == null ? null : receiverPath + "." + property.name.lexeme();
            }
            default -> null;
        };
    }

    private Expr propertyReference(
            final Token operator, final String ownerName, final List<TypeDescriptor> typeArguments) {
        final var propertyName = consume(IDENTIFIER, "Expect property name after '::'.");
        final var type = typeArguments.isEmpty()
                ? TypeDescriptor.of(ownerName)
                : TypeDescriptor.genericOf(TypeDescriptor.ofName(ownerName), typeArguments);
        return new Expr.PropertyReference(operator, type, propertyName);
    }

    private Expr argument() {
        if (match(ELLIPSIS)) {
            final var ellipsis = previous();
            return new Expr.Spread(ellipsis, expression());
        }
        return expression();
    }

    private Expr finishCall(final Token callee, final List<TypeDescriptor> typeArguments) {
        return finishCall(callee, typeArguments, List.of());
    }

    private Expr finishCall(
            final Token callee,
            final List<TypeDescriptor> typeArguments,
            final List<List<WitnessReference>> typeArgumentWitnesses) {
        final var arguments = new ArrayList<Expr>();
        if (!check(RIGHT_PAREN)) {
            do {
                if (arguments.size() >= 254) {
                    error(
                            peek(),
                            DiagnosticCatalog.TOO_MANY_PARAMETERS_OR_ARGUMENTS,
                            "Can't have more than 254 arguments.");
                }
                arguments.add(argument());
                runDiagnostics.debug(() -> "added argument to call: " + arguments.getLast());
            } while (match(COMMA));
        }

        final var paren = consume(RIGHT_PAREN, "Expect ')' after arguments.");

        final var call = new Expr.Call(callee, paren, arguments, typeArguments, TypeDescriptor.ofInfer());
        call.setExplicitTypeArgumentWitnesses(typeArgumentWitnesses);
        if (peek().lexeme().equals("with")
                && current + 1 < tokens.size()
                && tokens.get(current + 1).type() == WITNESS) {
            advance();
            advance();
            call.setWitnessSelection(witnessProviderReferences());
        }
        return call;
    }

    private boolean looksLikeTypeArgumentsCall() {
        return followsMatchingTypeArguments(LEFT_PAREN);
    }

    private boolean looksLikeTypeArgumentsTrailingLambda() {
        return followsMatchingTypeArguments(LEFT_BRACE);
    }

    private boolean followsMatchingTypeArguments(final TokenType following) {
        var depth = 0;
        for (var index = current; index < tokens.size(); index++) {
            final var type = tokens.get(index).type();
            if (type == LESS) depth++;
            else if (type == GREATER && --depth == 0) {
                return index + 1 < tokens.size() && tokens.get(index + 1).type() == following;
            }
        }
        return false;
    }

    private boolean looksLikeGenericPropertyReference() {
        var depth = 0;
        for (var index = current; index < tokens.size(); index++) {
            final var type = tokens.get(index).type();
            if (type == LESS) depth++;
            else if (type == GREATER && --depth == 0) {
                return index + 2 < tokens.size()
                        && tokens.get(index + 1).type() == COLON_COLON
                        && tokens.get(index + 2).type() == IDENTIFIER;
            }
        }
        return false;
    }

    private Expr finishInvoke(final Expr callee, final Token calleeEnd, final boolean safe) {
        final var arguments = new ArrayList<Expr>();
        if (!check(RIGHT_PAREN)) {
            do {
                if (arguments.size() >= 254) {
                    error(
                            peek(),
                            DiagnosticCatalog.TOO_MANY_PARAMETERS_OR_ARGUMENTS,
                            "Can't have more than 254 arguments.");
                }
                arguments.add(argument());
            } while (match(COMMA));
        }
        final var paren = consume(RIGHT_PAREN, "Expect ')' after arguments.");
        return new Expr.Invoke(callee, calleeEnd, paren, arguments, TypeDescriptor.ofInfer(), safe);
    }

    private Expr finishMemberCall(final Expr.Property property) {
        return finishMemberCall(property, List.of(), List.of());
    }

    private Expr finishMemberCall(final Expr.Property property, final List<TypeDescriptor> explicitTypeArguments) {
        return finishMemberCall(property, explicitTypeArguments, List.of());
    }

    private Expr finishMemberCall(
            final Expr.Property property,
            final List<TypeDescriptor> explicitTypeArguments,
            final List<List<WitnessReference>> typeArgumentWitnesses) {
        if (property.receiver instanceof Expr.Variable variable) {
            final var typeParameter = activeTypeParameters.get(variable.name.lexeme());
            if (typeParameter != null && typeParameter.isHigherKinded()) {
                variable.setType(typeParameter);
            }
        }
        final var arguments = new ArrayList<Expr>();
        if (!check(RIGHT_PAREN)) {
            do {
                if (arguments.size() >= 254)
                    error(
                            peek(),
                            DiagnosticCatalog.TOO_MANY_PARAMETERS_OR_ARGUMENTS,
                            "Can't have more than 254 arguments.");
                arguments.add(argument());
            } while (match(COMMA));
        }
        final var paren = consume(RIGHT_PAREN, "Expect ')' after arguments.");
        final var call = new Expr.MemberCall(
                property.receiver,
                property.name,
                paren,
                arguments,
                explicitTypeArguments,
                TypeDescriptor.ofInfer(),
                property.safeNavigation());
        call.setExplicitTypeArgumentWitnesses(typeArgumentWitnesses);
        if (peek().lexeme().equals("with")
                && current + 1 < tokens.size()
                && tokens.get(current + 1).type() == WITNESS) {
            advance();
            advance();
            call.setWitnessSelection(witnessProviderReferences());
        }
        return call;
    }

    private List<TypeDescriptor> collectExplicitMethodTypeArguments() {
        consume(LESS, "Expect '<' before method type arguments.");
        final var arguments = collectTypeArguments();
        consume(GREATER, "Expect '>' after method type arguments.");
        return arguments;
    }

    private boolean looksLikeGenericFactoryCall() {
        var depth = 0;
        for (var index = current; index < tokens.size(); index++) {
            final var type = tokens.get(index).type();
            if (type == LESS) depth++;
            else if (type == GREATER && --depth == 0) {
                if (index + 3 >= tokens.size()
                        || tokens.get(index + 1).type() != DOT
                        || tokens.get(index + 2).type() != IDENTIFIER) {
                    return false;
                }
                return followsCallTypeArgumentsOrParen(index + 3);
            }
        }
        return false;
    }

    private boolean followsCallTypeArgumentsOrParen(final int index) {
        if (tokens.get(index).type() == LEFT_PAREN) return true;
        if (tokens.get(index).type() != LESS) return false;
        var depth = 0;
        for (var cursor = index; cursor < tokens.size(); cursor++) {
            final var type = tokens.get(cursor).type();
            if (type == LESS) depth++;
            else if (type == GREATER && --depth == 0) {
                return cursor + 1 < tokens.size() && tokens.get(cursor + 1).type() == LEFT_PAREN;
            }
        }
        return false;
    }

    private Expr primary() {
        if (match(LEFT_BRACE)) return valueBlock(previous());
        if (isHandlerLiteralStart()) {
            advance();
            return handlerLiteral(previous());
        }
        if (match(HANDLE)) return handleExpression(previous());
        if (match(MATCH)) return matchExpression(previous());
        if (match(FOR)) return forExpression(previous());
        if (match(OBJECT)) return anonymousObject(previous());

        if (match(LEFT_BRACKET)) {
            final var openBracket = previous();
            final var elements = new ArrayList<Expr>();
            if (!check(RIGHT_BRACKET)) {
                do {
                    elements.add(expression());
                } while (match(COMMA));
            }
            consume(RIGHT_BRACKET, "Expect ']' after array elements.");
            return new Expr.ArrayLiteral(elements, TypeDescriptor.ofInfer(), openBracket);
        }

        if (match(FALSE)) return new Expr.Literal(false, TypeDescriptor.ofBoolean());
        if (match(TRUE)) return new Expr.Literal(true, TypeDescriptor.ofBoolean());
        if (match(NULL)) return new Expr.Literal(null, TypeDescriptor.ofNull());
        if (match(THIS)) {
            if (parsingStaticFunction) {
                error(
                        previous(),
                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                        "A static function cannot use 'this' or access instance state.");
            }
            return new Expr.Variable(previous(), TypeDescriptor.ofInfer());
        }

        if (match(SUFFIXABLE_NUMBER)) {
            final var number = previous();
            if (!check(IDENTIFIER) || !adjacent(number, peek())) {
                throw error(
                        number,
                        DiagnosticCatalog.INVALID_NUMERIC_LITERAL,
                        "A suffixed numeric literal requires an adjacent identifier suffix.");
            }
            return new Expr.SuffixedLiteral(
                    number, advance(), (com.maruseron.zeron.scan.SuffixableNumber) number.literal());
        }

        if (match(INT)) {
            return integerLiteral(previous());
        }

        if (match(LONG)) {
            final var number = previous();
            if (check(IDENTIFIER) && adjacent(number, peek())) {
                throw error(
                        peek(),
                        DiagnosticCatalog.INVALID_NUMERIC_LITERAL,
                        "A custom suffix cannot be combined with the built-in 'L' suffix.");
            }
            final var value = (java.math.BigInteger) number.literal();
            if (value.compareTo(java.math.BigInteger.ONE.shiftLeft(63)) > 0) {
                throw error(
                        number,
                        DiagnosticCatalog.INTEGER_LITERAL_OUT_OF_RANGE,
                        "Positive Long literal is outside the supported Long range.");
            }
            // The magnitude 2^63 only denotes a value when the literal is directly negated into
            // `Long.MIN_VALUE`, so it keeps its exact representation until resolution folds it.
            return value.bitLength() > 63
                    ? new Expr.Literal(value, TypeDescriptor.ofLong(), value, null, number)
                    : new Expr.Literal(value.longValueExact(), TypeDescriptor.ofLong(), value, null, number);
        }

        if (match(DOUBLE, STRING)) {
            final var token = previous();
            if (token.type() == DOUBLE) {
                final var exact = new java.math.BigDecimal(token.lexeme().replace("_", ""));
                return new Expr.Literal(token.literal(), TypeDescriptor.ofFloat(), null, exact, token);
            }
            return new Expr.Literal(token.literal(), TypeDescriptor.ofString());
        }

        if (match(CHAR)) {
            return new Expr.Literal(previous().literal(), TypeDescriptor.ofChar());
        }

        if (match(IF)) {
            final var paren = consume(LEFT_PAREN, "Expect '(' after 'if'.");
            final var condition = expression();
            consume(RIGHT_PAREN, "Expect ')' after condition.");
            consume(THEN, "Expect 'then' after ')'.");
            final var openingBinders = directOpeningBinders(condition);
            final var enclosingTypeParameters = activeTypeParameters;
            if (!openingBinders.isEmpty()) {
                activeTypeParameters = new LinkedHashMap<>(enclosingTypeParameters);
                for (final var binder : openingBinders) activeTypeParameters.put(binder.name(), binder);
            }
            final Expr thenExpr;
            try {
                thenExpr = expression();
            } finally {
                activeTypeParameters = enclosingTypeParameters;
            }
            consume(ELSE, "'Expect 'else' after expression.");
            final var elseExpr = expression();
            return new Expr.If(paren, condition, thenExpr, elseExpr, TypeDescriptor.ofInfer());
        }

        if (isDoExpressionStart()) {
            advance();
            return doExpression(previous());
        }

        if (check(LESS)) {
            return genericLambda();
        }

        if (match(IDENTIFIER)) {
            // `a -> ...` lambda
            final var ident = previous();
            if (ident.lexeme().equals("_")) {
                pipePlaceholderSeen = true;
                return new Expr.Variable(ident, TypeDescriptor.ofInfer());
            }
            if (check(ARROW)) {
                return finishLambda(List.of(ident));
            }
            final var typeParameter = activeTypeParameters.get(ident.lexeme());
            return new Expr.Variable(ident, typeParameter == null ? TypeDescriptor.ofInfer() : typeParameter);
        }

        // Parentheses may start a lambda, a Unit literal, or a grouped expression.
        if (match(LEFT_PAREN)) {
            final var paren = previous();
            if (check(RIGHT_PAREN)) {
                advance();
                return check(ARROW)
                        ? finishLambda(List.of())
                        : new Expr.Literal(new UnitLiteral(), TypeDescriptor.ofUnit());
            }

            if (looksLikeParenthesizedLambda()) {
                final var params = new ArrayList<Token>();
                final var parameterTypes = new ArrayList<TypeDescriptor>();
                do {
                    if (params.size() >= 254) {
                        error(
                                peek(),
                                DiagnosticCatalog.TOO_MANY_PARAMETERS_OR_ARGUMENTS,
                                "Can't have more than 254 parameters.");
                    }
                    params.add(consume(IDENTIFIER, "Expect parameter name."));
                    parameterTypes.add(match(COLON) ? collectType(false) : TypeDescriptor.ofInfer());
                } while (match(COMMA));
                consume(RIGHT_PAREN, "Expect ')' after lambda parameters.");
                return finishLambda(params, parameterTypes);
            }

            final var grouped = expression();
            consume(RIGHT_PAREN, "Expect ')' after expression.");
            return new Expr.Grouping(paren, grouped, TypeDescriptor.ofInfer());
        }

        /*
        // ( -> must disambiguate grouping vs lambda. how?
        if (match(LEFT_PAREN)) {
            final var paren = previous();
            // if identifier, can be a lambda
            // (a -> must check for (a,
            if (match(IDENTIFIER)) {
                final var ident = previous();
                // (a, -> definitely a lambda
                if (match(COMMA)) {
                    final var list = new ArrayList<Token>();
                    list.add(ident);
                    do {
                        if (list.size() >= 254) {
                            error(peek(), DiagnosticCatalog.TOO_MANY_PARAMETERS_OR_ARGUMENTS,
                                    "Can't have more than 254 arguments.");
                        }
                        list.add(consume(IDENTIFIER, "Expect parameter name."));
                    } while (match(COMMA));
                    consume(RIGHT_PAREN, "Expect ')' after lambda parameters");
                    return finishLambda(list);
                }
                // (a), must look for arrow
                else if (match(RIGHT_PAREN)) {
                    if (check(ARROW)) {
                        return finishLambda(List.of(ident));
                    }
                }
                // none of the others
                else {
                    consume(RIGHT_PAREN, "Expect ')' after expression.");
                    return new Expr.Grouping(
                            paren,
                            new Expr.Variable(
                                    ident,
                                    TypeDescriptor.ofInfer()),
                            TypeDescriptor.ofInfer());
                }
            // empty paren: definitely a no param lambda
            } else if (match(RIGHT_PAREN)) {
                return finishLambda(List.of());
            }
            consume(RIGHT_PAREN, "Expect ')' after expression.");
            return new Expr.Grouping(paren, expression(), TypeDescriptor.ofInfer());
        }
         */

        throw error(peek(), "Expect expression.");
    }

    private static Expr.Literal integerLiteral(final Token token) {
        final var exact = (java.math.BigInteger) token.literal();
        Object defaultValue;
        try {
            defaultValue = exact.intValueExact();
        } catch (final ArithmeticException _) {
            defaultValue = exact;
        }
        return new Expr.Literal(defaultValue, TypeDescriptor.ofInt(), exact, null, token);
    }

    private Expr anonymousObject(final Token keyword) {
        consume(COLON, "Expect ':' after 'object'.");
        final var contracts = new ArrayList<Stmt.ContractUse>();
        do {
            final var contractName = unresolvedTypeToken(consume(IDENTIFIER, "Expect contract name after 'object :'."));
            final var hasTypeArguments = match(LESS);
            final var typeArguments = hasTypeArguments ? collectTypeArguments() : List.<TypeDescriptor>of();
            if (hasTypeArguments) consume(GREATER, "Expect '>' after contract type arguments.");
            contracts.add(new Stmt.ContractUse(contractName, typeArguments));
        } while (match(PLUS));
        consume(LEFT_BRACE, "Expect '{' before anonymous object members.");

        final var fields = new ArrayList<Stmt.Field>();
        final var properties = new ArrayList<Stmt.Property>();
        final var methods = new ArrayList<Stmt.Method>();
        final var initializers = new LinkedHashMap<String, Expr>();
        final var storedStateOrder = new ArrayList<Token>();
        while (!check(RIGHT_BRACE) && !isAtEnd()) {
            var isPublic = false;
            if (match(PUBLIC, PRIVATE)) isPublic = previous().type() == PUBLIC;
            if (match(CONSTRUCTOR)) {
                throw error(
                        previous(),
                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                        "Anonymous objects cannot declare constructors.");
            }
            final var markers = matchMethodMarkers();
            final var isScoped = markers.scoped();
            final var isOnce = markers.once();
            final var isBorrow = markers.borrow();
            final var isMutating = match(MUT);
            if (match(PROPERTY)) {
                if (markers.any()) {
                    error(
                            previous(),
                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                            "Anonymous properties cannot use method markers.");
                }
                final var propertyName = consume(IDENTIFIER, "Expect property name.");
                consume(COLON, "Expect ':' after property name.");
                final var property = classProperty(propertyName, isPublic, isMutating);
                if (!property.isCustom()) {
                    if (property.initializer() == null) {
                        throw error(
                                propertyName,
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "An anonymous auto-property requires an initializer.");
                    }
                    initializers.put(propertyName.lexeme(), property.initializer());
                    properties.add(new Stmt.Property(
                            property.name(),
                            property.type(),
                            null,
                            property.isPublic(),
                            property.isMutating(),
                            null,
                            null,
                            null,
                            true,
                            property.borrowReceiver()));
                } else {
                    if (property.initializer() != null) {
                        throw error(
                                propertyName,
                                DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                                "A custom anonymous property cannot have an initializer.");
                    }
                    properties.add(property);
                }
                storedStateOrder.add(propertyName);
            } else if (isClassMethodStart()) {
                methods.add(classMethod(
                        isPublic,
                        isMutating,
                        isScoped,
                        isOnce,
                        isBorrow,
                        consumeMemberName("Expect method name."),
                        null,
                        false));
            } else if (isMutating) {
                throw error(
                        previous(),
                        DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                        "'mut' must precede a method or property.");
            } else {
                if (isPublic) {
                    throw error(
                            previous(), DiagnosticCatalog.INVALID_VISIBILITY, "Anonymous object fields are private.");
                }
                final var fieldName = consume(IDENTIFIER, "Expect field name, property, or method.");
                consume(COLON, "Expect ':' after field name.");
                final var fieldType = collectStoredType();
                if (!match(EQUAL)) {
                    throw error(
                            fieldName,
                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                            "An anonymous object field requires an initializer.");
                }
                initializers.put(fieldName.lexeme(), expression());
                consume(SEMICOLON, "Expect ';' after field initializer.");
                fields.add(new Stmt.Field(fieldName, fieldType));
                storedStateOrder.add(fieldName);
            }
        }
        consume(RIGHT_BRACE, "Expect '}' after anonymous object members.");
        final var start = keyword.span().start();
        final var location = start.offset() == null
                ? start.line() + "_" + current
                : start.offset().toString();
        final var syntheticName = new Token(
                IDENTIFIER, "$zeron$anonymous$" + anonymousClassSourceId + "$" + location, null, keyword.span());
        final var declaration = new Stmt.ClassDecl(
                syntheticName,
                List.of(),
                contracts,
                fields,
                properties,
                new Stmt.Constructor(new Token(IDENTIFIER, "new", null, keyword.span()), true),
                List.of(),
                methods,
                List.of(),
                false,
                false,
                List.of(),
                storedStateOrder);
        final var orderedInitializers = new ArrayList<Expr>();
        fields.forEach(
                field -> orderedInitializers.add(initializers.get(field.name().lexeme())));
        properties.stream()
                .filter(Stmt.Property::canonicalConstructorParameter)
                .forEach(property ->
                        orderedInitializers.add(initializers.get(property.name().lexeme())));
        return new Expr.AnonymousObject(keyword, contracts, declaration, orderedInitializers);
    }

    private Expr.Handle handleExpression(final Token keyword) {
        consume(LEFT_PAREN, "Expect '(' after 'handle'.");
        final var protectedExpression = expression();
        consume(RIGHT_PAREN, "Expect ')' after handled expression.");
        if (!matchSoftKeyword("with")) {
            throw error(peek(), DiagnosticCatalog.EXPECTED_SYNTAX, "Expect 'with' after handled expression.");
        }
        if (!check(LEFT_BRACE)) {
            return new Expr.Handle(keyword, protectedExpression, List.of(), expression());
        }
        return new Expr.Handle(keyword, protectedExpression, parseHandlerArms(keyword));
    }

    private Expr.HandlerLiteral handlerLiteral(final Token keyword) {
        final var arms = parseHandlerArms(keyword);
        final var carrier = new Token(IDENTIFIER, "$zeron$handler$carrier", null, keyword.span());
        final var dispatch = new Expr.HandlerDispatch(keyword, carrier, arms);
        final var implementation = new Expr.Lambda(
                keyword, List.of(carrier), List.of(new Stmt.Return(dispatch, keyword)), TypeDescriptor.ofInfer());
        return new Expr.HandlerLiteral(keyword, arms, implementation);
    }

    private List<Expr.HandleArm> parseHandlerArms(final Token keyword) {
        consume(LEFT_BRACE, "Expect '{' before handler cases.");
        final var arms = new ArrayList<Expr.HandleArm>();
        while (match(CASE)) {
            arms.add(parseHandleArmTail(previous()));
        }
        consume(RIGHT_BRACE, "Expect '}' after handler cases.");
        if (arms.isEmpty())
            error(keyword, DiagnosticCatalog.INVALID_EFFECT_HANDLER_FORM, "A handler must contain at least one case.");
        return List.copyOf(arms);
    }

    /// Shared handler/effect-match arm tail after `case` (ZEP-0251). The optional modifiers keep
    /// their fixed order: pattern, alias, guard, suppressed binding, then resume binding.
    private Expr.HandleArm parseHandleArmTail(final Token caseKeyword) {
        var pattern = matchPattern(true, false, true);
        final var alias = match(AS) ? consume(IDENTIFIER, "Expect binding name after 'as'.") : null;
        if (alias != null) pattern = addRootPatternAlias(pattern, alias);
        final var effectType = handlerEffectType(pattern, caseKeyword);
        final var guard = match(IF) ? expression() : null;
        Token suppressedBinding = null;
        if (matchSoftKeyword("with")) {
            if (!matchSoftKeyword("suppressed")) {
                error(peek(), DiagnosticCatalog.EXPECTED_SYNTAX, "Expect 'suppressed' after 'with'.");
            }
            consume(AS, "Expect 'as' after 'with suppressed'.");
            suppressedBinding = consume(IDENTIFIER, "Expect binding name after 'as'.");
        }
        Token resumeBinding = null;
        if (match(COMMA)) {
            resumeBinding = consume(IDENTIFIER, "Expect resume-token binding after ','.");
            if (suppressedBinding != null) {
                error(
                        resumeBinding,
                        DiagnosticCatalog.INVALID_EFFECT_HANDLER_FORM,
                        "A handler case cannot both suppress an effect and bind its resume token.");
            }
        }
        consume(ARROW, "Expect '->' after handler case.");
        final var body = expression();
        consume(SEMICOLON, "Expect ';' after handler case.");
        return new Expr.HandleArm(caseKeyword, effectType, pattern, guard, suppressedBinding, resumeBinding, body);
    }

    private Expr.MatchPattern addRootPatternAlias(final Expr.MatchPattern pattern, final Token alias) {
        return pattern.withAlias(alias);
    }

    private TypeDescriptor handlerEffectType(final Expr.MatchPattern pattern, final Token where) {
        if (!pattern.alternatives().isEmpty()) {
            final var effectType = handlerEffectType(pattern.alternatives().getFirst(), where);
            for (final var alternative : pattern.alternatives()) {
                if (!effectType.equals(handlerEffectType(alternative, where))) {
                    error(
                            where,
                            DiagnosticCatalog.INVALID_EFFECT_HANDLER_FORM,
                            "OR-pattern alternatives in an effect handler must name the same effect type.");
                }
            }
            return effectType;
        }
        if (pattern.type() == null || pattern.wildcard() || pattern.binding() != null) {
            error(
                    where,
                    DiagnosticCatalog.INVALID_EFFECT_HANDLER_FORM,
                    "An effect handler pattern must begin with an effect type.");
        }
        if (pattern.type() instanceof ReferenceDescriptor || pattern.type() instanceof NullableDescriptor) {
            error(where, DiagnosticCatalog.INVALID_EFFECT_HANDLER_FORM, "Handler cases must name an effect type.");
        }
        return pattern.type();
    }

    private Expr matchExpression(final Token keyword) {
        consume(LEFT_PAREN, "Expect '(' after 'match'.");
        final var scrutinee = expression();
        consume(RIGHT_PAREN, "Expect ')' after match value.");
        consume(LEFT_BRACE, "Expect '{' before match cases.");
        final var arms = new ArrayList<Expr.MatchArm>();
        final var effectArms = new ArrayList<Expr.HandleArm>();
        var sawEffectArm = false;
        while (match(CASE)) {
            final var caseKeyword = previous();
            if (match(PERFORMS)) {
                sawEffectArm = true;
                effectArms.add(parseHandleArmTail(caseKeyword));
                continue;
            }
            if (sawEffectArm) {
                error(
                        caseKeyword,
                        DiagnosticCatalog.MATCH_EFFECT_ARM_ORDER,
                        "All value cases must precede all effect cases in a match expression.");
            }
            var pattern = matchPattern(true, true, true);
            if (pattern.alternatives().isEmpty() && !pattern.wildcard()) {
                final var alias = match(AS) ? consume(IDENTIFIER, "Expect binding name after 'as'.") : null;
                if (alias != null) {
                    pattern = pattern.withAlias(alias);
                }
            }
            final var enclosingTypeParameters = activeTypeParameters;
            if (!pattern.caseParameters().isEmpty()) {
                final var caseScope = new LinkedHashMap<>(enclosingTypeParameters);
                for (final var parameter : pattern.caseParameters()) {
                    caseScope.put(parameter.name(), parameter);
                }
                activeTypeParameters = caseScope;
            }
            final Expr guard;
            final Expr body;
            try {
                guard = match(IF) ? expression() : null;
                consume(ARROW, "Expect '->' after match pattern.");
                body = expression();
                consume(SEMICOLON, "Expect ';' after match arm.");
            } finally {
                activeTypeParameters = enclosingTypeParameters;
            }
            arms.add(new Expr.MatchArm(caseKeyword, pattern, guard, body));
        }
        consume(RIGHT_BRACE, "Expect '}' after match cases.");
        if (arms.isEmpty() && effectArms.isEmpty()) {
            error(
                    keyword,
                    DiagnosticCatalog.INVALID_MATCH_EXPRESSION,
                    "A match expression must contain at least one case.");
        } else if (arms.isEmpty()) {
            error(
                    keyword,
                    DiagnosticCatalog.MATCH_REQUIRES_VALUE_CASE,
                    "A match expression must contain at least one value case; use 'handle' for "
                            + "effect-only handling.");
        }
        return new Expr.Match(keyword, scrutinee, arms, effectArms);
    }

    private Expr.MatchPattern matchPattern(final boolean root) {
        return matchPattern(root, false, false);
    }

    private Expr.MatchPattern matchPattern(final boolean root, final boolean allowBareSumCase) {
        return matchPattern(root, allowBareSumCase, false);
    }

    private Expr.MatchPattern matchPattern(
            final boolean root, final boolean allowBareSumCase, final boolean allowLiteralPatterns) {
        final var alternatives = new ArrayList<Expr.MatchPattern>();
        alternatives.add(matchPatternAtom(root, allowBareSumCase, allowLiteralPatterns));
        while (match(PIPE)) alternatives.add(matchPatternAtom(root, allowBareSumCase, allowLiteralPatterns));
        final var first = alternatives.getFirst();
        if (alternatives.size() == 1) return first;
        return new Expr.MatchPattern(first.keyword(), null, null, List.of(), null, null, false, alternatives);
    }

    private Expr.MatchPattern matchPatternAtom(
            final boolean root, final boolean allowBareSumCase, final boolean allowLiteralPatterns) {
        final var keyword = peek();
        if (check(IDENTIFIER) && peek().lexeme().equals("_")) {
            advance();
            return new Expr.MatchPattern(keyword, null, null, List.of(), null, null, true, List.of());
        }
        if (allowLiteralPatterns) {
            if (check(MINUS) && tokens.get(current + 1).type() == INT) {
                advance();
                final var number = advance();
                final var magnitude = (java.math.BigInteger) number.literal();
                final var signed = magnitude.negate();
                if (signed.compareTo(java.math.BigInteger.valueOf(Integer.MIN_VALUE)) < 0) {
                    throw error(
                            number,
                            DiagnosticCatalog.INTEGER_LITERAL_OUT_OF_RANGE,
                            "Negative Int literal pattern is outside the supported Int range.");
                }
                // An Int pattern always carries a BigInteger value, positive or negative.
                return literalPattern(keyword, signed, TypeDescriptor.ofInt(), root);
            }
            if (check(MINUS) && tokens.get(current + 1).type() == LONG) {
                advance();
                final var number = advance();
                final var magnitude = (java.math.BigInteger) number.literal();
                if (magnitude.compareTo(java.math.BigInteger.ONE.shiftLeft(63)) > 0) {
                    throw error(
                            number,
                            DiagnosticCatalog.INTEGER_LITERAL_OUT_OF_RANGE,
                            "Negative Long literal pattern is outside the supported Long range.");
                }
                return literalPattern(keyword, magnitude.negate().longValueExact(), TypeDescriptor.ofLong(), root);
            }
            if (match(INT)) {
                final var number = previous();
                final var magnitude = (java.math.BigInteger) number.literal();
                if (magnitude.compareTo(java.math.BigInteger.valueOf(Integer.MAX_VALUE)) > 0) {
                    throw error(
                            number,
                            DiagnosticCatalog.INTEGER_LITERAL_OUT_OF_RANGE,
                            "Positive Int literal pattern is outside the supported Int range.");
                }
                return literalPattern(keyword, magnitude, TypeDescriptor.ofInt(), root);
            }
            if (match(LONG)) {
                final var number = previous();
                final var magnitude = (java.math.BigInteger) number.literal();
                if (magnitude.compareTo(java.math.BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
                    throw error(
                            number,
                            DiagnosticCatalog.INTEGER_LITERAL_OUT_OF_RANGE,
                            "Positive Long literal is outside the supported Long range.");
                }
                return literalPattern(keyword, magnitude.longValueExact(), TypeDescriptor.ofLong(), root);
            }
            if (match(STRING, CHAR)) {
                final var token = previous();
                return literalPattern(
                        keyword,
                        token.literal(),
                        token.type() == CHAR ? TypeDescriptor.ofChar() : TypeDescriptor.ofString(),
                        root);
            }
            if (match(TRUE)) return literalPattern(keyword, true, TypeDescriptor.ofBoolean(), root);
            if (match(FALSE)) return literalPattern(keyword, false, TypeDescriptor.ofBoolean(), root);
            if (match(DOUBLE)) {
                return literalPattern(keyword, previous().literal(), TypeDescriptor.ofFloat(), root);
            }
        }
        if (check(LEFT_BRACKET)) {
            final var open = advance();
            final var arguments = new ArrayList<Expr.MatchPattern>();
            Token restBinding = null;
            if (!check(RIGHT_BRACKET)) {
                while (true) {
                    if (match(ELLIPSIS)) {
                        restBinding =
                                consume(IDENTIFIER, "Expect a rest binding name after '...' in a bracket pattern.");
                        if (check(COMMA)) {
                            throw error(
                                    peek(),
                                    DiagnosticCatalog.INVALID_PATTERN,
                                    "A rest pattern must be the last element in a bracket pattern.");
                        }
                        break;
                    }
                    arguments.add(matchPattern(false, false, allowLiteralPatterns));
                    if (!match(COMMA)) break;
                    if (check(RIGHT_BRACKET)) {
                        throw error(
                                peek(),
                                DiagnosticCatalog.INVALID_PATTERN,
                                "Trailing commas are not allowed in bracket patterns.");
                    }
                }
            }
            consume(RIGHT_BRACKET, "Expect ']' after bracket pattern.");
            final var alias = !root && match(AS) ? consume(IDENTIFIER, "Expect binding name after 'as'.") : null;
            return new Expr.MatchPattern(
                    open,
                    null,
                    null,
                    arguments,
                    null,
                    alias,
                    false,
                    List.of(),
                    null,
                    false,
                    List.of(),
                    true,
                    restBinding);
        }
        if (!root
                && check(IDENTIFIER)
                && (tokens.get(current + 1).type() == COMMA
                        || tokens.get(current + 1).type() == RIGHT_PAREN
                        || tokens.get(current + 1).type() == RIGHT_BRACKET)) {
            final var binding = advance();
            return new Expr.MatchPattern(keyword, null, null, List.of(), binding, null, false, List.of());
        }
        if (root
                && allowBareSumCase
                && check(IDENTIFIER)
                && (tokens.get(current + 1).type() == LEFT_PAREN
                        || tokens.get(current + 1).type() == LESS
                                && tokens.get(current + 2).type() == LET)) {
            final var caseName = advance();
            final var caseParameters = patternCaseParameters(caseName);
            final var arguments = new ArrayList<Expr.MatchPattern>();
            consume(LEFT_PAREN, "Expect '(' after sum case name.");
            if (!check(RIGHT_PAREN)) {
                do {
                    arguments.add(matchPattern(false, false, allowLiteralPatterns));
                } while (match(COMMA));
            }
            consume(RIGHT_PAREN, "Expect ')' after sum case arguments.");
            return new Expr.MatchPattern(
                    keyword, null, caseName, arguments, null, null, false, List.of(), null, true, caseParameters);
        }

        final var previousStop = stopQualifiedTypeAtNamedPattern;
        stopQualifiedTypeAtNamedPattern = true;
        final TypeDescriptor type;
        try {
            type = collectType(false);
        } finally {
            stopQualifiedTypeAtNamedPattern = previousStop;
        }
        Token extractor = null;
        final var arguments = new ArrayList<Expr.MatchPattern>();
        var caseParameters = List.<TypeParameterDescriptor>of();
        boolean productPattern = false;
        if (match(DOT)) {
            extractor = consume(IDENTIFIER, "Expect named pattern after '.'.");
            caseParameters = patternCaseParameters(extractor);
            consume(LEFT_PAREN, "Expect '(' after named pattern.");
            if (!check(RIGHT_PAREN)) {
                do {
                    arguments.add(matchPattern(false, false, allowLiteralPatterns));
                } while (match(COMMA));
            }
            consume(RIGHT_PAREN, "Expect ')' after pattern arguments.");
        } else if (allowLiteralPatterns && match(LEFT_PAREN)) {
            productPattern = true;
            if (!check(RIGHT_PAREN)) {
                do {
                    arguments.add(matchPattern(false, false, allowLiteralPatterns));
                } while (match(COMMA));
            }
            consume(RIGHT_PAREN, "Expect ')' after product pattern arguments.");
        }
        final var alias = !root && match(AS) ? consume(IDENTIFIER, "Expect binding name after 'as'.") : null;
        return new Expr.MatchPattern(
                keyword,
                type,
                extractor,
                arguments,
                null,
                alias,
                false,
                List.of(),
                null,
                productPattern,
                caseParameters);
    }

    private List<TypeParameterDescriptor> patternCaseParameters(final Token caseName) {
        if (!match(LESS)) return List.of();
        final var parameters = new ArrayList<TypeParameterDescriptor>();
        do {
            if (!match(LET)) {
                throw error(
                        peek(),
                        DiagnosticCatalog.INVALID_OPENING_PATTERN,
                        "A case-local pattern argument must be an opening binder written 'let Name'.");
            }
            final var name = consume(IDENTIFIER, "Expect a type name after 'let' in a case pattern.");
            if (activeTypeParameters.containsKey(name.lexeme())
                    || parameters.stream()
                            .anyMatch(parameter -> parameter.name().equals(name.lexeme()))) {
                throw error(
                        name,
                        DiagnosticCatalog.DUPLICATE_OR_CONFLICTING_NAME,
                        "A case-local opening binder cannot shadow another type parameter or repeat in one pattern.");
            }
            final var parameter = new TypeParameterDescriptor(scopeIds.nextTypeParameterScopeId(), name.lexeme());
            parameter.markOpeningBinder();
            parameters.add(parameter);
        } while (match(COMMA));
        consume(GREATER, "Expect '>' after case-local opening binders.");
        return List.copyOf(parameters);
    }

    private Expr.MatchPattern literalPattern(
            final Token keyword, final Object value, final TypeDescriptor type, final boolean root) {
        final var alias = !root && match(AS) ? consume(IDENTIFIER, "Expect binding name after 'as'.") : null;
        return new Expr.MatchPattern(
                keyword, null, null, List.of(), null, alias, false, List.of(), new Expr.Literal(value, type), false);
    }

    private Expr forExpression(final Token keyword) {
        final var binding = consume(IDENTIFIER, "Expect a generator binding after 'for'.");
        final var in = consume(IN, "Expect 'in' after generator binding.");
        final var clauses = new ArrayList<Expr.PipelineClause>();
        clauses.add(new Expr.PipelineClause.Generator(keyword, binding, expression()));

        while (true) {
            if (match(FOR)) {
                final var generator = previous();
                final var nestedBinding = consume(IDENTIFIER, "Expect a generator binding after 'for'.");
                consume(IN, "Expect 'in' after generator binding.");
                clauses.add(new Expr.PipelineClause.Generator(generator, nestedBinding, expression()));
            } else if (match(LET)) {
                final var let = previous();
                final var name = consume(IDENTIFIER, "Expect a name after 'let'.");
                consume(EQUAL, "Expect '=' after local binding name.");
                clauses.add(new Expr.PipelineClause.Let(let, name, expression()));
            } else if (match(IF)) {
                final var guard = previous();
                clauses.add(new Expr.PipelineClause.Guard(guard, expression()));
            } else if (isSoftKeyword("yield")) {
                final var result = consumeSoftKeyword("yield");
                forExpressionResultKeywords.add(result);
                return new Expr.Pipeline(keyword, clauses, new Expr.PipelineResult.Yield(result, expression()));
            } else if (isSoftKeyword("collect")) {
                final var collect = consumeSoftKeyword("collect");
                forExpressionResultKeywords.add(collect);
                final var projection = expression();
                final var into = consumeSoftKeyword("into");
                collectIntoKeywords.add(into);
                return new Expr.Pipeline(
                        keyword, clauses, new Expr.PipelineResult.Collect(collect, projection, into, expression()));
            } else {
                throw error(
                        peek(),
                        DiagnosticCatalog.EXPECTED_SYNTAX,
                        "Expect 'for', 'let', 'if', or a final 'yield' or 'collect' clause.");
            }
        }
    }

    /// A parsed `do` bind clause together with the `if` guards and plain `let` clauses that follow
    /// it. Guards filter the bound source, and plain locals are evaluated inside the bind's
    /// continuation, which is why they must follow the bind's guards.
    private record DoBind(
            Token keyword,
            Token name,
            Expr source,
            List<Expr> guards,
            List<Token> localNames,
            List<Expr> localValues) {}

    /// Whether the clause that starts at the current `if` is a `do` guard rather than a
    /// value-level conditional expression. A guard is `if (condition);`; a value-level conditional
    /// always continues with `then` after the closing parenthesis.
    private boolean looksLikeDoGuardClause() {
        if (!check(IF) || current + 1 >= tokens.size()) return false;
        var index = current + 1;
        if (tokens.get(index).type() != LEFT_PAREN) return false;
        var depth = 0;
        for (; index < tokens.size(); index++) {
            final var type = tokens.get(index).type();
            if (type == LEFT_PAREN) {
                depth++;
            } else if (type == RIGHT_PAREN) {
                depth--;
                if (depth > 0) continue;
                for (var next = index + 1; next < tokens.size(); next++) {
                    final var nextType = tokens.get(next).type();
                    if (nextType.isComment()) continue;
                    return nextType == SEMICOLON;
                }
                return false;
            } else if (type == EOF) {
                return false;
            }
        }
        return false;
    }

    private Expr doExpression(final Token keyword) {
        TypeDescriptor declaredConstructor = null;
        if (match(LESS)) {
            final var constructor = collectType();
            consume(GREATER, "Expect '>' after the do constructor.");
            // A parsed applied type normalizes to a constructor pattern only when exactly one
            // argument is `< >`, so this also rejects `Option<Int>` and `Option<_, _>`.
            if (!(constructor instanceof TypeConstructorDescriptor)) {
                throw error(
                        keyword,
                        DiagnosticCatalog.INVALID_GENERIC_USE_OR_INFERENCE,
                        "A 'do' constructor must be a generic type with exactly one open slot, "
                                + "such as Option<_> or Result<_, Error>.");
            }
            declaredConstructor = constructor;
        }
        consume(LEFT_BRACE, "Expect '{' after 'do'.");

        final var binds = new ArrayList<DoBind>();
        // A plain 'let' may precede the first bind. Those bindings are evaluated before the
        // monadic chain, so they are lowered into a lambda that encloses it.
        final var leadingStatements = new ArrayList<Stmt>();
        Expr yieldExpression = null;
        var monadicResult = false;
        while (!check(RIGHT_BRACE) && !isAtEnd()) {
            if (match(LET)) {
                final var let = previous();
                final var name = consume(IDENTIFIER, "Expect a name after 'let'.");
                if (match(LEFT_ARROW)) {
                    final var source = expression();
                    consume(SEMICOLON, "Expect ';' after a 'do' bind clause.");
                    binds.add(new DoBind(let, name, source, new ArrayList<>(), new ArrayList<>(), new ArrayList<>()));
                } else if (match(EQUAL)) {
                    final var value = expression();
                    consume(SEMICOLON, "Expect ';' after a 'do' local binding.");
                    if (binds.isEmpty()) {
                        leadingStatements.add(
                                new Stmt.Var(name, TypeDescriptor.ofInfer(), value, BindingMutability.IMMUTABLE));
                    } else {
                        final var current = binds.getLast();
                        current.localNames().add(name);
                        current.localValues().add(value);
                    }
                } else {
                    throw error(
                            peek(),
                            DiagnosticCatalog.EXPECTED_SYNTAX,
                            "Expect '<-' for a 'do' bind or '=' for a local binding.");
                }
            } else if (looksLikeDoGuardClause()) {
                final var guard = advance();
                consume(LEFT_PAREN, "Expect '(' after 'if' in a 'do' guard.");
                final var condition = expression();
                consume(RIGHT_PAREN, "Expect ')' after the 'do' guard condition.");
                consume(SEMICOLON, "Expect ';' after a 'do' guard clause.");
                if (binds.isEmpty()) {
                    throw error(
                            guard,
                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                            "A 'do' guard must follow a bind clause; it filters the nearest "
                                    + "preceding 'let name <- expression' generator.");
                }
                final var current = binds.getLast();
                if (!current.localNames().isEmpty()) {
                    throw error(
                            guard,
                            DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                            "A 'do' guard must precede the bind group's plain 'let name = ...' "
                                    + "locals so it can filter the preceding generator.");
                }
                current.guards().add(condition);
            } else if (isSoftKeyword("yield")) {
                final var yield = consumeSoftKeyword("yield");
                doYieldKeywords.add(yield);
                yieldExpression = expression();
                consume(SEMICOLON, "Expect ';' after 'yield' in a 'do' block.");
                break;
            } else {
                yieldExpression = expression();
                consume(SEMICOLON, "Expect ';' after the final expression in a 'do' block.");
                if (!check(RIGHT_BRACE)) {
                    throw error(
                            peek(),
                            DiagnosticCatalog.EXPECTED_SYNTAX,
                            "A final monad-valued expression must be the last clause in a 'do' block.");
                }
                monadicResult = true;
                break;
            }
        }
        consume(RIGHT_BRACE, "Expect '}' after 'do' clauses.");
        if (yieldExpression == null) {
            throw error(
                    keyword,
                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                    "A 'do' expression must end with a 'yield' clause or a final monad-valued expression.");
        }
        if (binds.isEmpty() && declaredConstructor == null) {
            throw error(
                    keyword,
                    DiagnosticCatalog.INVALID_DECLARATION_STRUCTURE,
                    "A 'do' expression requires at least one 'let name <- expression' bind clause, "
                            + "or a declared constructor such as do<Option<_>>.");
        }

        Expr lowered = null;
        if (binds.isEmpty()) {
            // No bind supplies the constructor, so the declared constructor lifts unit and the
            // leading statements plus yield map over it. Monads require Applicative evidence.
            final var constructorName =
                    new Token(TokenType.IDENTIFIER, declaredConstructor.name(), null, keyword.span());
            final var receiver = new Expr.Variable(constructorName, TypeDescriptor.ofInfer());
            final var pureName = new Token(TokenType.IDENTIFIER, "pure", null, keyword.span());
            final var pureCall = new Expr.MemberCall(
                    receiver,
                    pureName,
                    keyword,
                    List.of(new Expr.Literal(new UnitLiteral(), TypeDescriptor.ofUnit())),
                    List.of(),
                    TypeDescriptor.ofInfer());
            pureCall.setTypeLevelConstructor(declaredConstructor);
            final var body = new ArrayList<Stmt>(leadingStatements);
            body.add(new Stmt.Return(yieldExpression, keyword));
            final var unitParameter = new Token(TokenType.IDENTIFIER, "unitValue", null, keyword.span());
            final var lambda = new Expr.Lambda(keyword, List.of(unitParameter), body, TypeDescriptor.ofInfer());
            final var stepName =
                    new Token(TokenType.IDENTIFIER, monadicResult ? "flatMap" : "map", null, keyword.span());
            final var step = new Expr.MemberCall(
                    pureCall, stepName, keyword, List.of(lambda), List.of(), TypeDescriptor.ofInfer());
            step.setWitnessDispatched(true);
            return new Expr.Do(keyword, declaredConstructor, step);
        }
        for (var index = binds.size() - 1; index >= 0; index--) {
            final var bind = binds.get(index);
            final var body = new ArrayList<Stmt>();
            for (var local = 0; local < bind.localNames().size(); local++) {
                body.add(new Stmt.Var(
                        bind.localNames().get(local),
                        TypeDescriptor.ofInfer(),
                        bind.localValues().get(local),
                        BindingMutability.IMMUTABLE));
            }
            body.add(new Stmt.Return(lowered == null ? yieldExpression : lowered, bind.keyword()));
            final var lambda = new Expr.Lambda(bind.keyword(), List.of(bind.name()), body, TypeDescriptor.ofInfer());
            final var method = index == binds.size() - 1 && !monadicResult ? "map" : "flatMap";
            final var name =
                    new Token(TokenType.IDENTIFIER, method, null, bind.keyword().span());
            final var call = new Expr.MemberCall(
                    filteredSource(bind), name, bind.keyword(), List.of(lambda), List.of(), TypeDescriptor.ofInfer());
            // `do` steps are monadic: they must dispatch through the receiver's contract witness,
            // never through an instance method that happens to share the name.
            call.setWitnessDispatched(true);
            lowered = call;
        }
        if (!leadingStatements.isEmpty()) {
            final var body = new ArrayList<Stmt>(leadingStatements);
            body.add(new Stmt.Return(lowered, keyword));
            final var lambda = new Expr.Lambda(keyword, List.of(), body, TypeDescriptor.ofInfer());
            lowered = new Expr.Invoke(lambda, keyword, keyword, List.of(), TypeDescriptor.ofInfer(), false);
        }
        final var doExpression = new Expr.Do(keyword, declaredConstructor, lowered);
        doExpression.setComprehensionShape(!monadicResult && leadingStatements.isEmpty());
        return doExpression;
    }

    /// Wraps a guarded bind's source in one witness-dispatched `filter` call per guard, in source
    /// order. Each guard is a lambda over the bind's name, so a false guard skips the rest of that
    /// path before the bind's `map` or `flatMap` runs.
    private Expr filteredSource(final DoBind bind) {
        var source = bind.source();
        for (final var guard : bind.guards()) {
            final var name = new Token(
                    TokenType.IDENTIFIER, "filter", null, bind.keyword().span());
            final var lambda = new Expr.Lambda(
                    bind.keyword(),
                    List.of(bind.name()),
                    List.of(new Stmt.Return(guard, bind.keyword())),
                    TypeDescriptor.ofInfer());
            final var call = new Expr.MemberCall(
                    source, name, bind.keyword(), List.of(lambda), List.of(), TypeDescriptor.ofInfer());
            call.setWitnessDispatched(true);
            source = call;
        }
        return source;
    }

    /// Parses a binder-prefixed lambda such as {@code <T> (value: T) -> value}.
    private Expr.Lambda genericLambda() {
        final var binders = typeParameterDeclaration(peek(), true, true);
        final var enclosingTypeParameters = activeTypeParameters;
        activeTypeParameters = new LinkedHashMap<>(enclosingTypeParameters);
        activeTypeParameters.putAll(binders);
        try {
            consume(LEFT_PAREN, "Expect '(' after generic lambda parameters.");
            final var params = new ArrayList<Token>();
            final var parameterTypes = new ArrayList<TypeDescriptor>();
            if (!check(RIGHT_PAREN)) {
                do {
                    if (params.size() >= 254) {
                        error(
                                peek(),
                                DiagnosticCatalog.TOO_MANY_PARAMETERS_OR_ARGUMENTS,
                                "Can't have more than 254 parameters.");
                    }
                    params.add(consume(IDENTIFIER, "Expect parameter name."));
                    parameterTypes.add(match(COLON) ? collectType(false) : TypeDescriptor.ofInfer());
                } while (match(COMMA));
            }
            consume(RIGHT_PAREN, "Expect ')' after generic lambda parameters.");
            return finishLambda(params, parameterTypes, List.copyOf(binders.values()));
        } finally {
            activeTypeParameters = enclosingTypeParameters;
        }
    }

    private boolean looksLikeParenthesizedLambda() {
        var index = current;
        while (index < tokens.size()) {
            if (tokens.get(index).type() != IDENTIFIER) return false;
            index++;
            if (index < tokens.size() && tokens.get(index).type() == COLON) {
                index++;
                var depth = 0;
                while (index < tokens.size()) {
                    final var type = tokens.get(index).type();
                    if ((type == COMMA || type == RIGHT_PAREN) && depth == 0) break;
                    if (type == LEFT_PAREN || type == LESS || type == LEFT_BRACKET) depth++;
                    else if (type == RIGHT_PAREN || type == GREATER || type == RIGHT_BRACKET) depth--;
                    index++;
                }
            }
            if (index >= tokens.size()) return false;
            if (tokens.get(index).type() == RIGHT_PAREN) {
                return index + 1 < tokens.size() && tokens.get(index + 1).type() == ARROW;
            }
            if (tokens.get(index).type() != COMMA) return false;
            index++;
        }
        return false;
    }

    private Expr.Lambda finishLambda(final List<Token> params) {
        return finishLambda(
                params,
                params.stream()
                        .<TypeDescriptor>map(_ -> TypeDescriptor.ofInfer())
                        .toList());
    }

    private Expr.Lambda finishLambda(final List<Token> params, final List<TypeDescriptor> parameterTypes) {
        return finishLambda(params, parameterTypes, List.of());
    }

    private Expr.Lambda finishLambda(
            final List<Token> params,
            final List<TypeDescriptor> parameterTypes,
            final List<TypeParameterDescriptor> typeParameters) {
        final var arrow = consume(ARROW, "Expect '->' after parameters.");
        final var enclosingLevelMarker = levelMarker;
        final var wasParsingInitializer = parsingDataClassInitializer;
        levelMarker = new LevelMarker(levelMarker);
        parsingDataClassInitializer = false;
        final List<Stmt> body;
        try {
            if (match(LEFT_BRACE)) {
                body = block();
            } else {
                body = List.of(expressionReturn());
            }
        } finally {
            levelMarker = enclosingLevelMarker;
            parsingDataClassInitializer = wasParsingInitializer;
        }
        final var inferredParameters =
                params.stream().map(_ -> TypeDescriptor.ofInfer()).toArray(TypeDescriptor[]::new);
        final var lambdaType = typeParameters.isEmpty()
                ? TypeDescriptor.functionOf("", TypeDescriptor.ofInfer(), inferredParameters)
                : TypeDescriptor.functionWithEffectsOf(
                        "", TypeDescriptor.ofInfer(), List.of(inferredParameters), typeParameters, List.of());
        return new Expr.Lambda(arrow, params, parameterTypes, body, lambdaType, null, typeParameters);
    }

    private Expr.Lambda trailingLambda() {
        final var brace = consume(LEFT_BRACE, "Expect '{' before trailing lambda.");
        final var params = new ArrayList<Token>();
        final var parameterTypes = new ArrayList<TypeDescriptor>();
        Token implicitParameter = null;
        Token arrow = brace;
        if (looksLikeTrailingLambdaParameters()) {
            do {
                params.add(consume(IDENTIFIER, "Expect trailing lambda parameter."));
                parameterTypes.add(match(COLON) ? collectType(false) : TypeDescriptor.ofInfer());
            } while (match(COMMA));
            arrow = consume(ARROW, "Expect '->' after trailing lambda parameter.");
        } else {
            implicitParameter = new Token(IDENTIFIER, "it", null, brace.span());
        }
        final List<Stmt> body;
        if (!params.isEmpty() && !check(LEFT_BRACE)
                || params.isEmpty()
                        && !check(RIGHT_BRACE)
                        && !hasTopLevelSemicolonBeforeRightBrace()
                        && !startsTrailingLambdaStatement()) {
            body = List.of(expressionReturn());
            consume(RIGHT_BRACE, "Expect '}' after trailing lambda expression.");
        } else {
            if (check(LEFT_BRACE)) advance();
            body = block();
        }
        return new Expr.Lambda(
                arrow,
                params,
                parameterTypes,
                body,
                TypeDescriptor.functionOf("", TypeDescriptor.ofInfer(), parameterTypes.toArray(TypeDescriptor[]::new)),
                implicitParameter);
    }

    private boolean hasTopLevelSemicolonBeforeRightBrace() {
        var index = current;
        var parentheses = 0;
        var brackets = 0;
        var braces = 0;
        while (index < tokens.size()) {
            final var type = tokens.get(index).type();
            if (type == RIGHT_BRACE && braces == 0 && parentheses == 0 && brackets == 0) return false;
            if (type == SEMICOLON && braces == 0 && parentheses == 0 && brackets == 0) return true;
            switch (type) {
                case LEFT_PAREN -> parentheses++;
                case RIGHT_PAREN -> parentheses--;
                case LEFT_BRACKET -> brackets++;
                case RIGHT_BRACKET -> brackets--;
                case LEFT_BRACE -> braces++;
                case RIGHT_BRACE -> braces--;
                default -> {}
            }
            index++;
        }
        return false;
    }

    private boolean startsTrailingLambdaStatement() {
        return switch (peek().type()) {
            case BREAK,
                    CONTINUE,
                    RETURN,
                    USING,
                    WHILE,
                    UNTIL,
                    LOOP,
                    LET,
                    FN,
                    NAMESPACE,
                    EFFECT,
                    EXTENSION,
                    EXTERNAL,
                    LEFT_BRACE -> true;
            case IF -> !startsIfExpression();
            case FOR -> !(checkNext(IDENTIFIER) && tokens.get(current + 2).type() == IN);
            default -> false;
        };
    }

    private boolean startsIfExpression() {
        if (!checkNext(LEFT_PAREN)) return false;
        var index = current + 1;
        var depth = 0;
        while (index < tokens.size()) {
            final var type = tokens.get(index).type();
            if (type == LEFT_PAREN) depth++;
            else if (type == RIGHT_PAREN && --depth == 0) {
                return index + 1 < tokens.size() && tokens.get(index + 1).type() == THEN;
            }
            index++;
        }
        return false;
    }

    private boolean looksLikeTrailingLambdaParameters() {
        var index = current;
        while (index < tokens.size()) {
            if (tokens.get(index).type() != IDENTIFIER) return false;
            index++;
            if (index < tokens.size() && tokens.get(index).type() == COLON) {
                index++;
                var depth = 0;
                while (index < tokens.size()) {
                    final var type = tokens.get(index).type();
                    if ((type == COMMA || type == ARROW) && depth == 0) break;
                    if (type == LEFT_PAREN || type == LESS || type == LEFT_BRACKET) depth++;
                    else if (type == RIGHT_PAREN || type == GREATER || type == RIGHT_BRACKET) depth--;
                    index++;
                }
            }
            if (index >= tokens.size()) return false;
            if (tokens.get(index).type() == ARROW) return true;
            if (tokens.get(index).type() != COMMA) return false;
            index++;
        }
        return false;
    }

    private boolean match(final TokenType... types) {
        for (final var type : types) {
            if (check(type)) {
                advance();
                return true;
            }
        }

        return false;
    }

    private boolean matchSoftKeyword(final String lexeme) {
        if (!isSoftKeyword(lexeme)) return false;
        advance();
        return true;
    }

    private Token consumeSoftKeyword(final String... lexemes) {
        for (final var lexeme : lexemes) {
            if (matchSoftKeyword(lexeme)) return previous();
        }
        throw error(peek(), "Expect contextual keyword.");
    }

    private boolean isSoftKeyword(final String... lexemes) {
        if (!check(IDENTIFIER)) return false;
        for (final var lexeme : lexemes) {
            if (peek().lexeme().equals(lexeme)) return true;
        }
        return false;
    }

    private Token consume(final TokenType type, final String message) {
        return consume(type, DiagnosticCatalog.EXPECTED_SYNTAX, message);
    }

    private static FunctionDescriptor witnessHelperType(
            final String helperName,
            final ParsedMethod parsed,
            final List<TypeDescriptor> helperTypes,
            final List<TypeParameterDescriptor> helperTypeParameters,
            final int receiverIndex) {
        final var source = parsed.typeDescriptor();
        final var helper = TypeDescriptor.functionWithEffectsOf(
                helperName, source.returnType(), helperTypes, helperTypeParameters, source.raisedEffects());
        final var scoped = new ArrayList<Boolean>();
        final var modes = new ArrayList<ParameterMode>();
        final var borrowOnce = new ArrayList<Boolean>();
        if (helperTypes.size() == source.parameters().size()) {
            scoped.addAll(source.scopedParameterFlags());
            modes.addAll(source.parameterModes());
            borrowOnce.addAll(source.borrowOnceParameterFlags());
        } else if (helperTypes.size() == source.parameters().size() + 1 && receiverIndex == 0) {
            scoped.add(source.scopedReceiver());
            modes.add(
                    source.borrowReceiver()
                            ? ParameterMode.BORROW
                            : source.onceReceiver() ? ParameterMode.ONCE : ParameterMode.ORDINARY);
            borrowOnce.add(false);
            scoped.addAll(source.scopedParameterFlags());
            modes.addAll(source.parameterModes());
            borrowOnce.addAll(source.borrowOnceParameterFlags());
        } else {
            return helper.withAffinitySignature(
                    java.util.Collections.nCopies(helperTypes.size(), false), false,
                    source.onceResult(), false);
        }
        if (receiverIndex >= 0 && receiverIndex < modes.size()) {
            scoped.set(receiverIndex, source.scopedReceiver());
            modes.set(
                    receiverIndex,
                    source.borrowReceiver()
                            ? ParameterMode.BORROW
                            : source.onceReceiver() ? ParameterMode.ONCE : ParameterMode.ORDINARY);
            borrowOnce.set(receiverIndex, false);
        }
        helper.withScopedSignature(scoped, false, false)
                .withAffinitySignature(
                        modes.stream().map(mode -> mode == ParameterMode.ONCE).toList(),
                        false,
                        source.onceResult(),
                        false)
                .withParameterModes(modes, borrowOnce);
        return helper;
    }

    private Token consumeMemberName(final String message) {
        if (match(IDENTIFIER)) return previous();
        // `extension` is a declaration keyword but also a member name (Path.extension()).
        if (match(EXTENSION)) return previous();
        throw error(peek(), DiagnosticCatalog.EXPECTED_SYNTAX, message);
    }

    private Token consume(final TokenType type, final DiagnosticCatalog.Entry entry, final String message) {
        if (check(type)) return advance();

        throw error(peek(), entry, message);
    }

    private boolean check(final TokenType type) {
        if (isAtEnd()) return false;
        return peek().type() == type;
    }

    private boolean checkNext(final TokenType type) {
        return current + 1 < tokens.size() && tokens.get(current + 1).type() == type;
    }

    private static boolean adjacent(final Token left, final Token right) {
        final var end = left.span().end().offset();
        final var start = right.span().start().offset();
        return end != null && end.equals(start);
    }

    private Token advance() {
        if (!isAtEnd()) current++;
        return previous();
    }

    private boolean isAtEnd() {
        return peek().type() == EOF;
    }

    private Token peek() {
        return tokens.get(current);
    }

    private Token previous() {
        return tokens.get(current - 1);
    }

    private ParseError error(final Token token, final String message) {
        return error(token, DiagnosticCatalog.EXPECTED_SYNTAX, message);
    }

    private ParseError error(final Token token, final DiagnosticCatalog.Entry entry, final String message) {
        final var tokenSpan = token.span();
        final var span = tokenSpan.sourcePath() != null || sourcePath == null
                ? tokenSpan
                : new SourceSpan(sourcePath, tokenSpan.start(), tokenSpan.end());
        final var location = token.type() == EOF ? "at end" : "at '" + token.lexeme() + "'";
        diagnostics.add(new Diagnostic(
                entry.code(),
                entry.severity(),
                message,
                span,
                List.of(new DiagnosticLabel(span, location)),
                List.of(),
                List.of()));
        return new ParseError();
    }

    private void synchronizeHeader() {
        while (!isAtEnd()) {
            if (previous().type() == SEMICOLON) return;
            if (check(IMPORT)
                    || check(LET)
                    || check(FN)
                    || check(EXTERNAL)
                    || check(CLASS)
                    || check(CONTRACT)
                    || check(PUBLIC)
                    || check(SEALED)) return;
            advance();
        }
    }

    private void synchronize() {
        advance();

        while (!isAtEnd()) {
            if (previous().type() == SEMICOLON) return;

            switch (peek().type()) {
                case BREAK, CLASS, CONTRACT, LET, FOR, IF, WHILE, UNTIL, LOOP, RETURN -> {
                    return;
                }
                default -> {}
            }

            advance();
        }
    }
}
